package org.l2start.platform.hooks;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2start.platform.api.DamageFilter;

/** Filters of hook P14-DAMAGE-BLOCK (API 1.16), each owned by a module (added and removed by the platform). */
public final class DamageHooks {
    private record Owned(String moduleId, DamageFilter filter) {
    }

    private static final List<Owned> FILTERS = new CopyOnWriteArrayList<>();

    private DamageHooks() {
    }

    public static void add(String moduleId, DamageFilter f) {
        FILTERS.add(new Owned(moduleId, f));
    }

    public static void remove(String moduleId, DamageFilter f) {
        FILTERS.removeIf(o -> o.moduleId().equals(moduleId) && (o.filter() == f));
    }

    public static int size() {
        return FILTERS.size();
    }

    static boolean blocked(Creature target, Creature attacker) {
        if (FILTERS.isEmpty()) {
            return false;
        }
        for (Owned o : FILTERS) {
            if (o.filter().block(target, attacker)) {
                return true;
            }
        }
        return false;
    }
}
