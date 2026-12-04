package example.workflow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * An immutable, validated workflow definition of one version.
 *
 * <p>A definition is a version number plus a set of {@link StepDefinition}s. Every predecessor
 * reference must point at a step of the same definition and the predecessor graph must be acyclic.
 * Steps without predecessors are the start steps.
 */
public final class FlowDefinition {

    private final int version;
    private final List<StepDefinition> steps;
    private final Map<String, StepDefinition> stepIndex;
    private final Map<String, List<String>> directSuccessors;

    public FlowDefinition(int version, List<StepDefinition> steps) {
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1 but was " + version);
        }
        Objects.requireNonNull(steps, "steps must not be null");
        this.version = version;
        this.steps = List.copyOf(steps);

        Map<String, StepDefinition> index = new LinkedHashMap<>();
        for (StepDefinition step : this.steps) {
            Objects.requireNonNull(step, "step entries must not be null");
            if (index.put(step.id(), step) != null) {
                throw new IllegalArgumentException(
                        "duplicate step id in version " + version + ": " + step.id());
            }
        }

        for (StepDefinition step : this.steps) {
            for (String predecessor : step.predecessors()) {
                if (!index.containsKey(predecessor)) {
                    throw new IllegalArgumentException(
                            "version " + version + ": step '" + step.id()
                                    + "' references unknown predecessor '" + predecessor + "'");
                }
            }
        }

        ensureAcyclic(version, this.steps, index);

        Map<String, List<String>> successors = new HashMap<>();
        for (StepDefinition step : this.steps) {
            for (String predecessor : step.predecessors()) {
                successors.computeIfAbsent(predecessor, k -> new ArrayList<>()).add(step.id());
            }
        }
        Map<String, List<String>> immutableSuccessors = new HashMap<>();
        for (Map.Entry<String, List<String>> entry : successors.entrySet()) {
            List<String> sorted = new ArrayList<>(new LinkedHashSet<>(entry.getValue()));
            Collections.sort(sorted);
            immutableSuccessors.put(entry.getKey(), List.copyOf(sorted));
        }

        this.stepIndex = Map.copyOf(index);
        this.directSuccessors = Map.copyOf(immutableSuccessors);
    }

    /** Kahn's algorithm: all nodes must be processed by the zero-indegree queue. */
    private static void ensureAcyclic(int version, List<StepDefinition> steps,
                                      Map<String, StepDefinition> index) {
        Map<String, Integer> indegree = new HashMap<>();
        for (StepDefinition step : steps) {
            indegree.put(step.id(), new HashSet<>(step.predecessors()).size());
        }
        List<String> queue = new ArrayList<>();
        for (StepDefinition step : steps) {
            if (indegree.get(step.id()) == 0) {
                queue.add(step.id());
            }
        }
        int processed = 0;
        int head = 0;
        while (head < queue.size()) {
            String current = queue.get(head++);
            processed++;
            for (StepDefinition candidate : steps) {
                if (!candidate.predecessors().contains(current)) {
                    continue;
                }
                int remaining = indegree.get(candidate.id()) - 1;
                indegree.put(candidate.id(), remaining);
                if (remaining == 0) {
                    queue.add(candidate.id());
                }
            }
        }
        if (processed != steps.size()) {
            throw new IllegalArgumentException("version " + version + " contains a cycle among steps");
        }
    }

    public int version() {
        return version;
    }

    public List<StepDefinition> steps() {
        return steps;
    }

    public StepDefinition step(String id) {
        return stepIndex.get(id);
    }

    public boolean hasStep(String id) {
        return stepIndex.containsKey(id);
    }

    public Set<String> stepIds() {
        return stepIndex.keySet();
    }

    /** Direct successors of {@code stepId} in this version, sorted by step id. */
    public List<String> directSuccessors(String stepId) {
        return directSuccessors.getOrDefault(stepId, List.of());
    }

    /** Steps with no predecessors; the start steps of the definition. */
    public List<String> rootStepIds() {
        List<String> roots = new ArrayList<>();
        for (StepDefinition step : steps) {
            if (step.predecessors().isEmpty()) {
                roots.add(step.id());
            }
        }
        Collections.sort(roots);
        return List.copyOf(roots);
    }

    @Override
    public String toString() {
        return "FlowDefinition[version=" + version + ", steps=" + stepIds() + "]";
    }
}
