package example.workflow;

/**
 * Thrown by {@link Registry#completeStep(String, String)} when the addressed step is not in the
 * instance's active set (already completed, skipped, not yet activated, or downgraded by a
 * migration).
 */
public final class StepNotActiveException extends WorkflowException {

    public StepNotActiveException(String instanceId, String stepId) {
        super("step '" + stepId + "' is not active on instance " + instanceId);
    }
}
