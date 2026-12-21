package org.l2start.platform.hooks;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2start.platform.api.NpcFight;

/** Listeners of hook P17-NPC-FIGHT, each owned by a module. */
public final class NpcFightHooks {
    private record Owned(String moduleId, NpcFight listener) {
    }

    private static final List<Owned> LISTENERS = new CopyOnWriteArrayList<>();

    private NpcFightHooks() {
    }

    public static void add(String moduleId, NpcFight listener) {
        LISTENERS.add(new Owned(moduleId, listener));
    }

    public static void remove(String moduleId, NpcFight listener) {
        LISTENERS.removeIf(o -> o.moduleId().equals(moduleId) && (o.listener() == listener));
    }

    public static int size() {
        return LISTENERS.size();
    }

    static boolean allow(Monster target, Creature attacker) {
        for (Owned o : LISTENERS) {
            if (o.listener().allow(target, attacker)) {
                return true;
            }
        }
        return false;
    }
}
