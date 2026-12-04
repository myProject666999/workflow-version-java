package example.workflow;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory workflow registry: publishes immutable {@link FlowDefinition} versions, starts
 * instances pinned to the latest published version, advances active steps, and plans/applies
 * version migrations with optimistic revision control.
 *
 * <h2>Versioning rules</h2>
 * The first published version must be {@code 1}; every later publish must be exactly one greater
 * than the current latest version. Violations and invalid definitions (unknown predecessor
 * references, cycles, duplicate ids) throw {@link IllegalArgumentException}.
 *
 * <h2>Instance pinning</h2>
 * {@link #start()} pins the new instance to the version that is latest at that moment. Later
 * publishes never affect existing instances; they keep progressing under their fixed version.
 *
 * <h2>Concurrency</h2>
 * Each instance has its own lock guarding its state and revision. {@link #migrate} performs the
 * revision check, planning and atomic apply inside that lock, so the specified interleavings
 * collapse to exactly one of the two legal outcomes.
 */
public final class Registry {

    private final Object publishLock = new Object();
    private final Map<Integer, FlowDefinition> versions = new ConcurrentHashMap<>();
    private final Map<String, WorkflowInstance> instances = new ConcurrentHashMap<>();
    private final AtomicLong instanceSequence = new AtomicLong();
    private int latestPublishedVersion = 0;

    /**
     * Publishes a new definition.
     *
     * @throws IllegalArgumentException if the version sequence is wrong or the definition is
     *         invalid (unknown predecessor, cycle, duplicate/blank id)
     */
    public void publish(FlowDefinition definition) {
        if (definition == null) {
            throw new IllegalArgumentException("definition must not be null");
        }
        synchronized (publishLock) {
            int expected = latestPublishedVersion + 1;
            if (definition.version() != expected) {
                throw new IllegalArgumentException(
                        "expected next version " + expected + " but received " + definition.version());
            }
            // FlowDefinition's compact constructor already validates references and acyclicity.
            versions.put(definition.version(), definition);
            latestPublishedVersion = definition.version();
        }
    }

    /** Returns the published definition for {@code version}, or {@code null} if unknown. */
    public FlowDefinition publishedVersion(int version) {
        return versions.get(version);
    }

    /** The highest published version, or {@code 0} when nothing has been published. */
    public int latestVersion() {
        synchronized (publishLock) {
            return latestPublishedVersion;
        }
    }

    /**
     * Creates an instance with a generated id ({@code instance-1}, {@code instance-2}, ...),
     * pinned to the latest published version, with all root steps active and revision {@code 0}.
     *
     * @return the new instance id
     * @throws IllegalStateException if no version has been published
     */
    public String start() {
        return start("instance-" + instanceSequence.incrementAndGet());
    }

    /**
     * Creates an instance with the caller-supplied id, pinned to the latest published version.
     *
     * @throws IllegalStateException    if no version has been published
     * @throws IllegalArgumentException if an instance with the same id already exists
     */
    public String start(String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instance id must not be blank");
        }
        synchronized (publishLock) {
            if (latestPublishedVersion == 0) {
                throw new IllegalStateException("cannot start an instance: no workflow version has been published");
            }
            FlowDefinition latest = versions.get(latestPublishedVersion);
            WorkflowInstance instance = new WorkflowInstance(
                    instanceId, latest.version(), latest.rootStepIds());
            if (instances.putIfAbsent(instanceId, instance) != null) {
                throw new IllegalArgumentException("instance already exists: " + instanceId);
            }
            return instanceId;
        }
    }

    /** Returns an immutable snapshot of the instance. */
    public InstanceState getInstance(String instanceId) {
        WorkflowInstance instance = requireInstance(instanceId);
        instance.lock.lock();
        try {
            return instance.snapshot();
        } finally {
            instance.lock.unlock();
        }
    }

    /**
     * Completes an active step under the instance's fixed version. The step's successors that are
     * not completed/skipped/active and whose every predecessor is completed or skipped become
     * active. The revision is incremented.
     *
     * @throws UnknownInstanceException  if the instance does not exist
     * @throws StepNotActiveException   if {@code stepId} is not currently active
     */
    public void completeStep(String instanceId, String stepId) {
        if (stepId == null || stepId.isBlank()) {
            throw new IllegalArgumentException("step id must not be blank");
        }
        WorkflowInstance instance = requireInstance(instanceId);
        instance.lock.lock();
        try {
            if (!instance.active.contains(stepId)) {
                throw new StepNotActiveException(instanceId, stepId);
            }
            FlowDefinition definition = versions.get(instance.fixedVersion);
            if (definition == null) {
                throw new IllegalStateException("instance " + instanceId
                        + " is pinned to missing version " + instance.fixedVersion);
            }

            instance.active.remove(stepId);
            instance.completed.add(stepId);

            for (String successorId : definition.directSuccessors(stepId)) {
                if (instance.completed.contains(successorId)
                        || instance.skipped.contains(successorId)
                        || instance.active.contains(successorId)) {
                    continue;
                }
                StepDefinition successor = definition.step(successorId);
                boolean allPredecessorsDone = successor.predecessors().stream()
                        .allMatch(p -> instance.completed.contains(p) || instance.skipped.contains(p));
                if (allPredecessorsDone) {
                    instance.active.add(successorId);
                }
            }

            instance.revision++;
        } finally {
            instance.lock.unlock();
        }
    }

    /**
     * Computes the migration report for {@code targetVersion} without modifying anything. Repeated
     * calls on the same state return equal reports and never change the revision.
     *
     * @throws UnknownInstanceException  if the instance does not exist
     * @throws IllegalArgumentException if {@code targetVersion} is not published or is not greater
     *                                  than the instance's fixed version
     */
    public MigrationReport checkMigration(String instanceId, int targetVersion) {
        WorkflowInstance instance = requireInstance(instanceId);
        instance.lock.lock();
        try {
            FlowDefinition oldDefinition = versions.get(instance.fixedVersion);
            FlowDefinition target = requireNewerTarget(instance, targetVersion);
            return MigrationPlanner.plan(oldDefinition, target,
                    instance.completed, instance.active, instance.skipped);
        } finally {
            instance.lock.unlock();
        }
    }

    /**
     * Applies the migration to {@code targetVersion} if the caller's revision is current and the
     * plan has no blockers.
     *
     * <p>Revision mismatch takes precedence over blocker rejection: when both hold,
     * {@link PlanStaleException} is thrown. On success the fixed version is replaced, the plan's
     * skip/late steps are added to the skipped set, the active set is replaced by the plan's
     * result and the revision is incremented by exactly one.
     *
     * @return the new revision after applying the migration
     * @throws UnknownInstanceException      if the instance does not exist
     * @throws IllegalArgumentException      if the target version is not published or not newer
     * @throws PlanStaleException            if {@code expectedRevision} differs from current
     * @throws MigrationRejectedException    if the report contains blockers
     */
    public long migrate(String instanceId, int targetVersion, long expectedRevision) {
        WorkflowInstance instance = requireInstance(instanceId);
        instance.lock.lock();
        try {
            if (instance.revision != expectedRevision) {
                throw new PlanStaleException(instanceId, expectedRevision, instance.revision);
            }

            FlowDefinition oldDefinition = versions.get(instance.fixedVersion);
            FlowDefinition target = requireNewerTarget(instance, targetVersion);
            MigrationReport report = MigrationPlanner.plan(oldDefinition, target,
                    instance.completed, instance.active, instance.skipped);

            if (report.blocked()) {
                throw new MigrationRejectedException(instanceId, targetVersion, report);
            }

            instance.skipped.addAll(report.skipSteps());
            instance.skipped.addAll(report.lateSteps());
            instance.active.clear();
            instance.active.addAll(report.activeAfterMigration());
            instance.fixedVersion = targetVersion;
            instance.revision++;
            return instance.revision;
        } finally {
            instance.lock.unlock();
        }
    }

    // ------------------------------------------------------------------ internals

    private WorkflowInstance requireInstance(String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            throw new IllegalArgumentException("instance id must not be blank");
        }
        WorkflowInstance instance = instances.get(instanceId);
        if (instance == null) {
            throw new UnknownInstanceException(instanceId);
        }
        return instance;
    }

    private FlowDefinition requireNewerTarget(WorkflowInstance instance, int targetVersion) {
        FlowDefinition target = versions.get(targetVersion);
        if (target == null || targetVersion <= instance.fixedVersion) {
            throw new IllegalArgumentException(
                    "target version " + targetVersion + " must be published and greater than the "
                            + "instance fixed version " + instance.fixedVersion);
        }
        return target;
    }
}
