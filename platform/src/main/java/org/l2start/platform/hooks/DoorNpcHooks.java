package org.l2start.platform.hooks;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2start.platform.api.DoorNpcAttack;

/** Listeners of hook P16-DOOR-NPC, each owned by a module. */
public final class DoorNpcHooks {
    private record Owned(String moduleId, DoorNpcAttack listener) {
    }

    private static final List<Owned> LISTENERS = new CopyOnWriteArrayList<>();

    private DoorNpcHooks() {
    }

    public static void add(String moduleId, DoorNpcAttack listener) {
        LISTENERS.add(new Owned(moduleId, listener));
    }

    public static void remove(String moduleId, DoorNpcAttack listener) {
        LISTENERS.removeIf(o -> o.moduleId().equals(moduleId) && (o.listener() == listener));
    }

    public static int size() {
        return LISTENERS.size();
    }

    static boolean allow(Door door, Creature attacker) {
        for (Owned o : LISTENERS) {
            if (o.listener().allow(door, attacker)) {
                return true;
            }
        }
        return false;
    }
}
