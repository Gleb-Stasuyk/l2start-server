package org.l2start.modules.arena;

/**
 * Duration of Loadouts / commandant buffs on the arena server (lobby Arena Manager, Defense master,
 * match/waves restore, commandant pack). Pure helpers for unit tests; application uses Mobius
 * {@code Skill.applyEffects(caster, target, false, seconds)}.
 */
public final class ArenaBuffs {
    /** Default and documented value of {@code DefenseBuffSeconds} in {@code module.json}. */
    public static final int DEFAULT_SECONDS = 3600;

    private ArenaBuffs() {
    }

    /**
     * Abnormal time passed to {@code applyEffects}. {@code 0} (or less) means leave the stock skill
     * duration that {@code applyEffects} would set without an override.
     */
    public static int seconds(int configured) {
        return Math.max(0, configured);
    }
}
