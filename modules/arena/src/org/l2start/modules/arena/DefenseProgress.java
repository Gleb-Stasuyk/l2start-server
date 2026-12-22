package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;

/**
 * Defense stage 3, pure numbers: who the player becomes for the run, how a kill is split, and the snapshot that
 * must come back unchanged. Gear and the actual player are applied by {@link ArenaDefense}.
 */
final class DefenseProgress {
    /** Mithril breastplate, helmet, gaiters, Hoplon, Saber. */
    private static final int[] HEAVY = { 58, 47, 59, 628, 123 };
    /** Reinforced Leather set and a Saber. Elves and dark elves. */
    private static final int[] LIGHT = { 394, 416, 2422, 123 };
    /** Tunic of Knowledge and a Bone Staff. */
    private static final int[] MAGE = { 436, 469, 2447, 178 };
    /** Elven earring, ring, necklace. */
    private static final int[] JEWELRY = { 850, 850, 881, 881, 913 };
    static final int SOULSHOT_D = 1463;
    static final int SPIRITSHOT_D = 3948;
    static final int BONE_ARROW = 1341;

    /** Lobby character, the only state that may leave the run. */
    record Snap(int level, int classId, int baseClass, long exp, long sp, long adena, int deathPenalty) {
    }

    private DefenseProgress() {
    }

    /**
     * Template amount times the rate, split across the living players, integer division.
     * A remainder is dropped. Zero players or a non-positive rate pays nothing.
     */
    static long reward(long template, int rate, int players) {
        if ((template <= 0) || (rate <= 0) || (players <= 0)) {
            return 0;
        }
        return (template * rate) / players;
    }

    /**
     * Per-wave EXP scale from {@code DefenseExpWavePercent}: percent for {@code wave} (1-based), or 100 when
     * the list is missing/short/non-positive. Clamped to at least 1 when a positive value is present.
     */
    static int wavePercent(int wave, int... percents) {
        if ((percents == null) || (percents.length == 0) || (wave < 1)) {
            return 100;
        }
        final int idx = wave - 1;
        if (idx >= percents.length) {
            return 100;
        }
        final int p = percents[idx];
        return (p <= 0) ? 100 : p;
    }

    /** {@code DefenseExpRate} times the wave percent, integer division ({@code rate * percent / 100}). */
    static int effectiveRate(int rate, int wavePercent) {
        if ((rate <= 0) || (wavePercent <= 0)) {
            return 0;
        }
        return (rate * wavePercent) / 100;
    }

    /** Tier index for a wave. {@code from} is the first wave of each tier, ascending, starting at wave 1. */
    static int tier(int wave, int... from) {
        int t = 0;
        if (from != null) {
            for (int i = 0; i < from.length; i++) {
                if (wave >= from[i]) {
                    t = i;
                }
            }
        }
        return t;
    }

    /** D-grade body and weapon for the root class, then jewelry. Mages and elf fighters differ. */
    static List<Integer> kit(int rootClass) {
        final int[] body = switch (rootClass) {
            case 10, 25, 38, 49 -> MAGE;
            case 18, 31 -> LIGHT;
            default -> HEAVY;
        };
        final List<Integer> out = new ArrayList<>(body.length + JEWELRY.length);
        for (int id : body) {
            out.add(id);
        }
        for (int id : JEWELRY) {
            out.add(id);
        }
        return out;
    }

    static boolean mage(int rootClass) {
        return (rootClass == 10) || (rootClass == 25) || (rootClass == 38) || (rootClass == 49);
    }

    /** What the run writes over the snapshot. The snapshot itself is what leave() must restore. */
    static Snap enter(Snap lobby, int startLevel, int rootClass, long startExp, long startAdena) {
        return new Snap(startLevel, rootClass, rootClass, startExp, 0, startAdena, 0);
    }
}
