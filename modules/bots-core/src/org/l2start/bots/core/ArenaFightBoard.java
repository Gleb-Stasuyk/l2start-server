package org.l2start.bots.core;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2start.bots.arena.ArenaFight;

/** Stage E6: the arena fight marks read by {@link MobiusWorldView} (bot sees an olympiad-like match: its rivals and start flag). */
final class ArenaFightBoard implements ArenaFight {
    /**
     * {@code pve}: enemies are npc object ids, not players. {@code rivals}: campaign only, enemy player object ids the
     * PvE bot may also fight (empty for every other mode).
     */
    record Entry(int gameId, Set<Integer> enemies, boolean started, boolean pve, Set<Integer> rivals) {
        Entry(int gameId, Set<Integer> enemies, boolean started, boolean pve) {
            this(gameId, enemies, started, pve, Set.of());
        }
    }

    private static final Map<Integer, Entry> MARKS = new ConcurrentHashMap<>();

    static Entry get(int objectId) {
        return MARKS.isEmpty() ? null : MARKS.get(objectId);
    }

    static int size() {
        return MARKS.size();
    }

    static void clearAll() {
        MARKS.clear();
    }

    @Override
    public void set(int objectId, int gameId, Set<Integer> enemies, boolean started) {
        MARKS.put(objectId, new Entry(gameId, Set.copyOf(enemies), started, false));
    }

    @Override
    public void setPve(int objectId, int gameId, Set<Integer> mobs, boolean started) {
        MARKS.put(objectId, new Entry(gameId, Set.copyOf(mobs), started, true));
    }

    @Override
    public void setCampaign(int objectId, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        MARKS.put(objectId, new Entry(gameId, Set.copyOf(mobs), started, true, Set.copyOf(rivals)));
    }

    @Override
    public void clear(int objectId) {
        MARKS.remove(objectId);
    }
}
