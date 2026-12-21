package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/** Since API 1.15 (hook P13-ITEM-USE): may refuse the use of a non-equipment item (potions, scrolls, pet collars...). */
@FunctionalInterface
public interface ItemUseFilter {
    /**
     * Called before the stock item handler. Send the player a message yourself when refusing.
     * @return false = the item is not used (not consumed)
     */
    boolean allow(Player player, Item item);
}
