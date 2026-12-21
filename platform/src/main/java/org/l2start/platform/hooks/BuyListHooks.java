package org.l2start.platform.hooks;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2start.platform.api.BuyListFilter;

/** Filters of hook P15-BUYLIST (API 1.17), each owned by a module (added and removed by the platform). */
public final class BuyListHooks {
    private record Owned(String moduleId, BuyListFilter filter) {
    }

    private static final List<Owned> FILTERS = new CopyOnWriteArrayList<>();

    private BuyListHooks() {
    }

    public static void add(String moduleId, BuyListFilter f) {
        FILTERS.add(new Owned(moduleId, f));
    }

    public static void remove(String moduleId, BuyListFilter f) {
        FILTERS.removeIf(o -> o.moduleId().equals(moduleId) && (o.filter() == f));
    }

    public static int size() {
        return FILTERS.size();
    }

    static boolean allowed(Player player, int listId) {
        return owner(player, listId) != null;
    }

    /** The first filter that allows this list for this player, or null. */
    static BuyListFilter owner(Player player, int listId) {
        if (FILTERS.isEmpty() || (player == null)) {
            return null;
        }
        for (Owned o : FILTERS) {
            if (o.filter().allow(player, listId)) {
                return o.filter();
            }
        }
        return null;
    }
}
