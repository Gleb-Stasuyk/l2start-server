package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * FIFO queue of ids (players for 1x1, party leaders for party mode). Pure logic, thread-safe, unit tested. Stage E5: remembers when
 * each id joined, so matchmaking can prefer close ratings with a window that widens the longer the oldest waits.
 */
public final class MatchQueue {
    private final Map<Integer, Long> joined = new LinkedHashMap<>();

    public synchronized boolean join(int id) {
        return join(id, System.currentTimeMillis());
    }

    public synchronized boolean join(int id, long now) {
        return joined.putIfAbsent(id, now) == null;
    }

    public synchronized boolean leave(int id) {
        return joined.remove(id) != null;
    }

    public synchronized boolean contains(int id) {
        return joined.containsKey(id);
    }

    public synchronized int size() {
        return joined.size();
    }

    /** Ids in queue order (snapshot). */
    public synchronized List<Integer> ids() {
        return new ArrayList<>(joined.keySet());
    }

    /** Join time in ms, or -1. */
    public synchronized long joinedAt(int id) {
        final Long t = joined.get(id);
        return t == null ? -1 : t;
    }

    /** Puts the id back at the head (its opponent was lost before the match started); it keeps its waiting time. */
    public synchronized void requeueFirst(int id) {
        final Long t = joined.get(id);
        final Map<Integer, Long> rest = new LinkedHashMap<>(joined);
        rest.remove(id);
        joined.clear();
        joined.put(id, t == null ? System.currentTimeMillis() : t);
        joined.putAll(rest);
    }

    /**
     * Removes ids that are no longer valid, then takes the two oldest valid ids (plain FIFO).
     * @return {a, b} or null when fewer than two valid ids wait
     */
    public synchronized int[] pollPair(IntPredicate valid) {
        return pollPair(valid, id -> 0, id -> Integer.MAX_VALUE);
    }

    /**
     * Rating matchmaking: removes invalid ids, then for the oldest id finds the oldest partner whose rating differs by no more than
     * the larger of the two windows; if none fits, tries the next oldest id, and so on.
     * @param rating id -> rating
     * @param window id -> allowed rating difference for this id now (grows with waiting time)
     * @return {a, b} (a waited longer) or null
     */
    public synchronized int[] pollPair(IntPredicate valid, IntUnaryOperator rating, IntUnaryOperator window) {
        joined.keySet().removeIf(id -> !valid.test(id));
        final List<Integer> list = new ArrayList<>(joined.keySet());
        for (int i = 0; i < list.size(); i++) {
            final int a = list.get(i);
            for (int j = i + 1; j < list.size(); j++) {
                final int b = list.get(j);
                final long diff = Math.abs((long) rating.applyAsInt(a) - rating.applyAsInt(b));
                if (diff <= Math.max(window.applyAsInt(a), window.applyAsInt(b))) {
                    joined.remove(a);
                    joined.remove(b);
                    return new int[] { a, b };
                }
            }
        }
        return null;
    }
}
