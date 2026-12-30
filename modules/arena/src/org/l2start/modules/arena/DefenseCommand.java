package org.l2start.modules.arena;

/**
 * Defense stage 5, pure numbers: gate levels, the guard cap, and when the commandant talks.
 * Doors, adena and the NPCs are applied by {@link ArenaDefense}.
 */
final class DefenseCommand {
    static final int MAX_LEVEL = 5;
    static final int COMMANDANT = 95108;
    static final int GUARD_FIRST = 95110;
    static final int GUARD_LAST = 95121;
    static final int ROLES = 4;
    /** Tank, archer, mage, healer. */
    static final int TANK = 0;
    static final int ARCHER = 1;
    static final int MAGE = 2;
    static final int HEALER = 3;

    private DefenseCommand() {
    }

    /** Next fortification level, or -1 when the line is already at {@link #MAX_LEVEL}. */
    static int nextLevel(int level) {
        if ((level < 0) || (level >= MAX_LEVEL)) {
            return -1;
        }
        return level + 1;
    }

    /**
     * Gate HP. Level 0 is the base. Level 1 uses {@code percent[0]} (150 = 1.5x), and so on.
     * A missing row keeps the base.
     */
    static int gateHp(int base, int level, int[] percent) {
        final int safe = Math.max(1, base);
        if ((level <= 0) || (percent == null) || (percent.length == 0)) {
            return safe;
        }
        final int row = Math.min(level, percent.length) - 1;
        final long hp = (long) safe * Math.max(100, percent[row]) / 100L;
        return (int) Math.min(Integer.MAX_VALUE, Math.max(1, hp));
    }

    /** Defence multiplier. Level 0 is 1. {@code percent} is the same shape as {@link #gateHp}. */
    static double gateDef(int level, int[] percent) {
        if ((level <= 0) || (percent == null) || (percent.length == 0)) {
            return 1;
        }
        final int row = Math.min(level, percent.length) - 1;
        return Math.max(100, percent[row]) / 100.0;
    }

    /**
     * A new guard fits while fewer than {@code limit} hired guards are still alive.
     * {@code limit <= 0} refuses hire (config {@code DefenseGuardLimit=0}). Use
     * {@link #hireLimit} so a buffer run passes {@link Integer#MAX_VALUE} (no cap).
     */
    static boolean canHire(int living, int limit) {
        return (living >= 0) && (limit > 0) && (living < limit);
    }

    /**
     * Hire cap for this run. With the optional buffer NPC there is no cap
     * ({@link Integer#MAX_VALUE}); otherwise the configured {@code DefenseGuardLimit}.
     */
    static int hireLimit(int configLimit, boolean bufferNpc) {
        return bufferNpc ? Integer.MAX_VALUE : Math.max(0, configLimit);
    }

    /** True when this run has no guard hire cap (buffer NPC was chosen at start). */
    static boolean unlimitedGuards(boolean bufferNpc) {
        return bufferNpc;
    }

    /** The commandant works for the whole run, and not for a dead player. */
    static boolean open(boolean dead) {
        return !dead;
    }

    static int guardId(int tier, int role) {
        return GUARD_FIRST + (tier * ROLES) + role;
    }

    static boolean guard(int npcId) {
        return (npcId >= GUARD_FIRST) && (npcId <= GUARD_LAST);
    }

    static int tierOf(int npcId) {
        return (npcId - GUARD_FIRST) / ROLES;
    }

    static int roleOf(int npcId) {
        return (npcId - GUARD_FIRST) % ROLES;
    }

    /**
     * Free reinforcements when the yard crystal falls: one of each role at tier 0.
     * They do not count toward {@code DefenseGuardLimit}.
     */
    static int[] reinforcementRoles() {
        return new int[] { TANK, ARCHER, MAGE, HEALER };
    }

    /** Tier for yard-crystal reinforcements (Shieldbearer I … Healer I). */
    static int reinforcementTier() {
        return 0;
    }

    /** Hired guards count toward the limit; free reinforcements do not. */
    static boolean countsTowardLimit(boolean freeReinforcement) {
        return !freeReinforcement;
    }
}
