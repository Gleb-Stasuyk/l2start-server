package org.l2start.platform.hooks;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2start.platform.api.LevelUpVitalsFilter;

/** Filters of hook P18-LEVEL-VITALS (API 1.22), each owned by a module. */
public final class LevelUpVitalsHooks {
    private record Owned(String moduleId, LevelUpVitalsFilter filter) {
    }

    private static final List<Owned> FILTERS = new CopyOnWriteArrayList<>();

    private LevelUpVitalsHooks() {
    }

    public static void add(String moduleId, LevelUpVitalsFilter f) {
        FILTERS.add(new Owned(moduleId, f));
    }

    public static void remove(String moduleId, LevelUpVitalsFilter f) {
        FILTERS.removeIf(o -> o.moduleId().equals(moduleId) && (o.filter() == f));
    }

    public static int size() {
        return FILTERS.size();
    }

    static boolean keep(Player player) {
        if (FILTERS.isEmpty()) {
            return false;
        }
        for (Owned o : FILTERS) {
            if (o.filter().keep(player)) {
                return true;
            }
        }
        return false;
    }
}
