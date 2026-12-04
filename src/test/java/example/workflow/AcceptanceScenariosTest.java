package example.workflow;

import static example.workflow.AcceptanceFixtures.BING;
import static example.workflow.AcceptanceFixtures.JIA;
import static example.workflow.AcceptanceFixtures.YI;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Every acceptance datum from the task statement: the 甲/乙/丙 matrix against versions 2..12,
 * the chained migrations, the rejected-migration-then-complete sequence, revision handling and
 * report purity.
 */
class AcceptanceScenariosTest {

    private AcceptanceFixtures.World world;

    @BeforeEach
    void setUp() {
        world = new AcceptanceFixtures.World();
    }

    // ------------------------------------------------------------------ 甲 (a,b done; c active)

    @Test
    void jiaToV2_backfillsX_downgradesC_resultActiveX() {
        MigrationReport report = world.check(JIA, 2);
        assertFalse(report.blocked());
        assertEquals(List.of(), report.skipSteps());
        assertEquals(List.of("x"), report.backfillSteps());
        assertEquals(List.of(), report.lateSteps());
        assertEquals(List.of("c"), report.downgradedSteps());
        assertEquals(List.of("x"), report.activeAfterMigration());

        long revision = world.revision(JIA);
        long newRevision = world.registry.migrate(JIA, 2, revision);
        assertEquals(revision + 1, newRevision);

        InstanceState state = world.state(JIA);
        assertEquals(2, state.fixedVersion());
        assertEquals(Set.of("a", "b"), state.completed());
        assertEquals(Set.of("x"), state.active());
        assertEquals(Set.of(), state.skipped());
        assertEquals(revision + 1, state.revision());
    }

    @Test
    void jiaToV3_skipsOptionalX_keepsCActive() {
        MigrationReport report = world.check(JIA, 3);
        assertFalse(report.blocked());
        assertEquals(List.of("x"), report.skipSteps());
        assertEquals(List.of(), report.backfillSteps());
        assertEquals(List.of(), report.lateSteps());
        assertEquals(List.of(), report.downgradedSteps());
        assertEquals(List.of("c"), report.activeAfterMigration());

        world.registry.migrate(JIA, 3, world.revision(JIA));
        InstanceState state = world.state(JIA);
        assertEquals(3, state.fixedVersion());
        assertEquals(Set.of("x"), state.skipped());
        assertEquals(Set.of("c"), state.active());
    }

    @Test
    void jiaToV4_blockedByActiveTypeChanged_c_isStillCompletable() {
        MigrationReport report = world.check(JIA, 4);
        assertTrue(report.blocked());
        assertEquals(List.of(new BlockingItem(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, "c")),
                report.blockers());
        assertEquals(List.of(), report.skipSteps());
        assertEquals(List.of(), report.backfillSteps());
        assertEquals(List.of(), report.lateSteps());
        assertEquals(List.of(), report.downgradedSteps());

        long revision = world.revision(JIA);
        MigrationRejectedException rejected = assertThrows(MigrationRejectedException.class,
                () -> world.registry.migrate(JIA, 4, revision));
        assertEquals(report.blockers(), rejected.report().blockers());

        // Rejection leaves the instance untouched: same version, same revision, c still active.
        InstanceState before = world.state(JIA);
        assertEquals(1, before.fixedVersion());
        assertEquals(revision, before.revision());
        assertEquals(Set.of("c"), before.active());

        // The Monday workflow keeps running on the old version as if nothing happened.
        world.registry.completeStep(JIA, "c");
        InstanceState after = world.state(JIA);
        assertEquals(Set.of("a", "b", "c"), after.completed());
        assertEquals(Set.of("d"), after.active());
        assertEquals(revision + 1, after.revision());
    }

    @Test
    void jiaToV5_deletedBIsNotBlocker_emptyPlanVersionOnly() {
        MigrationReport report = world.check(JIA, 5);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
        assertEquals(List.of("c"), report.activeAfterMigration());

        long revision = world.revision(JIA);
        world.registry.migrate(JIA, 5, revision);
        InstanceState state = world.state(JIA);
        assertEquals(5, state.fixedVersion());
        assertEquals(Set.of("a", "b"), state.completed());
        assertEquals(Set.of("c"), state.active());
        assertEquals(Set.of(), state.skipped());
        assertEquals(revision + 1, state.revision());
    }

    @Test
    void jiaToV6_shapeChangeOfFullySucceededSuccessorChainIsNotBlocker() {
        MigrationReport report = world.check(JIA, 6);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
        assertEquals(List.of("c"), report.activeAfterMigration());

        world.registry.migrate(JIA, 6, world.revision(JIA));
        assertEquals(6, world.state(JIA).fixedVersion());
    }

    @Test
    void jiaToV7_backfillsX1X2_downgradesC_onlyX1BecomesActive() {
        MigrationReport report = world.check(JIA, 7);
        assertFalse(report.blocked());
        assertEquals(List.of(), report.skipSteps());
        assertEquals(List.of("x1", "x2"), report.backfillSteps());
        assertEquals(List.of(), report.lateSteps());
        assertEquals(List.of("c"), report.downgradedSteps());
        // x2's predecessor x1 is a backfill step (becomes active, not completed/skipped),
        // so only x1 is active immediately after migration.
        assertEquals(List.of("x1"), report.activeAfterMigration());

        world.registry.migrate(JIA, 7, world.revision(JIA));
        assertEquals(Set.of("x1"), world.state(JIA).active());
    }

    @Test
    void jiaToV8_optionalX2StillBackfillsBecauseX1IsUnfinished() {
        MigrationReport report = world.check(JIA, 8);
        assertFalse(report.blocked());
        assertEquals(List.of(), report.skipSteps());
        assertEquals(List.of("x1", "x2"), report.backfillSteps());
        assertEquals(List.of("c"), report.downgradedSteps());
        assertEquals(List.of("x1"), report.activeAfterMigration());

        world.registry.migrate(JIA, 8, world.revision(JIA));
        assertEquals(Set.of("x1"), world.state(JIA).active());
    }

    @Test
    void jiaToV9_bothOptionalInsertedStepsSkipped_cRemainsActive() {
        MigrationReport report = world.check(JIA, 9);
        assertFalse(report.blocked());
        assertEquals(List.of("x1", "x2"), report.skipSteps());
        assertEquals(List.of(), report.backfillSteps());
        assertEquals(List.of(), report.lateSteps());
        assertEquals(List.of(), report.downgradedSteps());
        assertEquals(List.of("c"), report.activeAfterMigration());

        world.registry.migrate(JIA, 9, world.revision(JIA));
        InstanceState state = world.state(JIA);
        assertEquals(Set.of("x1", "x2"), state.skipped());
        assertEquals(Set.of("c"), state.active());
    }

    @Test
    void jiaToV10_x1Skipped_x2Backfilled_cDowngraded_activeX2() {
        MigrationReport report = world.check(JIA, 10);
        assertFalse(report.blocked());
        assertEquals(List.of("x1"), report.skipSteps());
        assertEquals(List.of("x2"), report.backfillSteps());
        assertEquals(List.of(), report.lateSteps());
        assertEquals(List.of("c"), report.downgradedSteps());
        assertEquals(List.of("x2"), report.activeAfterMigration());

        world.registry.migrate(JIA, 10, world.revision(JIA));
        InstanceState state = world.state(JIA);
        assertEquals(Set.of("x1"), state.skipped());
        assertEquals(Set.of("x2"), state.active());
        assertEquals(10, state.fixedVersion());
    }

    @Test
    void jiaToV11_yIsOrdinaryFutureStep_activatesTogetherWithC() {
        MigrationReport report = world.check(JIA, 11);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
        assertEquals(List.of("c", "y"), report.activeAfterMigration());

        world.registry.migrate(JIA, 11, world.revision(JIA));
        assertEquals(Set.of("c", "y"), world.state(JIA).active());
    }

    @Test
    void jiaToV12_typeChangeOfCompletedAIsNotABlocker_noChange() {
        MigrationReport report = world.check(JIA, 12);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
        assertEquals(List.of("c"), report.activeAfterMigration());

        world.registry.migrate(JIA, 12, world.revision(JIA));
        InstanceState state = world.state(JIA);
        assertEquals(12, state.fixedVersion());
        assertEquals(Set.of("a", "b"), state.completed());
        assertEquals(Set.of("c"), state.active());
    }

    // ------------------------------------------------------------------ 乙 (a done; b active)

    @Test
    void yiToV5_blockedByActiveStepRemovedB() {
        MigrationReport report = world.check(YI, 5);
        assertTrue(report.blocked());
        assertEquals(List.of(new BlockingItem(BlockingItem.ACTIVE_STEP_REMOVED, "b")),
                report.blockers());
        assertThrows(MigrationRejectedException.class,
                () -> world.registry.migrate(YI, 5, world.revision(YI)));
        assertEquals(1, world.state(YI).fixedVersion());
        assertEquals(Set.of("b"), world.state(YI).active());
    }

    @Test
    void yiToV6_blockedByOutputShapeChangedA_bIsUnfinishedSuccessor() {
        MigrationReport report = world.check(YI, 6);
        assertTrue(report.blocked());
        assertEquals(List.of(new BlockingItem(BlockingItem.OUTPUT_SHAPE_CHANGED, "a")),
                report.blockers());
    }

    @Test
    void yiToV2_noPlanChange_xArrivesNaturallyAfterCompletingB() {
        MigrationReport report = world.check(YI, 2);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
        assertEquals(List.of("b"), report.activeAfterMigration());

        world.registry.migrate(YI, 2, world.revision(YI));
        assertEquals(Set.of("b"), world.state(YI).active());

        // Under version 2 the inserted x is the direct successor of b and becomes active.
        world.registry.completeStep(YI, "b");
        assertEquals(Set.of("x"), world.state(YI).active());
        world.registry.completeStep(YI, "x");
        assertEquals(Set.of("c"), world.state(YI).active());
        world.registry.completeStep(YI, "c");
        assertEquals(Set.of("d"), world.state(YI).active());
        world.registry.completeStep(YI, "d");
        assertTrue(world.state(YI).active().isEmpty());
        assertEquals(Set.of("a", "b", "x", "c", "d"), world.state(YI).completed());
    }

    @Test
    void yiToV7_noImmediateChange_insertedChainArrivesNaturally() {
        MigrationReport report = world.check(YI, 7);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
        assertEquals(List.of("b"), report.activeAfterMigration());

        world.registry.migrate(YI, 7, world.revision(YI));
        world.registry.completeStep(YI, "b");
        assertEquals(Set.of("x1"), world.state(YI).active());
        world.registry.completeStep(YI, "x1");
        assertEquals(Set.of("x2"), world.state(YI).active());
        world.registry.completeStep(YI, "x2");
        assertEquals(Set.of("c"), world.state(YI).active());
        world.registry.completeStep(YI, "c");
        assertEquals(Set.of("d"), world.state(YI).active());
    }

    @Test
    void yiToV11_yActivatesAlongsideB() {
        MigrationReport report = world.check(YI, 11);
        assertFalse(report.blocked());
        assertTrue(report.isEmptyPlan());
        assertEquals(List.of("b", "y"), report.activeAfterMigration());

        world.registry.migrate(YI, 11, world.revision(YI));
        assertEquals(Set.of("b", "y"), world.state(YI).active());
    }

    // ------------------------------------------------------------------ 丙 (a,b,c done; d active)

    @Test
    void bingToV2_xGoesToLateList_dRemainsActive() {
        MigrationReport report = world.check(BING, 2);
        assertFalse(report.blocked());
        assertEquals(List.of(), report.skipSteps());
        assertEquals(List.of(), report.backfillSteps());
        assertEquals(List.of("x"), report.lateSteps());
        assertEquals(List.of(), report.downgradedSteps());
        assertEquals(List.of("d"), report.activeAfterMigration());

        world.registry.migrate(BING, 2, world.revision(BING));
        InstanceState state = world.state(BING);
        assertEquals(Set.of("x"), state.skipped());
        assertEquals(Set.of("d"), state.active());
    }

    @Test
    void bingToV7_x1x2GoToLateList_dRemainsActive() {
        MigrationReport report = world.check(BING, 7);
        assertFalse(report.blocked());
        assertEquals(List.of("x1", "x2"), report.lateSteps());
        assertEquals(List.of(), report.downgradedSteps());
        assertEquals(List.of("d"), report.activeAfterMigration());

        world.registry.migrate(BING, 7, world.revision(BING));
        assertEquals(Set.of("x1", "x2"), world.state(BING).skipped());
        assertEquals(Set.of("d"), world.state(BING).active());
    }

    @Test
    void bingToV11_yBackfilled_dDowngraded_yThenCompletingReactivatesD() {
        MigrationReport report = world.check(BING, 11);
        assertFalse(report.blocked());
        assertEquals(List.of("y"), report.backfillSteps());
        assertEquals(List.of("d"), report.downgradedSteps());
        assertEquals(List.of("y"), report.activeAfterMigration());

        world.registry.migrate(BING, 11, world.revision(BING));
        InstanceState state = world.state(BING);
        assertEquals(Set.of("y"), state.active());
        assertFalse(state.completed().contains("d"));
        assertFalse(state.active().contains("d"));

        // d has two predecessors in v11: c (already completed) and y (now completed).
        world.registry.completeStep(BING, "y");
        assertEquals(Set.of("d"), world.state(BING).active());
        world.registry.completeStep(BING, "d");
        assertTrue(world.state(BING).active().isEmpty());
    }

    // ------------------------------------------------------------------ chained migrations

    @Test
    void jiaV3ThenV10_endsWithSameActiveSetAsDirectV1ToV10() {
        long firstRevision = world.revision(JIA);
        world.registry.migrate(JIA, 3, firstRevision);
        assertEquals(Set.of("x"), world.state(JIA).skipped());

        long secondRevision = world.revision(JIA);
        MigrationReport chained = world.check(JIA, 10);
        assertEquals(List.of("x1"), chained.skipSteps());
        assertEquals(List.of("x2"), chained.backfillSteps());
        assertEquals(List.of("c"), chained.downgradedSteps());
        assertEquals(List.of("x2"), chained.activeAfterMigration());

        world.registry.migrate(JIA, 10, secondRevision);
        InstanceState chainedState = world.state(JIA);
        assertEquals(10, chainedState.fixedVersion());
        assertEquals(Set.of("x2"), chainedState.active());
        assertEquals(Set.of("x", "x1"), chainedState.skipped());

        AcceptanceFixtures.World direct = new AcceptanceFixtures.World();
        direct.registry.migrate(JIA, 10, direct.revision(JIA));
        assertEquals(Set.of("x2"), direct.state(JIA).active());
    }

    @Test
    void jiaV2ThenV7_secondMigrationBlockedByRemovedX() {
        world.registry.migrate(JIA, 2, world.revision(JIA));
        assertEquals(Set.of("x"), world.state(JIA).active());

        MigrationReport report = world.check(JIA, 7);
        assertTrue(report.blocked());
        assertEquals(List.of(new BlockingItem(BlockingItem.ACTIVE_STEP_REMOVED, "x")),
                report.blockers());

        long revision = world.revision(JIA);
        assertThrows(MigrationRejectedException.class,
                () -> world.registry.migrate(JIA, 7, revision));
        InstanceState state = world.state(JIA);
        assertEquals(2, state.fixedVersion());
        assertEquals(Set.of("x"), state.active());
        assertEquals(revision, state.revision());
    }

    // ------------------------------------------------------------------ purity / revisions

    @Test
    void checkMigrationIsPureAndRepeatable() {
        MigrationReport first = world.check(JIA, 7);
        MigrationReport second = world.check(JIA, 7);
        assertEquals(first, second);

        InstanceState before = world.state(JIA);
        world.check(JIA, 2);
        world.check(JIA, 4);
        world.check(JIA, 11);
        InstanceState after = world.state(JIA);
        assertEquals(before, after);
        assertEquals(2L, after.revision());
    }

    @Test
    void migrateWithStaleRevisionThrowsPlanStaleAndChangesNothing() {
        long current = world.revision(JIA);
        PlanStaleException stale = assertThrows(PlanStaleException.class,
                () -> world.registry.migrate(JIA, 2, current + 42));
        assertEquals(current + 42, stale.expectedRevision());
        assertEquals(current, stale.currentRevision());

        InstanceState state = world.state(JIA);
        assertEquals(1, state.fixedVersion());
        assertEquals(current, state.revision());
        assertEquals(Set.of("c"), state.active());
    }

    @Test
    void staleRevisionTakesPrecedenceOverBlockers() {
        // Version 4 would reject with active_step_type_changed(c), but the stale revision
        // must be reported first.
        assertThrows(PlanStaleException.class,
                () -> world.registry.migrate(JIA, 4, -1L));
        assertEquals(1, world.state(JIA).fixedVersion());
        assertEquals(2L, world.state(JIA).revision());
    }

    @Test
    void reportsAreImmutableValueObjects() {
        MigrationReport plan = world.check(JIA, 7);
        assertThrows(UnsupportedOperationException.class, () -> plan.backfillSteps().add("z"));
        assertThrows(UnsupportedOperationException.class, () -> plan.skipSteps().remove(0));

        MigrationReport blocked = world.check(JIA, 4);
        assertThrows(UnsupportedOperationException.class, () -> blocked.blockers().add(
                new BlockingItem(BlockingItem.OUTPUT_SHAPE_CHANGED, "z")));
    }
}
