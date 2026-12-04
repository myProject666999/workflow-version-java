package example.workflow;

/**
 * Base type for all workflow runtime failures that are not ordinary {@link IllegalArgumentException}
 * parameter errors.
 */
public sealed class WorkflowException extends RuntimeException
        permits UnknownInstanceException, StepNotActiveException,
        PlanStaleException, MigrationRejectedException {

    public WorkflowException(String message) {
        super(message);
    }

    public WorkflowException(String message, Throwable cause) {
        super(message, cause);
    }
}
