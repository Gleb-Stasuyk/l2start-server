package org.l2start.platform.hooks;

import java.util.List;

import org.l2jmobius.gameserver.data.xml.BuyListData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.holders.ItemHolder;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.mechanics.buylist.BuyListHolder;
import org.l2jmobius.gameserver.mechanics.buylist.Product;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.StatusUpdate;
import org.l2start.platform.api.BuyListFilter;

/**
 * Hook P15-BUYLIST (API 1.17): the stock purchase of RequestBuyItem for a buylist a module opened for the player, without a
 * merchant. Same checks as stock (product in the list, stackable count, weight, capacity, adena), no castle tax (no merchant),
 * and price 0 is allowed (the GM shop lists are free; the module decides which lists). Since API 1.20 the module may price the
 * purchase with its own copy of the list (BuyListFilter.list) and is told about every item given (BuyListFilter.bought).
 */
final class ModuleBuy {
    private ModuleBuy() {
    }

    /** @return true when a module allows this list for this player and the purchase (or its refusal) was handled here */
    static boolean buy(Player player, int listId, List<ItemHolder> items) {
        final BuyListFilter owner = BuyListHooks.owner(player, listId);
        if (owner == null) {
            return false;
        }
        final BuyListHolder own = owner.list(player, listId);
        final BuyListHolder buyList = (own != null) ? own : BuyListData.getInstance().getBuyList(listId);
        if ((buyList == null) || (items == null) || items.isEmpty()) {
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return true;
        }
        long subTotal = 0;
        long slots = 0;
        long weight = 0;
        for (ItemHolder i : items) {
            final Product product = buyList.getProductByItemId(i.getId());
            if ((product == null) || (i.getCount() < 1) || (!product.getItem().isStackable() && (i.getCount() > 1))) {
                player.sendPacket(ActionFailed.STATIC_PACKET);
                return true;
            }
            final int price = Math.max(0, product.getPrice());
            if (product.hasLimitedStock() && (i.getCount() > product.getCount())) {
                player.sendPacket(ActionFailed.STATIC_PACKET);
                return true;
            }
            if ((Inventory.MAX_ADENA / i.getCount()) < price) {
                player.sendPacket(ActionFailed.STATIC_PACKET);
                return true;
            }
            subTotal += i.getCount() * (long) price;
            if (subTotal > Inventory.MAX_ADENA) {
                player.sendPacket(ActionFailed.STATIC_PACKET);
                return true;
            }
            weight += i.getCount() * (long) product.getItem().getWeight();
            if (player.getInventory().getItemByItemId(product.getItemId()) == null) {
                slots++;
            }
        }
        if ((weight > Integer.MAX_VALUE) || !player.getInventory().validateWeight((int) weight)) {
            player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_WEIGHT_LIMIT);
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return true;
        }
        if ((slots > Integer.MAX_VALUE) || !player.getInventory().validateCapacity((int) slots)) {
            player.sendPacket(SystemMessageId.YOUR_INVENTORY_IS_FULL);
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return true;
        }
        if ((subTotal > 0) && !player.reduceAdena(ItemProcessType.BUY, (int) subTotal, null, false)) {
            player.sendPacket(SystemMessageId.YOU_DO_NOT_HAVE_ENOUGH_ADENA);
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return true;
        }
        for (ItemHolder i : items) {
            final Product product = buyList.getProductByItemId(i.getId());
            if (product.hasLimitedStock() && !product.decreaseCount(i.getCount())) {
                continue;
            }
            final Item got = player.getInventory().addItem(ItemProcessType.BUY, i.getId(), i.getCount(), player, null);
            if (got != null) {
                owner.bought(player, listId, got);
            }
        }
        final StatusUpdate su = new StatusUpdate(player);
        su.addAttribute(StatusUpdate.CUR_LOAD, player.getCurrentLoad());
        player.sendPacket(su);
        player.sendItemList(true);
        player.sendPacket(SystemMessageId.THE_TRANSACTION_IS_COMPLETE);
        return true;
    }
}
