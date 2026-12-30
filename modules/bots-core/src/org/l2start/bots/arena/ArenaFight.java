package org.l2start.bots.arena;

import java.util.Set;

/**
 * Service of bots-core for the arena module (stage E6): marks a bot as a fighter of an arena match, so the basic brain plays its
 * stadium combat (the Grand Olympiad fight AI by role: tank, melee, archer, mage, summoner) against the given enemies, without
 * the stock olympiad flags. While a bot is marked, the world AI (strolling, hunting, town errands) is off.
 */
public interface ArenaFight {
    /**
     * @param objectId character object id of the bot (known before it enters the world)
     * @param gameId any id shared by the bots of one match
     * @param enemies object ids of the players the bot fights (dead ones are ignored)
     * @param started false = hold (countdown, between rounds, hesitation): stand, maybe self-buff, no attacks
     */
    void set(int objectId, int gameId, Set<Integer> enemies, boolean started);

    /**
     * PvE: {@code mobs} are the npc object ids to hunt. {@code started} false = hold still. Not a player fight.
     */
    void setPve(int objectId, int gameId, Set<Integer> mobs, boolean started);

    /**
     * Campaign: PvE hunt of {@code mobs} (monsters, objectives, closed gates) while the same bot may also fight the enemy
     * players {@code rivals}. Both sets are live at once, so allied campaign bots answer enemy bots while monsters remain.
     * Other modes keep {@link #setPve} / {@link #set}.
     */
    default void setCampaign(int objectId, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        setPve(objectId, gameId, mobs, started);
    }

    /**
     * Defense run: PvE hunt of {@code mobs} and/or PvP vs {@code rivals} (mid-wave raiders), with Defense party commands /
     * BD-SWS gather. Stays on the PvE brain path so orders survive when only raiders remain.
     * {@code started} = there are living targets to engage; {@code waveFight} = run {@code Phase.FIGHT}
     * (songs/dances), which stays true even while spawns are empty mid-wave.
     */
    default void setDefense(int objectId, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        setDefense(objectId, gameId, mobs, rivals, started, started);
    }

    /** @param waveFight Defense {@code Phase.FIGHT} (not WAIT/BREAK), independent of living mobs. */
    default void setDefense(int objectId, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started,
            boolean waveFight) {
        if ((rivals == null) || rivals.isEmpty()) {
            setPve(objectId, gameId, mobs, started);
        } else {
            setCampaign(objectId, gameId, mobs == null ? Set.of() : mobs, rivals, started);
        }
    }

    /**
     * Shared BD/SWS buff-gather for one Defense match ({@code gameId} = instance id).
     * {@code warnUntil} = first cast allowed; {@code holdUntil} = allies keep gathering until then (cast cycle).
     */
    record BuffGather(int atObjectId, long warnUntil, long holdUntil) {
    }

    /**
     * Claim the buff-gather rally for this match. Returns true when this bot owns the gather (first claim, or refresh of
     * its own). False when another BD/SWS already holds an active gather — do not announce a second one.
     */
    default boolean tryBuffGather(int gameId, int atObjectId, long warnUntil, long holdUntil) {
        return false;
    }

    /** Active gather for {@code gameId}, or null. */
    default BuffGather buffGather(int gameId) {
        return null;
    }

    /** Extend {@code holdUntil} while the owner is still casting the cycle (same {@code atObjectId} only). */
    default void refreshBuffGather(int gameId, int atObjectId, long holdUntil) {
    }

    /** Clear gather when the owner finishes or leaves. */
    default void endBuffGather(int gameId, int atObjectId) {
    }

    void clear(int objectId);
}
