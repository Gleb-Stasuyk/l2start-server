package org.l2start.modules.arena;

import java.util.List;

/**
 * Wave-3 hostile bot pack: pure numbers for spawn timing and class lineup.
 * Spawn and combat are applied by {@link ArenaDefense}.
 */
final class DefenseRaiders {
    /** Sagittarius, Moonlight Sentinel, Phoenix Knight, Fortune Seeker. */
    static final List<Integer> CLASSES = List.of(92, 102, 90, 117);
    static final int WAVE = 3;

    private DefenseRaiders() {
    }

    /**
     * Mid-wave threshold: at least half of the planned mobs have already entered the field
     * (spawned count, including those already dead — not the current living mob list).
     */
    static int midCount(int planned) {
        if (planned <= 0) {
            return 1;
        }
        return (planned + 1) / 2;
    }

    /**
     * True once on wave {@link #WAVE} when enough mobs have entered ({@code spawned} = cumulative
     * entries this wave, not {@code living}) and the pack was not started yet.
     */
    static boolean shouldSpawn(int wave, int spawned, int planned, boolean already) {
        return !already && (wave == WAVE) && (planned > 0) && (spawned >= midCount(planned));
    }

    /** Level of the pack: strongest living defender, clamped to a fightable band for this wave. */
    static int level(int partyMaxLevel) {
        return Math.max(20, Math.min(80, partyMaxLevel));
    }
}
