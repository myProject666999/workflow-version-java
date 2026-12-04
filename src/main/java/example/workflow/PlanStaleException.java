package example.workflow;

/**
 * Optimistic-concurrency failure: the revision supplied by the caller is not the instance's
 * current revision, so a migration plan computed from an older view can no longer be applied.
 * The instance is left untouched.
 */
public final class PlanStaleException extends WorkflowException {

    private final String instanceId;
    private final long expectedRevision;
    private final long currentRevision;

    public PlanStaleException(String instanceId, long expectedRevision, long currentRevision) {
        super("migration plan for instance " + instanceId + " is stale: expected revision "
                + expectedRevision + " but current revision is " + currentRevision);
        this.instanceId = instanceId;
        this.expectedRevision = expectedRevision;
        this.currentRevision = currentRevision;
    }

    public String instanceId() {
        return instanceId;
    }

    public long expectedRevision() {
        return expectedRevision;
    }

    public long currentRevision() {
        return currentRevision;
    }
}
