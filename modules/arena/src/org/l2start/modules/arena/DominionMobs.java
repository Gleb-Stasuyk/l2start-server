package org.l2start.modules.arena;

/**
 * Pure Dominion mob scaling and lane-creep rewards. No Mobius types.
 *
 * <p><b>Level rule:</b> newly spawned lane creeps (and flank pack tier) track the average level of
 * living heroes in the match (players and bots), clamped to {@code [startLevel, 80]}. Base templates
 * are written for {@link #BASE_LEVEL} (match start); combat stats are multiplied by
 * {@link #statMul(int)} so a level-20 wave is weak and a level-60 wave hits like mid-game stock.
 *
 * <p><b>Creep vs creep:</b> base HP/ATK/DEF are chosen so equal-level creeps kill each other in a
 * handful of hits (not tens of seconds). Both sides scale by the same multiplier, so fight length
 * stays short at every level.
 */
final class DominionMobs {
    /** Templates and formulas are authored for match-start level. */
    static final int BASE_LEVEL = 20;
    static final int MAX_LEVEL = 80;

    /** Melee lane creep base HP at {@link #BASE_LEVEL} (XML). */
    static final int MELEE_BASE_HP = 1400;
    /** Ranged lane creep base HP at {@link #BASE_LEVEL} (XML). */
    static final int RANGED_BASE_HP = 1000;
    static final int MELEE_BASE_PATK = 220;
    static final int RANGED_BASE_PATK = 260;
    static final int MELEE_BASE_PDEF = 110;
    static final int RANGED_BASE_PDEF = 90;

    private DominionMobs() {
    }

    /**
     * Average of living hero levels, rounded, clamped to {@code [startLevel, 80]}.
     * Empty list → {@code startLevel}.
     */
    static int heroLevel(Iterable<Integer> levels, int startLevel) {
        final int lo = clampLevel(startLevel);
        if (levels == null) {
            return lo;
        }
        long sum = 0;
        int n = 0;
        for (Integer lv : levels) {
            if (lv == null) {
                continue;
            }
            sum += clampLevel(lv);
            n++;
        }
        if (n == 0) {
            return lo;
        }
        return clampLevel((int) Math.round(sum / (double) n));
    }

    /** Lane creep / flank tier level equals the current hero average (1:1). */
    static int creepLevel(int heroLevel) {
        return clampLevel(heroLevel);
    }

    /**
     * Combat stat multiplier vs {@link #BASE_LEVEL} templates.
     * {@code 1 + 0.07 * (level - 20)} → L20 = 1.0, L40 ≈ 2.4, L60 ≈ 3.8, L80 ≈ 5.2.
     */
    static double statMul(int level) {
        final int lv = clampLevel(level);
        return 1.0 + (0.07 * (lv - BASE_LEVEL));
    }

    /**
     * Flank / Mini-RB pack tier 0..4 from hero level (not match timer):
     * 20–29 → 0, 30–39 → 1, 40–51 → 2, 52–63 → 3, 64+ → 4.
     */
    static int flankTier(int heroLevel) {
        final int lv = clampLevel(heroLevel);
        if (lv < 30) {
            return 0;
        }
        if (lv < 40) {
            return 1;
        }
        if (lv < 52) {
            return 2;
        }
        if (lv < 64) {
            return 3;
        }
        return 4;
    }

    /**
     * Flat lane-creep EXP pool (before {@code DominionExpRate} and split). Templates ship with
     * {@code exp=0}; this replaces stock acquire. {@code 500 + level² × 2} (L20=1300, L40=3700, L80=13300).
     */
    static long laneCreepExp(int level) {
        final int lv = clampLevel(level);
        return 500L + ((long) lv * lv * 2L);
    }

    /** Flat lane-creep SP pool before rate/split: about 5% of EXP. */
    static long laneCreepSp(int level) {
        return Math.max(1L, laneCreepExp(level) / 20L);
    }

    /**
     * Full last-hit adena pool for a lane creep (before last-hit / split). {@code 15 × level}:
     * L20 = 300, L40 = 600, L80 = 1200. Below a hero kill ({@code DominionKillAdena} 5000) and
     * well under a D-grade GM-shop piece at {@code DominionGmShopRate} 5% (~9k for Mithril
     * Breastplate). {@code DominionAdenaRate} still applies only to flank stock drops.
     */
    static long laneCreepAdena(int level) {
        return 15L * clampLevel(level);
    }

    /**
     * Absolute HP for a lane creep after level scale (melee or ranged base × {@link #statMul}).
     */
    static int scaledHp(boolean ranged, int level) {
        final double mul = statMul(level);
        final int base = ranged ? RANGED_BASE_HP : MELEE_BASE_HP;
        return Math.max(1, (int) Math.round(base * mul));
    }

    static int scaledPAtk(boolean ranged, int level) {
        final double mul = statMul(level);
        final int base = ranged ? RANGED_BASE_PATK : MELEE_BASE_PATK;
        return Math.max(1, (int) Math.round(base * mul));
    }

    static int scaledPDef(boolean ranged, int level) {
        final double mul = statMul(level);
        final int base = ranged ? RANGED_BASE_PDEF : MELEE_BASE_PDEF;
        return Math.max(1, (int) Math.round(base * mul));
    }

    static int clampLevel(int level) {
        if (level < 1) {
            return 1;
        }
        if (level > MAX_LEVEL) {
            return MAX_LEVEL;
        }
        return level;
    }

    /**
     * Who gets EXP when a lane creep dies: always the opposing side's living heroes (players and
     * bots). Own side never. Adena uses {@link #laneCreepAdena(int)} with last-hit / split in
     * {@link ArenaDominion}.
     */
    static boolean expToOpposingTeam() {
        return true;
    }
}
