package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/**
 * Since API 1.19 (hook P17-NPC-FIGHT). Stock {@code Monster.isAutoAttackable} is false when the attacker is another
 * Monster, so no Monster-type NPC can fight a monster. A module may allow it for NPCs it owns (defense guards vs wave
 * mobs). Without listeners the stock result stands.
 */
@FunctionalInterface
public interface NpcFight {
    /**
     * @return true = attacker may fight target; false = stock refusal
     */
    boolean allow(Monster target, Creature attacker);
}
