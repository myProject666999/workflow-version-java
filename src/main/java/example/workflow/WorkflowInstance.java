package example.workflow;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Mutable, package-private instance state. Every read-modify-write sequence in {@link Registry}
 * holds {@link #lock}; the lock makes complete/migrate commit points linearizable and gives the
 * revision check its optimistic-concurrency meaning.
 */
final class WorkflowInstance {

    final String id;
    final ReentrantLock lock = new ReentrantLock();

    int fixedVersion;
    final Set<String> completed = new HashSet<>();
    final Set<String> active = new HashSet<>();
    final Set<String> skipped = new HashSet<>();
    long revision;

    WorkflowInstance(String id, int fixedVersion, java.util.List<String> initialActive) {
        this.id = id;
        this.fixedVersion = fixedVersion;
        this.active.addAll(initialActive);
    }

    InstanceState snapshot() {
        return new InstanceState(id, fixedVersion,
                Set.copyOf(completed), Set.copyOf(active), Set.copyOf(skipped), revision);
    }
}
