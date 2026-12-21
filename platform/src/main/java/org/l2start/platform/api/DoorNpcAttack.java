package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.instance.Door;

/**
 * Since API 1.18 (hook P16-DOOR-NPC). Stock {@code Door.isAutoAttackable} is false for every NPC. A module may allow
 * an NPC to hit a door it owns (defense gates). Without listeners the stock result stands.
 */
@FunctionalInterface
public interface DoorNpcAttack {
    /**
     * @return true = this NPC may damage this door; false = stock refusal
     */
    boolean allow(Door door, Creature attacker);
}
