package example.workflow;

import static example.workflow.AcceptanceFixtures.JIA;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Concurrency guarantees from the specification:
 * <ul>
 *   <li>completeStep(c) vs migrate-to-v2 on an instance parked at c: exactly one of the two legal
 *       outcomes ever occurs (complete wins -> migration stale; migrate wins -> c no longer
 *       active), never "c completed and downgraded";</li>
 *   <li>two migrations to v2 and v7 carrying the same revision: the first committed wins, the
 *       other gets {@link PlanStaleException};</li>
 *   <li>the two serialized interleavings are pinned down deterministically as well.</li>
 * </ul>
 */
class ConcurrencyTest {

    private static final int TRIALS = 64;

    // ------------------------------------------------- deterministic serialized orders

    @Test
    void serializedInterleaving_completeFirst_thenMigrateIsStale() {
        AcceptanceFixtures.World world = new AcceptanceFixtures.World();
        long revision = world.revision(JIA); // 2, state: a,b completed; c active

        // Interleaving A: completeStep(c) lands first, consuming revision 2 -> 3.
        world.registry.completeStep(JIA, "c");

        // The migrate call still carries the revision it read before the complete.
        PlanStaleException stale = assertThrows(PlanStaleException.class,
                () -> world.registry.migrate(JIA, 2, revision));
        assertEquals(revision, stale.expectedRevision());

        InstanceState state = world.state(JIA);
        assertEquals(1, state.fixedVersion());
        assertEquals(java.util.Set.of("a", "b", "c"), state.completed());
        assertEquals(java.util.Set.of("d"), state.active());
        assertEquals(revision + 1, state.revision());
    }

    @Test
    void serializedInterleaving_migrateFirst_thenCompleteCThrowsNotActive() {
        AcceptanceFixtures.World world = new AcceptanceFixtures.World();
        long revision = world.revision(JIA);

        // Interleaving B: migration to v2 lands first: c downgraded, x active.
        long newRevision = world.registry.migrate(JIA, 2, revision);
        assertEquals(revision + 1, newRevision);

        // The stale completeStep(c) from the other thread now finds c inactive.
        StepNotActiveException notActive = assertThrows(StepNotActiveException.class,
                () -> world.registry.completeStep(JIA, "c"));
        assertTrue(notActive.getMessage().contains("c"));

        InstanceState state = world.state(JIA);
        assertEquals(2, state.fixedVersion());
        assertEquals(java.util.Set.of("a", "b"), state.completed());
        assertEquals(java.util.Set.of("x"), state.active());
        // c was never completed; it will be re-activated once x is finished under v2.
        assertTrue(!state.completed().contains("c") && !state.active().contains("c"));
        assertEquals(revision + 1, state.revision());
    }

    @Test
    void twoMigrationsWithSameRevisionSequential_secondIsStale() {
        AcceptanceFixtures.World world = new AcceptanceFixtures.World();
        long revision = world.revision(JIA);

        assertEquals(revision + 1, world.registry.migrate(JIA, 2, revision));
        PlanStaleException stale = assertThrows(PlanStaleException.class,
                () -> world.registry.migrate(JIA, 7, revision));
        assertEquals(revision, stale.expectedRevision());

        // The v2 migration won; the rejected v7 attempt did not change anything.
        InstanceState state = world.state(JIA);
        assertEquals(2, state.fixedVersion());
        assertEquals(revision + 1, state.revision());
    }

    // ------------------------------------------------------- real threaded interleavings

    @Test
    void completeVsMigrate_parallelRacesAlwaysYieldOneOfTheTwoLegalOutcomes()
            throws InterruptedException {
        for (int trial = 0; trial < TRIALS; trial++) {
            AcceptanceFixtures.World world = new AcceptanceFixtures.World();
            long revision = world.revision(JIA);
            CyclicBarrier gate = new CyclicBarrier(2);
            AtomicReference<Throwable> completeFailure = new AtomicReference<>();
            AtomicReference<Throwable> migrateFailure = new AtomicReference<>();

            Thread completer = new Thread(() -> {
                awaitGate(gate);
                try {
                    world.registry.completeStep(JIA, "c");
                } catch (Throwable t) {
                    completeFailure.set(t);
                }
            }, "complete-c-" + trial);

            Thread migrator = new Thread(() -> {
                awaitGate(gate);
                try {
                    world.registry.migrate(JIA, 2, revision);
                } catch (Throwable t) {
                    migrateFailure.set(t);
                }
            }, "migrate-v2-" + trial);

            completer.start();
            migrator.start();
            joinOrFail(completer, trial);
            joinOrFail(migrator, trial);

            Throwable completeError = completeFailure.get();
            Throwable migrateError = migrateFailure.get();

            if (completeError == null) {
                // Outcome 1: complete landed first; migration must lose with stale revision.
                assertInstanceOf(PlanStaleException.class, migrateError,
                        "trial " + trial + ": complete succeeded but migrate threw " + migrateError);
                InstanceState state = world.state(JIA);
                assertEquals(1, state.fixedVersion(), "trial " + trial);
                assertTrue(state.completed().contains("c"), "trial " + trial);
                assertEquals(java.util.Set.of("d"), state.active(), "trial " + trial);
                assertEquals(revision + 1, state.revision(), "trial " + trial);
            } else {
                // Outcome 2: migration landed first; complete(c) must report c inactive.
                assertInstanceOf(StepNotActiveException.class, completeError,
                        "trial " + trial + ": complete threw unexpected " + completeError);
                assertNull(migrateError, "trial " + trial
                        + ": migrate should have succeeded but threw " + migrateError);
                InstanceState state = world.state(JIA);
                assertEquals(2, state.fixedVersion(), "trial " + trial);
                assertEquals(java.util.Set.of("x"), state.active(), "trial " + trial);
                assertFalse(state.completed().contains("c"),
                        "trial " + trial + ": c must never be both completed and downgraded");
                assertEquals(revision + 1, state.revision(), "trial " + trial);
            }
        }
    }

    @Test
    void twoMigrationsSameRevision_parallelRaceExactlyOneWinsAndOtherIsStale()
            throws InterruptedException {
        for (int trial = 0; trial < 32; trial++) {
            AcceptanceFixtures.World world = new AcceptanceFixtures.World();
            long revision = world.revision(JIA);
            CyclicBarrier gate = new CyclicBarrier(2);
            AtomicReference<Throwable> toV2Error = new AtomicReference<>();
            AtomicReference<Throwable> toV7Error = new AtomicReference<>();
            AtomicReference<Integer> winnerVersion = new AtomicReference<>();

            Thread toV2 = new Thread(() -> {
                awaitGate(gate);
                try {
                    world.registry.migrate(JIA, 2, revision);
                    winnerVersion.compareAndSet(null, 2);
                } catch (Throwable t) {
                    toV2Error.set(t);
                }
            }, "migrate-v2-race-" + trial);

            Thread toV7 = new Thread(() -> {
                awaitGate(gate);
                try {
                    world.registry.migrate(JIA, 7, revision);
                    winnerVersion.compareAndSet(null, 7);
                } catch (Throwable t) {
                    toV7Error.set(t);
                }
            }, "migrate-v7-race-" + trial);

            toV2.start();
            toV7.start();
            joinOrFail(toV2, trial);
            joinOrFail(toV7, trial);

            Throwable e2 = toV2Error.get();
            Throwable e7 = toV7Error.get();
            int wins = winnerVersion.get() == null ? -1 : winnerVersion.get();

            // Exactly one migration committed.
            assertEquals(1, wins == -1 ? 0 : 1, "trial " + trial + ": no migration won");
            if (wins == 2) {
                assertNull(e2, "trial " + trial);
                assertInstanceOf(PlanStaleException.class, e7, "trial " + trial);
            } else {
                assertNull(e7, "trial " + trial);
                assertInstanceOf(PlanStaleException.class, e2, "trial " + trial);
            }

            InstanceState state = world.state(JIA);
            assertEquals(wins, state.fixedVersion(), "trial " + trial);
            assertEquals(revision + 1, state.revision(), "trial " + trial);
            if (wins == 2) {
                assertEquals(java.util.Set.of("x"), state.active());
            } else {
                assertEquals(java.util.Set.of("x1"), state.active());
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void awaitGate(CyclicBarrier gate) {
        try {
            gate.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("race thread interrupted", e);
        } catch (Exception e) {
            throw new AssertionError("barrier failed", e);
        }
    }

    private static void joinOrFail(Thread thread, int trial) throws InterruptedException {
        thread.join(10_000);
        if (thread.isAlive()) {
            thread.interrupt();
            fail("race thread did not finish within 10s (trial " + trial + "): " + thread.getName());
        }
    }
}
