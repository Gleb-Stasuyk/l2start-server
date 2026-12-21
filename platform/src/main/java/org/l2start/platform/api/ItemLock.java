package org.l2start.platform.api;

import org.l2jmobius.gameserver.entity.item.instance.Item;

/** Since API 1.15 (hook P13-ITEM-LOCK): items that must not leave their owner. */
@FunctionalInterface
public interface ItemLock {
    /** @return true = the item is not droppable, tradeable, sellable or depositable (destroying stays allowed) */
    boolean locked(Item item);
}
