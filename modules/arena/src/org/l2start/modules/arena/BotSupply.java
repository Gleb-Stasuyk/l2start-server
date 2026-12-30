package org.l2start.modules.arena;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Stage E6: bot opponents for the queues. No bots-core types here, so the arena runs without bots-core (then there are simply no
 * bots); the implementation {@link CoreBotSupply} is loaded only when bots-core is on.
 */
interface BotSupply {
    /**
     * Logs in one bot per class at x, y, z (level {@code level}, 3rd profession), runs {@code prepare} on each in the world, then
     * {@code done} with the bots that made it (maybe fewer, maybe none). Runs on a scheduler thread.
     */
    void spawn(List<Integer> classes, int x, int y, int z, int level, Consumer<Player> prepare, Consumer<List<Player>> done);

    /** Logs the bot out (its persona stays for the next match). */
    void despawn(Player bot);

    /** Drives the bot's fight AI: rivals and whether it may act now. */
    void mark(Player bot, int gameId, Set<Integer> enemies, boolean started);

    /** Hunt these monsters. {@code started} false = stand still. */
    void markPve(Player bot, int gameId, Set<Integer> mobs, boolean started);

    /** Campaign: hunt {@code mobs} and fight enemy players {@code rivals} at the same time. */
    default void markCampaign(Player bot, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        markPve(bot, gameId, mobs, started);
    }

    /**
     * Defense: hunt {@code mobs} and/or fight {@code rivals} (raiders) while keeping Defense party commands / gather.
     * Default falls back to campaign marking.
     */
    default void markDefense(Player bot, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        markDefense(bot, gameId, mobs, rivals, started, started);
    }

    /**
     * @param waveFight Defense {@code Phase.FIGHT} (songs/dances), independent of whether mobs/raiders are alive.
     */
    default void markDefense(Player bot, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started,
            boolean waveFight) {
        markCampaign(bot, gameId, mobs, rivals, started);
    }

    void unmark(int objectId);

    /** Arena bots in the world now. */
    int inWorld();

    /** Logs out every arena bot (module stop, leftovers after a restart). */
    void despawnAll();
}
