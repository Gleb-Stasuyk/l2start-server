package org.l2start.modules.arena;

/**
 * Pure lane / ancient rules for Dominion (Dota-like): wave size, spawn caps, route anchors, victory.
 * No Mobius types.
 */
final class DominionLane {
    enum Role {
        MELEE,
        RANGED
    }

    private DominionLane() {
    }

    /** Melee + ranged in one wave (Dota-like pack). */
    static int waveSize(int melee, int ranged) {
        return Math.max(0, melee) + Math.max(0, ranged);
    }

    /**
     * Refuse a new wave when {@code alive + wave} would exceed {@code maxAlive}.
     * Prevents unbounded creep stacking if a side never fights.
     */
    static boolean canSpawn(int alive, int maxAlive, int wave) {
        if (wave <= 0) {
            return false;
        }
        if (maxAlive <= 0) {
            return true;
        }
        return alive + wave <= maxAlive;
    }

    /**
     * Advance along anchors while within {@code reach} of the current index.
     * Returns the destination index to MOVE_TO (clamped to last).
     */
    static int marchIndex(int[][] anchors, int idx, int x, int y, int reach) {
        if ((anchors == null) || (anchors.length == 0)) {
            return 0;
        }
        final int cap = anchors.length - 1;
        int at = Math.max(0, Math.min(idx, cap));
        final long limit = (long) Math.max(1, reach) * Math.max(1, reach);
        while (at < cap) {
            final long dx = (long) anchors[at][0] - x;
            final long dy = (long) anchors[at][1] - y;
            if ((dx * dx) + (dy * dy) > limit) {
                break;
            }
            at++;
        }
        return at;
    }

    /**
     * Winner: destroy the enemy ancient. On the timer, higher remaining ancient HP wins; equal → DRAW.
     * Both dead (rare) → DRAW. Neither dead and time left → NONE.
     */
    static DominionRules.Winner decide(boolean blueAncientDead, boolean redAncientDead, int blueAncientHp, int redAncientHp, boolean timeUp) {
        if (redAncientDead && !blueAncientDead) {
            return DominionRules.Winner.BLUE;
        }
        if (blueAncientDead && !redAncientDead) {
            return DominionRules.Winner.RED;
        }
        if (blueAncientDead && redAncientDead) {
            return DominionRules.Winner.DRAW;
        }
        if (!timeUp) {
            return DominionRules.Winner.NONE;
        }
        if (blueAncientHp > redAncientHp) {
            return DominionRules.Winner.BLUE;
        }
        if (redAncientHp > blueAncientHp) {
            return DominionRules.Winner.RED;
        }
        return DominionRules.Winner.DRAW;
    }

    /** Percent 0..100 for HUD (dead → 0). */
    static int hpPercent(int current, int max) {
        if (max <= 0) {
            return 0;
        }
        if (current <= 0) {
            return 0;
        }
        return (int) Math.min(100, Math.round(100.0 * current / max));
    }
}
