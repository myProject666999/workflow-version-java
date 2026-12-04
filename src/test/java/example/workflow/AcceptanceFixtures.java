package example.workflow;

import java.util.List;

/**
 * Test fixtures encoding the acceptance data of the task statement: versions 1..12 and the three
 * instances 甲 / 乙 / 丙 in their prescribed states.
 *
 * <p>The world publishes version 1 first, starts the three instances pinned to it and advances
 * them, and only then publishes versions 2..12 — exactly mirroring the production timeline where
 * the Monday instances keep running on the old flow while new versions are published.
 */
final class AcceptanceFixtures {

    static final String JIA = "jia";   // 甲: completed a, b; active c
    static final String YI = "yi";    // 乙: completed a; active b
    static final String BING = "bing"; // 丙: completed a, b, c; active d

    private AcceptanceFixtures() {
    }

    static StepDefinition step(String id, String type, String shape, boolean optional,
                               String... predecessors) {
        return new StepDefinition(id, type, shape, optional, predecessors);
    }

    /** Version 1: chain a -> b -> c -> d; types auto/manual/manual/auto; shapes A1..D1. */
    static FlowDefinition v1() {
        return new FlowDefinition(1, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("c", "manual", "C1", false, "b"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 2: insert x between b and c (x required), c's predecessor becomes x. */
    static FlowDefinition v2() {
        return new FlowDefinition(2, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("x", "manual", "X1", false, "b"),
                step("c", "manual", "C1", false, "x"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 3: same as version 2 but x is optional. */
    static FlowDefinition v3() {
        return new FlowDefinition(3, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("x", "manual", "X1", true, "b"),
                step("c", "manual", "C1", false, "x"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 4: version 1 with c's type changed from manual to auto. */
    static FlowDefinition v4() {
        return new FlowDefinition(4, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("c", "auto", "C1", false, "b"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 5: version 1 with b deleted; c's predecessor becomes a. */
    static FlowDefinition v5() {
        return new FlowDefinition(5, List.of(
                step("a", "auto", "A1", false),
                step("c", "manual", "C1", false, "a"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 6: version 1 with a's output shape changed from A1 to A2. */
    static FlowDefinition v6() {
        return new FlowDefinition(6, List.of(
                step("a", "auto", "A2", false),
                step("b", "manual", "B1", false, "a"),
                step("c", "manual", "C1", false, "b"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 7: insert x1 then x2 between b and c; both required. */
    static FlowDefinition v7() {
        return new FlowDefinition(7, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("x1", "manual", "X1", false, "b"),
                step("x2", "manual", "X2", false, "x1"),
                step("c", "manual", "C1", false, "x2"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 8: same as version 7 but x2 is optional. */
    static FlowDefinition v8() {
        return new FlowDefinition(8, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("x1", "manual", "X1", false, "b"),
                step("x2", "manual", "X2", true, "x1"),
                step("c", "manual", "C1", false, "x2"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 9: x1 and x2 both optional, otherwise same as version 7. */
    static FlowDefinition v9() {
        return new FlowDefinition(9, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("x1", "manual", "X1", true, "b"),
                step("x2", "manual", "X2", true, "x1"),
                step("c", "manual", "C1", false, "x2"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 10: x1 optional (pred b), x2 required (pred x1), c pred x2. */
    static FlowDefinition v10() {
        return new FlowDefinition(10, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("x1", "manual", "X1", true, "b"),
                step("x2", "manual", "X2", false, "x1"),
                step("c", "manual", "C1", false, "x2"),
                step("d", "auto", "D1", false, "c")));
    }

    /** Version 11: add y with predecessor a; d's predecessors become c and y. */
    static FlowDefinition v11() {
        return new FlowDefinition(11, List.of(
                step("a", "auto", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("c", "manual", "C1", false, "b"),
                step("d", "auto", "D1", false, "c", "y"),
                step("y", "manual", "Y1", false, "a")));
    }

    /** Version 12: version 1 with a's type changed from auto to manual. */
    static FlowDefinition v12() {
        return new FlowDefinition(12, List.of(
                step("a", "manual", "A1", false),
                step("b", "manual", "B1", false, "a"),
                step("c", "manual", "C1", false, "b"),
                step("d", "auto", "D1", false, "c")));
    }

    static FlowDefinition version(int version) {
        return switch (version) {
            case 1 -> v1();
            case 2 -> v2();
            case 3 -> v3();
            case 4 -> v4();
            case 5 -> v5();
            case 6 -> v6();
            case 7 -> v7();
            case 8 -> v8();
            case 9 -> v9();
            case 10 -> v10();
            case 11 -> v11();
            case 12 -> v12();
            default -> throw new IllegalArgumentException("no fixture for version " + version);
        };
    }

    /** A fully wired world with all twelve versions published and the three instances at the
     * prescribed states. */
    static final class World {
        final Registry registry = new Registry();

        World() {
            registry.publish(v1());
            registry.start(JIA);
            registry.start(YI);
            registry.start(BING);

            // 甲: completed a, b -> active c (revision 2)
            registry.completeStep(JIA, "a");
            registry.completeStep(JIA, "b");
            // 乙: completed a -> active b (revision 1)
            registry.completeStep(YI, "a");
            // 丙: completed a, b, c -> active d (revision 3)
            registry.completeStep(BING, "a");
            registry.completeStep(BING, "b");
            registry.completeStep(BING, "c");

            for (int v = 2; v <= 12; v++) {
                registry.publish(version(v));
            }
        }

        MigrationReport check(String instanceId, int targetVersion) {
            return registry.checkMigration(instanceId, targetVersion);
        }

        InstanceState state(String instanceId) {
            return registry.getInstance(instanceId);
        }

        long revision(String instanceId) {
            return state(instanceId).revision();
        }

        /** Migrates using the revision the caller can currently observe. */
        long migrateCurrent(String instanceId, int targetVersion) {
            return registry.migrate(instanceId, targetVersion, revision(instanceId));
        }
    }
}
