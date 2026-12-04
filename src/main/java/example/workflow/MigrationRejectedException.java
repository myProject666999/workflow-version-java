package example.workflow;

/**
 * Thrown by {@link Registry#migrate(String, int, long)} when {@link Registry#checkMigration}
 * reports one or more blockers. The instance is left untouched.
 */
public final class MigrationRejectedException extends WorkflowException {

    private final String instanceId;
    private final int targetVersion;
    private final MigrationReport report;

    public MigrationRejectedException(String instanceId, int targetVersion, MigrationReport report) {
        super("migration of instance " + instanceId + " to version " + targetVersion
                + " rejected with " + report.blockers().size() + " blocker(s)");
        this.instanceId = instanceId;
        this.targetVersion = targetVersion;
        this.report = report;
    }

    public String instanceId() {
        return instanceId;
    }

    public int targetVersion() {
        return targetVersion;
    }

    public MigrationReport report() {
        return report;
    }
}
