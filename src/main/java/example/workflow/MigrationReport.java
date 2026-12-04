package example.workflow;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The immutable result of {@link Registry#checkMigration(String, int)}.
 *
 * <p>A report is either <em>blocked</em>: it carries only the sorted {@link #blockers()} and all
 * plan lists are empty; or it is a <em>migration plan</em>: {@link #blockers()} is empty and the
 * four sorted step lists describe what {@link Registry#migrate} will do. {@link
 * #activeAfterMigration()} is the resulting active set after applying the plan.
 *
 * <p>All lists are sorted by step id and returned unmodifiable.
 */
public record MigrationReport(
        boolean blocked,
        List<BlockingItem> blockers,
        List<String> skipSteps,
        List<String> backfillSteps,
        List<String> lateSteps,
        List<String> downgradedSteps,
        List<String> activeAfterMigration) {

    public MigrationReport {
        blockers = blockers == null ? List.of() : List.copyOf(blockers);
        skipSteps = copySorted(skipSteps);
        backfillSteps = copySorted(backfillSteps);
        lateSteps = copySorted(lateSteps);
        downgradedSteps = copySorted(downgradedSteps);
        activeAfterMigration = copySorted(activeAfterMigration);

        if (!blockers.isEmpty()
                && (!skipSteps.isEmpty() || !backfillSteps.isEmpty() || !lateSteps.isEmpty()
                || !downgradedSteps.isEmpty() || !activeAfterMigration.isEmpty())) {
            throw new IllegalArgumentException("a blocked report must not carry a migration plan");
        }
        if (blocked && blockers.isEmpty()) {
            throw new IllegalArgumentException("blocked report must contain at least one blocker");
        }
    }

    private static List<String> copySorted(List<String> source) {
        if (source == null) {
            return List.of();
        }
        List<String> copy = new ArrayList<>(source);
        copy.sort(String::compareTo);
        return List.copyOf(copy);
    }

    public static MigrationReport blocked(List<BlockingItem> blockers) {
        Objects.requireNonNull(blockers, "blockers must not be null");
        List<BlockingItem> sorted = new ArrayList<>(blockers);
        sorted.sort(BlockingItem.ordering());
        return new MigrationReport(true, List.copyOf(sorted), List.of(), List.of(),
                List.of(), List.of(), List.of());
    }

    public static MigrationReport plan(List<String> skipSteps,
                                       List<String> backfillSteps,
                                       List<String> lateSteps,
                                       List<String> downgradedSteps,
                                       List<String> activeAfterMigration) {
        return new MigrationReport(false, List.of(), skipSteps, backfillSteps,
                lateSteps, downgradedSteps, activeAfterMigration);
    }

    /** Convenience: the four plan lists all empty means a valid no-op-ish plan (version pin only). */
    public boolean isEmptyPlan() {
        return !blocked
                && skipSteps.isEmpty() && backfillSteps.isEmpty()
                && lateSteps.isEmpty() && downgradedSteps.isEmpty();
    }
}
