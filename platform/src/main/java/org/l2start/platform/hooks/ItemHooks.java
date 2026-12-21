package org.l2start.platform.hooks;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2start.platform.api.ItemLock;
import org.l2start.platform.api.ItemUseFilter;

/** Hooks P13-ITEM-USE and P13-ITEM-LOCK (API 1.15), each entry owned by a module (added and removed by the platform). */
public final class ItemHooks {
    private record Filter(String moduleId, ItemUseFilter filter) {
    }

    private record Lock(String moduleId, ItemLock lock) {
    }

    private static final List<Filter> FILTERS = new CopyOnWriteArrayList<>();
    private static final List<Lock> LOCKS = new CopyOnWriteArrayList<>();

    private ItemHooks() {
    }

    public static void addFilter(String moduleId, ItemUseFilter f) {
        FILTERS.add(new Filter(moduleId, f));
    }

    public static void removeFilter(String moduleId, ItemUseFilter f) {
        FILTERS.removeIf(o -> o.moduleId().equals(moduleId) && (o.filter() == f));
    }

    public static void addLock(String moduleId, ItemLock l) {
        LOCKS.add(new Lock(moduleId, l));
    }

    public static void removeLock(String moduleId, ItemLock l) {
        LOCKS.removeIf(o -> o.moduleId().equals(moduleId) && (o.lock() == l));
    }

    public static int size() {
        return FILTERS.size() + LOCKS.size();
    }

    static boolean allow(Player player, Item item) {
        for (Filter f : FILTERS) {
            if (!f.filter().allow(player, item)) {
                return false;
            }
        }
        return true;
    }

    static boolean locked(Item item) {
        if (LOCKS.isEmpty()) {
            return false;
        }
        for (Lock l : LOCKS) {
            if (l.lock().locked(item)) {
                return true;
            }
        }
        return false;
    }
}
