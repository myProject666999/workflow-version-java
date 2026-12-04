package example.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Ordering guarantees (blocker categories by byte order, same category by step id; plan lists by
 * step id) and graph shapes beyond the twelve acceptance versions.
 */
class ReportOrderingTest {

    private static BlockingItem b(String category, String id) {
        return new BlockingItem(category, id);
    }

    @Test
    void blockersAreOrderedByCategoryByteOrderThenStepId() {
        MigrationReport report = MigrationReport.blocked(List.of(
                b(BlockingItem.OUTPUT_SHAPE_CHANGED, "k"),
                b(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, "tc2"),
                b(BlockingItem.ACTIVE_STEP_REMOVED, "rm2"),
                b(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, "tc1"),
                b(BlockingItem.ACTIVE_STEP_REMOVED, "rm1")));

        assertEquals(List.of(
                b(BlockingItem.ACTIVE_STEP_REMOVED, "rm1"),
                b(BlockingItem.ACTIVE_STEP_REMOVED, "rm2"),
                b(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, "tc1"),
                b(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, "tc2"),
                b(BlockingItem.OUTPUT_SHAPE_CHANGED, "k")),
                report.blockers());
    }

    @Test
    void categoryConstantsAreInUtf8ByteOrder() {
        // Explicit byte-order check for the three category tokens.
        List<String> categories = List.of(
                BlockingItem.ACTIVE_STEP_REMOVED,
                BlockingItem.ACTIVE_STEP_TYPE_CHANGED,
                BlockingItem.OUTPUT_SHAPE_CHANGED);
        List<String> sortedByBytes = categories.stream()
                .sorted((x, y) -> java.util.Arrays.compareUnsigned(
                        x.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        y.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .toList();
        assertEquals(categories, sortedByBytes);
    }

    @Test
    void fullBlockerMatrixThroughRegistrySortsExactlyAsSpecified() {
        Registry registry = new Registry();
        // v1: five roots. k is completed and its successor kt stays active; rm1/rm2/tc1/tc2 are
        // still active at migration time.
        registry.publish(new FlowDefinition(1, List.of(
                AcceptanceFixtures.step("rm1", "manual", "R1", false),
                AcceptanceFixtures.step("rm2", "manual", "R2", false),
                AcceptanceFixtures.step("tc1", "manual", "T1", false),
                AcceptanceFixtures.step("tc2", "manual", "T2", false),
                AcceptanceFixtures.step("k", "auto", "K1", false),
                AcceptanceFixtures.step("kt", "manual", "KT1", false, "k"))));
        registry.start("inst");
        registry.completeStep("inst", "k"); // k done; kt becomes active

        // v2: rm1/rm2 deleted; tc1/tc2 change type; k changes shape and still feeds active kt.
        registry.publish(new FlowDefinition(2, List.of(
                AcceptanceFixtures.step("tc1", "auto", "T1", false),
                AcceptanceFixtures.step("tc2", "auto", "T2", false),
                AcceptanceFixtures.step("k", "auto", "K2", false),
                AcceptanceFixtures.step("kt", "manual", "KT1", false, "k"))));

        MigrationReport report = registry.checkMigration("inst", 2);
        assertTrue(report.blocked());
        assertEquals(List.of(
                b(BlockingItem.ACTIVE_STEP_REMOVED, "rm1"),
                b(BlockingItem.ACTIVE_STEP_REMOVED, "rm2"),
                b(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, "tc1"),
                b(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, "tc2"),
                b(BlockingItem.OUTPUT_SHAPE_CHANGED, "k")),
                report.blockers());
    }

    @Test
    void outputShapeBlockerRequiresAnUnfinishedTargetSuccessor() {
        Registry registry = new Registry();
        // k completed; its only successor kt is also completed -> shape change is not a blocker.
        registry.publish(new FlowDefinition(1, List.of(
                AcceptanceFixtures.step("k", "auto", "K1", false),
                AcceptanceFixtures.step("kt", "manual", "KT1", false, "k"))));
        registry.start("inst");
        registry.completeStep("inst", "k");
        registry.completeStep("inst", "kt");

        registry.publish(new FlowDefinition(2, List.of(
                AcceptanceFixtures.step("k", "auto", "K2", false),
                AcceptanceFixtures.step("kt", "manual", "KT1", false, "k"))));

        MigrationReport report = registry.checkMigration("inst", 2);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
    }

    @Test
    void backfillListIsSortedByStepIdRegardlessOfGraphOrder() {
        Registry registry = new Registry();
        // v1: b -> c, with c active after b is completed.
        registry.publish(new FlowDefinition(1, List.of(
                AcceptanceFixtures.step("b", "manual", "B1", false),
                AcceptanceFixtures.step("c", "manual", "C1", false, "b"))));
        registry.start("inst");
        registry.completeStep("inst", "b");

        // v2 inserts the chain b -> z -> a -> m -> c whose ids are not in graph/lexicographic
        // order. All three new steps feed c through the closure and are required -> backfill.
        registry.publish(new FlowDefinition(2, List.of(
                AcceptanceFixtures.step("b", "manual", "B1", false),
                AcceptanceFixtures.step("z", "manual", "Z1", false, "b"),
                AcceptanceFixtures.step("a", "manual", "A9", false, "z"),
                AcceptanceFixtures.step("m", "manual", "M9", false, "a"),
                AcceptanceFixtures.step("c", "manual", "C1", false, "m"))));

        MigrationReport report = registry.checkMigration("inst", 2);
        assertFalse(report.blocked());
        assertEquals(List.of("a", "m", "z"), report.backfillSteps());
        assertEquals(List.of("c"), report.downgradedSteps());
        // Only z (the first topological layer, predecessor b completed) is immediately active;
        // a and m wait for their predecessors to be completed in turn.
        assertEquals(List.of("z"), report.activeAfterMigration());

        registry.migrate("inst", 2, registry.getInstance("inst").revision());
        assertEquals(java.util.Set.of("z"), registry.getInstance("inst").active());
        registry.completeStep("inst", "z");
        assertEquals(java.util.Set.of("a"), registry.getInstance("inst").active());
        registry.completeStep("inst", "a");
        assertEquals(java.util.Set.of("m"), registry.getInstance("inst").active());
        registry.completeStep("inst", "m");
        assertEquals(java.util.Set.of("c"), registry.getInstance("inst").active());
    }

    @Test
    void optionalBackfillNodeWithPendingBackfillPredecessorIsNotSkipped() {
        // Same shape as acceptance v8 but with the optional node first in a two-node chain:
        // optional o with completed predecessor b -> skip; required r after o -> backfill.
        Registry registry = new Registry();
        registry.publish(new FlowDefinition(1, List.of(
                AcceptanceFixtures.step("b", "manual", "B1", false),
                AcceptanceFixtures.step("c", "manual", "C1", false, "b"))));
        registry.start("inst");
        registry.completeStep("inst", "b");

        registry.publish(new FlowDefinition(2, List.of(
                AcceptanceFixtures.step("b", "manual", "B1", false),
                AcceptanceFixtures.step("o", "manual", "O1", true, "b"),
                AcceptanceFixtures.step("r", "manual", "R1", false, "o"),
                AcceptanceFixtures.step("c", "manual", "C1", false, "r"))));

        MigrationReport report = registry.checkMigration("inst", 2);
        assertEquals(List.of("o"), report.skipSteps());
        assertEquals(List.of("r"), report.backfillSteps());
        assertEquals(List.of("c"), report.downgradedSteps());
        assertEquals(List.of("r"), report.activeAfterMigration());
    }
}
