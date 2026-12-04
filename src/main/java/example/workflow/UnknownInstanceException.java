package example.workflow;

/**
 * Thrown when an operation references an instance id that no {@link Registry} knows.
 */
public final class UnknownInstanceException extends WorkflowException {

    public UnknownInstanceException(String instanceId) {
        super("unknown workflow instance: " + instanceId);
    }
}
