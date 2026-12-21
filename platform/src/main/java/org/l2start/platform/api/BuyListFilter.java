package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.buylist.BuyListHolder;

/** Hook P15-BUYLIST (API 1.17, list/bought since 1.20): a module lets a player buy from a buylist without a merchant. */
public interface BuyListFilter {
    boolean allow(Player player, int listId);

    /**
     * API 1.20: the list the purchase is priced and checked against for this player (for example a paid copy of a free GM shop
     * list with the same id). null: the stock list of BuyListData.
     */
    default BuyListHolder list(Player player, int listId) {
        return null;
    }

    /** API 1.20: called for each item the player got from this purchase (for example to mark it as a run item). */
    default void bought(Player player, int listId, Item item) {
    }
}
