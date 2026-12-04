package example.workflow;

import java.util.Set;

/**
 * Immutable point-in-time view of a {@link WorkflowInstance}, safe to read outside the registry
 * lock.
 *
 * @param id            instance number
 * @param fixedVersion  the published version this instance is pinned to
 * @param completed     ids of completed steps
 * @param active        ids of currently active steps
 * @param skipped       ids of skipped steps (including steps classified late/skip by a migration)
 * @param revision      optimistic-concurrency revision, incremented on every state change
 */
public record InstanceState(
        String id,
        int fixedVersion,
        Set<String> completed,
        Set<String> active,
        Set<String> skipped,
        long revision) {

    public InstanceState {
        completed = Set.copyOf(completed);
        active = Set.copyOf(active);
        skipped = Set.copyOf(skipped);
    }
}
