package org.l2start.bots.brain.basic;

import java.util.List;
import java.util.Set;

import org.l2start.bots.api.NpcView;

/** Which monster of a wave a bot keeps hitting. Stay on the current one while it lives, else the nearest. */
final class WaveTargets {
    private WaveTargets() {
    }

    static int pick(Set<Integer> ids, List<NpcView> living, int current) {
        if ((living == null) || living.isEmpty()) {
            return 0;
        }
        for (NpcView n : living) {
            if ((n != null) && (n.objectId() == current) && ids.contains(current)) {
                return current;
            }
        }
        NpcView best = null;
        for (NpcView n : living) {
            if ((n == null) || !ids.contains(n.objectId())) {
                continue;
            }
            if ((best == null) || (n.distance() < best.distance())) {
                best = n;
            }
        }
        return best == null ? 0 : best.objectId();
    }
}
