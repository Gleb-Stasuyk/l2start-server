package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Dominion bot roster and lane objectives (pure). Support core first, then non-summoner DPS.
 * Orders steer the lane like Dota: push mid, defend the ancient, farm flanks, or follow.
 */
final class DominionBots {
    /** Cardinal (Bishop), Spectral Dancer (BD), Sword Muse (SWS), Hierophant (PP) — fill order. */
    static final int[] SUPPORT_CORE = { 97, 107, 100, 98 };
    /** Arcana Lord, Elemental Master, Spectral Master — never in the Dominion bot pool. */
    static final Set<Integer> SUMMONERS = Set.of(96, 104, 111);

    enum Order {
        PUSH,
        DEFEND,
        FARM,
        FOLLOW,
        AUTO
    }

    enum Objective {
        PUSH_LANE,
        DEFEND_BASE,
        FARM_NORTH,
        FARM_SOUTH,
        MINI_RB,
        FOLLOW,
        ENEMY
    }

    private DominionBots() {
    }

    /** Arena 3rd professions minus summoners (and minus supports when building the DPS pool). */
    static List<Integer> dpsPool(Set<Integer> arenaClasses) {
        final List<Integer> out = new ArrayList<>();
        if (arenaClasses == null) {
            return out;
        }
        for (int id : arenaClasses) {
            if (SUMMONERS.contains(id) || isSupport(id)) {
                continue;
            }
            out.add(id);
        }
        out.sort(null);
        return out;
    }

    static boolean isSupport(int classId) {
        for (int id : SUPPORT_CORE) {
            if (id == classId) {
                return true;
            }
        }
        return false;
    }

    static boolean isSummoner(int classId) {
        return SUMMONERS.contains(classId);
    }

    /**
     * {@code slots} bot class ids for one side. Guarantees support core in priority order when slots allow
     * (team size &lt; 4 → first N supports only). Remaining slots: random non-summoner DPS from the pool.
     */
    static List<Integer> lineup(int slots, List<Integer> dps, Random rnd) {
        final List<Integer> out = new ArrayList<>();
        if (slots < 1) {
            return out;
        }
        final int support = Math.min(slots, SUPPORT_CORE.length);
        for (int i = 0; i < support; i++) {
            out.add(SUPPORT_CORE[i]);
        }
        final List<Integer> pool = (dps == null) || dps.isEmpty() ? List.of() : dps;
        while (out.size() < slots) {
            if (pool.isEmpty()) {
                // Fallback: repeat last support rather than insert a summoner.
                out.add(SUPPORT_CORE[out.size() % SUPPORT_CORE.length]);
            } else {
                out.add(pool.get(rnd.nextInt(pool.size())));
            }
        }
        return out;
    }

    /**
     * Enemy-team auto objective: contest Mini-RB when up; if own ancient is much lower HP farm flanks to catch up
     * on levels/adena; otherwise push the central lane.
     */
    static Objective enemyAuto(int ownAncientHpPct, int theirAncientHpPct, boolean miniRbUp, DominionRules.Side side) {
        if (miniRbUp) {
            return Objective.MINI_RB;
        }
        if (ownAncientHpPct + 25 < theirAncientHpPct) {
            return ThreadLocalRandomGate.farm(side);
        }
        return Objective.PUSH_LANE;
    }

    /** Player order → objective for allied bots. */
    static Objective fromOrder(Order order, DominionRules.Side side, boolean miniRbUp) {
        if (miniRbUp && (order == Order.AUTO)) {
            return Objective.MINI_RB;
        }
        return switch (order) {
            case PUSH -> Objective.PUSH_LANE;
            case DEFEND -> Objective.DEFEND_BASE;
            case FARM -> ThreadLocalRandomGate.farm(side);
            case FOLLOW -> Objective.FOLLOW;
            case AUTO -> Objective.PUSH_LANE;
        };
    }

    /** Tiny indirection so unit tests can call farm without importing ThreadLocalRandom in assertions. */
    static final class ThreadLocalRandomGate {
        private ThreadLocalRandomGate() {
        }

        static Objective farm(DominionRules.Side side) {
            // Deterministic preference by side so tests stay stable without a Random param.
            return side == DominionRules.Side.BLUE ? Objective.FARM_NORTH : Objective.FARM_SOUTH;
        }
    }

    /** Tier index 0..4 (D..S) from match elapsed seconds and total match length. */
    static int mobTier(long elapsedMs, int matchSeconds) {
        if (matchSeconds <= 0) {
            return 0;
        }
        final double t = Math.max(0, elapsedMs) / (matchSeconds * 1000.0);
        if (t < 0.2) {
            return 0;
        }
        if (t < 0.4) {
            return 1;
        }
        if (t < 0.6) {
            return 2;
        }
        if (t < 0.8) {
            return 3;
        }
        return 4;
    }
}
