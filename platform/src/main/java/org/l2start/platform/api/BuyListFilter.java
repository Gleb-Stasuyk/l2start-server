package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.actor.Player;

/** API 1.17: a module allows a player to buy from a buylist without a merchant (the standard GM shop lists, free). */
public interface BuyListFilter {
    /**
     * @param player the buyer
     * @param listId the buylist id of the RequestBuyItem packet
     * @return true = the module opened this list for this player: no merchant target and no NPC binding is required
     */
    boolean allow(Player player, int listId);
}
