package example.workflow;

import java.util.List;
import java.util.Objects;

/**
 * A single step inside a {@link FlowDefinition}.
 *
 * @param id            step number / stable identifier (compared lexicographically when ordering)
 * @param type          step type as an arbitrary string, e.g. {@code "manual"} / {@code "auto"}
 * @param outputShape   output shape as an arbitrary string, e.g. {@code "C1"}
 * @param optional      whether the step may be skipped during migration planning
 * @param predecessors  ids of the direct predecessor steps; empty for start steps
 */
public record StepDefinition(
        String id,
        String type,
        String outputShape,
        boolean optional,
        List<String> predecessors) {

    public StepDefinition {
        Objects.requireNonNull(id, "step id must not be null");
        if (id.isBlank()) {
            throw new IllegalArgumentException("step id must not be blank");
        }
        Objects.requireNonNull(type, "step type must not be null for step " + id);
        Objects.requireNonNull(outputShape, "output shape must not be null for step " + id);
        predecessors = predecessors == null ? List.of() : List.copyOf(predecessors);
    }

    /** Convenience constructor with varargs predecessor ids. */
    public StepDefinition(String id, String type, String outputShape, boolean optional,
                          String... predecessors) {
        this(id, type, outputShape, optional, List.of(predecessors));
    }
}
