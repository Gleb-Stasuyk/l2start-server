package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.actor.Creature;

/** Since API 1.16 (hook P14-DAMAGE-BLOCK): may cancel HP damage (attacks, skills, DoT, summons) before it is applied. */
@FunctionalInterface
public interface DamageFilter {
    /**
     * @param target the creature that would lose HP
     * @param attacker the damage source (player, summon, NPC), may be null
     * @return true = no damage at all
     */
    boolean block(Creature target, Creature attacker);
}
