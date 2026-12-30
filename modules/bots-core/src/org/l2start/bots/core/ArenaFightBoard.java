package org.l2start.bots.core;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2start.bots.arena.ArenaFight;

/** Stage E6: the arena fight marks read by {@link MobiusWorldView} (bot sees an olympiad-like match: its rivals and start flag). */
final class ArenaFightBoard implements ArenaFight {
    /**
     * {@code pve}: enemies are npc object ids, not players. {@code rivals}: campaign / Defense raiders — enemy player
     * object ids the PvE bot may also fight. {@code defense}: Defense run (party commands + BD/SWS gather).
     * {@code waveFight}: Defense {@code Phase.FIGHT} (songs/dances), independent of living targets.
     */
    record Entry(int gameId, Set<Integer> enemies, boolean started, boolean pve, Set<Integer> rivals, boolean defense,
        boolean waveFight) {
        Entry(int gameId, Set<Integer> enemies, boolean started, boolean pve) {
            this(gameId, enemies, started, pve, Set.of(), false, false);
        }

        Entry(int gameId, Set<Integer> enemies, boolean started, boolean pve, Set<Integer> rivals) {
            this(gameId, enemies, started, pve, rivals, false, false);
        }

        Entry(int gameId, Set<Integer> enemies, boolean started, boolean pve, Set<Integer> rivals, boolean defense) {
            this(gameId, enemies, started, pve, rivals, defense, false);
        }
    }

    private static final Map<Integer, Entry> MARKS = new ConcurrentHashMap<>();
    /** Per-match BD/SWS gather — bots never hear each other's sayParty (no OnPlayerChat), so this is the live wire. */
    private static final Map<Integer, BuffGather> BUFF_GATHERS = new ConcurrentHashMap<>();

    static Entry get(int objectId) {
        return MARKS.isEmpty() ? null : MARKS.get(objectId);
    }

    static int size() {
        return MARKS.size();
    }

    static void clearAll() {
        MARKS.clear();
        BUFF_GATHERS.clear();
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
        MARKS.put(objectId, new Entry(gameId, Set.copyOf(mobs), started, true, Set.copyOf(rivals), false));
    }

    @Override
    public void setDefense(int objectId, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        setDefense(objectId, gameId, mobs, rivals, started, started);
    }

    @Override
    public void setDefense(int objectId, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started,
            boolean waveFight) {
        MARKS.put(objectId, new Entry(gameId, Set.copyOf(mobs == null ? Set.of() : mobs), started, true,
            Set.copyOf(rivals == null ? Set.of() : rivals), true, waveFight));
    }

    @Override
    public boolean tryBuffGather(int gameId, int atObjectId, long warnUntil, long holdUntil) {
        if (gameId <= 0) {
            return false;
        }
        final BuffGather next = new BuffGather(atObjectId, warnUntil, holdUntil);
        final BuffGather[] won = { null };
        BUFF_GATHERS.compute(gameId, (id, cur) -> {
            final long now = Math.min(warnUntil, holdUntil);
            if ((cur != null) && (cur.holdUntil() > now) && (cur.atObjectId() != atObjectId)) {
                won[0] = null;
                return cur; // another BD/SWS owns an active gather
            }
            won[0] = next;
            return next;
        });
        return won[0] != null;
    }

    @Override
    public BuffGather buffGather(int gameId) {
        if (gameId <= 0) {
            return null;
        }
        final BuffGather g = BUFF_GATHERS.get(gameId);
        if (g == null) {
            return null;
        }
        // Stale entries are left until replaced; callers compare holdUntil to now.
        return g;
    }

    @Override
    public void refreshBuffGather(int gameId, int atObjectId, long holdUntil) {
        if (gameId <= 0) {
            return;
        }
        BUFF_GATHERS.computeIfPresent(gameId, (id, cur) -> {
            if (cur.atObjectId() != atObjectId) {
                return cur;
            }
            // Rolling hold: owner sets the new until (capped by the caller). Do not only grow.
            return new BuffGather(atObjectId, cur.warnUntil(), holdUntil);
        });
    }

    @Override
    public void endBuffGather(int gameId, int atObjectId) {
        if (gameId <= 0) {
            return;
        }
        BUFF_GATHERS.computeIfPresent(gameId, (id, cur) -> cur.atObjectId() == atObjectId ? null : cur);
    }

    @Override
    public void clear(int objectId) {
        final Entry was = MARKS.remove(objectId);
        if (was == null) {
            return;
        }
        // Drop gather when the last Defense bot of this match is unmarked.
        boolean any = false;
        for (Entry e : MARKS.values()) {
            if (e.gameId() == was.gameId()) {
                any = true;
                break;
            }
        }
        if (!any) {
            BUFF_GATHERS.remove(was.gameId());
        }
    }
}
