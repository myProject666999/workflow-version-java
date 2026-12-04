package example.workflow;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Pure, side-effect-free migration planning.
 *
 * <p>The algorithm implements the rules of the task specification verbatim:
 * <ol>
 *   <li>collect the three blocker kinds and short-circuit to a blocker-only report when any
 *       exists;</li>
 *   <li>otherwise compute the backfill closure of new steps that feed an original active step
 *       (directly or through other backfill steps);</li>
 *   <li>classify the backfill set in topological layers (ids sorted inside a layer): optional
 *       steps whose predecessors are all completed/skipped go to the skip list, the rest to the
 *       backfill list;</li>
 *   <li>compute the late closure among the remaining new steps (every successor already done or
 *       itself late);</li>
 *   <li>downgrade original active steps that still have a pending target predecessor, counting
 *       this plan's skip/late steps as skipped;</li>
 *   <li>derive the post-migration active set from the retained original active steps plus the
 *       backfill/ordinary-new steps whose predecessors are all completed or skipped.</li>
 * </ol>
 * No clock, no randomness, no mutation of the input sets.
 */
final class MigrationPlanner {

    private MigrationPlanner() {
    }

    static MigrationReport plan(FlowDefinition oldDefinition,
                                FlowDefinition target,
                                Set<String> completed,
                                Set<String> active,
                                Set<String> skipped) {
        List<BlockingItem> blockers = detectBlockers(oldDefinition, target, completed, active, skipped);
        if (!blockers.isEmpty()) {
            return MigrationReport.blocked(blockers);
        }
        return buildPlan(oldDefinition, target, completed, active, skipped);
    }

    // ------------------------------------------------------------------ blockers

    private static List<BlockingItem> detectBlockers(FlowDefinition oldDefinition,
                                                    FlowDefinition target,
                                                    Set<String> completed,
                                                    Set<String> active,
                                                    Set<String> skipped) {
        List<BlockingItem> blockers = new ArrayList<>();

        for (String stepId : sorted(active)) {
            StepDefinition current = oldDefinition.step(stepId);
            StepDefinition inTarget = target.step(stepId);
            if (inTarget == null) {
                blockers.add(new BlockingItem(BlockingItem.ACTIVE_STEP_REMOVED, stepId));
            } else if (current != null && !current.type().equals(inTarget.type())) {
                blockers.add(new BlockingItem(BlockingItem.ACTIVE_STEP_TYPE_CHANGED, stepId));
            }
        }

        for (String stepId : sorted(completed)) {
            StepDefinition current = oldDefinition.step(stepId);
            StepDefinition inTarget = target.step(stepId);
            if (inTarget == null || current == null) {
                // A completed step deleted in the target is explicitly not a blocker.
                continue;
            }
            if (!current.outputShape().equals(inTarget.outputShape())) {
                boolean hasUnfinishedDirectSuccessor = target.directSuccessors(stepId).stream()
                        .anyMatch(successor -> !completed.contains(successor)
                                && !skipped.contains(successor));
                if (hasUnfinishedDirectSuccessor) {
                    blockers.add(new BlockingItem(BlockingItem.OUTPUT_SHAPE_CHANGED, stepId));
                }
            }
        }

        blockers.sort(BlockingItem.ordering());
        return blockers;
    }

    // ---------------------------------------------------------------------- plan

    private static MigrationReport buildPlan(FlowDefinition oldDefinition,
                                            FlowDefinition target,
                                            Set<String> completed,
                                            Set<String> active,
                                            Set<String> skipped) {
        Set<String> originalActive = new LinkedHashSet<>(active);

        List<String> newStepIds = new ArrayList<>();
        for (String id : target.stepIds()) {
            if (!oldDefinition.hasStep(id)) {
                newStepIds.add(id);
            }
        }
        newStepIds.sort(String::compareTo);
        Set<String> newSteps = new LinkedHashSet<>(newStepIds);

        // 1) Backfill closure: new, not-yet-completed steps with a direct successor that is an
        //    original active step or already in the backfill set.
        Set<String> backfill = new LinkedHashSet<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (String id : newStepIds) {
                if (backfill.contains(id) || completed.contains(id)) {
                    continue;
                }
                for (String successor : target.directSuccessors(id)) {
                    if (originalActive.contains(successor) || backfill.contains(successor)) {
                        backfill.add(id);
                        grew = true;
                        break;
                    }
                }
            }
        }

        // 2) Classify the backfill set in topological layers; ids ordered within each layer.
        List<String> backfillOrder = topologicalLayers(backfill, target);
        Set<String> countedSkipped = new LinkedHashSet<>(skipped);
        List<String> skipSteps = new ArrayList<>();
        List<String> backfillSteps = new ArrayList<>();
        for (String id : backfillOrder) {
            StepDefinition step = target.step(id);
            boolean predecessorsSatisfied = step.predecessors().stream()
                    .allMatch(p -> completed.contains(p) || countedSkipped.contains(p));
            if (step.optional() && predecessorsSatisfied) {
                skipSteps.add(id);
                countedSkipped.add(id); // this plan's skip counts as skipped downstream
            } else {
                backfillSteps.add(id);
            }
        }

        // 3) Late closure among new steps outside the backfill set.
        Set<String> late = new LinkedHashSet<>();
        Set<String> alreadyDone = new LinkedHashSet<>(completed);
        alreadyDone.addAll(skipped);
        grew = true;
        while (grew) {
            grew = false;
            for (String id : newStepIds) {
                if (backfill.contains(id) || late.contains(id) || completed.contains(id)) {
                    continue;
                }
                List<String> successors = target.directSuccessors(id);
                if (successors.isEmpty()) {
                    continue;
                }
                boolean allSuccessorsSettled = successors.stream()
                        .allMatch(s -> alreadyDone.contains(s) || late.contains(s));
                if (allSuccessorsSettled) {
                    late.add(id);
                    grew = true;
                }
            }
        }

        // Skip/late steps of this plan are treated as skipped for the downgrade judgment.
        Set<String> skippedAfterPlan = new LinkedHashSet<>(skipped);
        skippedAfterPlan.addAll(skipSteps);
        skippedAfterPlan.addAll(late);

        // 4) Downgrade original active steps with a still-pending target predecessor.
        List<String> downgraded = new ArrayList<>();
        for (String id : sorted(originalActive)) {
            StepDefinition targetStep = target.step(id);
            if (targetStep == null) {
                // Impossible here: removal of an active step is a blocker.
                continue;
            }
            boolean hasPendingPredecessor = targetStep.predecessors().stream()
                    .anyMatch(p -> !completed.contains(p) && !skippedAfterPlan.contains(p));
            if (hasPendingPredecessor) {
                downgraded.add(id);
            }
        }

        // 5) Resulting active set after atomic application of the plan.
        Set<String> activeAfter = new TreeSet<>();
        for (String id : originalActive) {
            if (!downgraded.contains(id)) {
                activeAfter.add(id);
            }
        }
        for (String id : backfillSteps) {
            if (allPredecessorsSettled(id, target, completed, skippedAfterPlan)) {
                activeAfter.add(id);
            }
        }
        for (String id : newStepIds) {
            if (backfill.contains(id) || late.contains(id) || completed.contains(id)) {
                continue;
            }
            if (allPredecessorsSettled(id, target, completed, skippedAfterPlan)) {
                activeAfter.add(id);
            }
        }

        return MigrationReport.plan(skipSteps, backfillSteps, new ArrayList<>(late), downgraded,
                new ArrayList<>(activeAfter));
    }

    private static boolean allPredecessorsSettled(String stepId, FlowDefinition target,
                                                 Set<String> completed, Set<String> skipped) {
        return target.step(stepId).predecessors().stream()
                .allMatch(p -> completed.contains(p) || skipped.contains(p));
    }

    /**
     * Orders the given nodes by longest-path topological layer over the subgraph induced by
     * {@code nodes}; each layer is sorted by step id. Edges always go from a lower layer to a
     * higher one because the target graph is acyclic.
     */
    private static List<String> topologicalLayers(Set<String> nodes, FlowDefinition target) {
        Map<String, Integer> layerMemo = new HashMap<>();
        for (String node : nodes) {
            layerOf(node, nodes, target, layerMemo);
        }
        Map<Integer, List<String>> layers = new TreeMap<>(Comparator.naturalOrder());
        for (String node : nodes) {
            layers.computeIfAbsent(layerMemo.get(node), k -> new ArrayList<>()).add(node);
        }
        List<String> ordered = new ArrayList<>();
        for (List<String> layer : layers.values()) {
            layer.sort(String::compareTo);
            ordered.addAll(layer);
        }
        return ordered;
    }

    private static int layerOf(String node, Set<String> nodes, FlowDefinition target,
                               Map<String, Integer> memo) {
        Integer cached = memo.get(node);
        if (cached != null) {
            return cached;
        }
        int layer = 0;
        for (String predecessor : target.step(node).predecessors()) {
            if (nodes.contains(predecessor)) {
                layer = Math.max(layer, layerOf(predecessor, nodes, target, memo) + 1);
            }
        }
        memo.put(node, layer);
        return layer;
    }

    private static List<String> sorted(Set<String> ids) {
        List<String> list = new ArrayList<>(ids);
        list.sort(String::compareTo);
        return list;
    }
}
