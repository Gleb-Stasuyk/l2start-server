package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/** FIFO queue of player object ids for 1x1 (pure logic, thread-safe, unit tested). */
public final class MatchQueue {
    private final Set<Integer> ids = new LinkedHashSet<>();

    public synchronized boolean join(int id) {
        return ids.add(id);
    }

    public synchronized boolean leave(int id) {
        return ids.remove(id);
    }

    public synchronized boolean contains(int id) {
        return ids.contains(id);
    }

    public synchronized int size() {
        return ids.size();
    }

    /** Puts the id back at the head (its opponent was lost before the match started). */
    public synchronized void requeueFirst(int id) {
        final List<Integer> rest = new ArrayList<>(ids);
        rest.remove(Integer.valueOf(id));
        ids.clear();
        ids.add(id);
        ids.addAll(rest);
    }

    /**
     * Removes ids that are no longer valid, then takes the two oldest valid ids.
     * @return {a, b} or null when fewer than two valid players wait
     */
    public synchronized int[] pollPair(IntPredicate valid) {
        ids.removeIf(id -> !valid.test(id));
        if (ids.size() < 2) {
            return null;
        }
        final var it = ids.iterator();
        final int a = it.next();
        it.remove();
        final int b = it.next();
        it.remove();
        return new int[] { a, b };
    }
}
