package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Since API 1.22 (hook P18-LEVEL-VITALS): may skip the stock full HP/MP/CP restore on level-up
 * (keep current vitals, clamped to the new max).
 */
@FunctionalInterface
public interface LevelUpVitalsFilter {
    /**
     * @param player the player whose level just increased
     * @return true = do not refill HP/MP/CP to max; keep current values (clamped to new max)
     */
    boolean keep(Player player);
}
