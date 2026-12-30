package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2start.bots.arena.ArenaFight;
import org.l2start.bots.olympiad.OlympiadPool;
import org.l2start.platform.api.ModuleContext;

/**
 * Stage E6: bots from bots-core. Reuses the olympiad noble pool (persona, banned bot account in the arena's own database, 3rd
 * profession, skills, level) and the basic brain's olympiad fight AI by role, driven through the ArenaFight service. Personas are
 * reused from match to match; a missing class is created on demand.
 */
final class CoreBotSupply implements BotSupply {
    private final ModuleContext ctx;
    private final OlympiadPool pool;
    private final ArenaFight fight;
    /** character object id -> bot id, for bots in the world (or entering). */
    private final Map<Integer, Integer> active = new ConcurrentHashMap<>();
    private final Set<Integer> busy = ConcurrentHashMap.newKeySet();

    private CoreBotSupply(ModuleContext ctx, OlympiadPool pool, ArenaFight fight) {
        this.ctx = ctx;
        this.pool = pool;
        this.fight = fight;
    }

    /** @return null when bots-core does not provide the services (its classes missing throw NoClassDefFoundError to the caller). */
    static BotSupply start(ModuleContext ctx) {
        final OlympiadPool pool = ctx.services().find(OlympiadPool.class).orElse(null);
        final ArenaFight fight = ctx.services().find(ArenaFight.class).orElse(null);
        if ((pool == null) || (fight == null)) {
            return null;
        }
        return new CoreBotSupply(ctx, pool, fight);
    }

    private int pick(int classId) throws Exception {
        for (int id : pool.all()) {
            if ((pool.thirdClass(id) == classId) && (pool.player(id) == null) && busy.add(id)) {
                return id;
            }
        }
        final int id = pool.create(new OlympiadPool.Look(classId));
        busy.add(id);
        return id;
    }

    @Override
    public void spawn(List<Integer> classes, int x, int y, int z, int level, Consumer<Player> prepare, Consumer<List<Player>> done) {
        ctx.scheduler().schedule("arena bots", Duration.ZERO, () -> {
            final List<Player> out = new ArrayList<>();
            for (int cls : classes) {
                int botId = -1;
                try {
                    botId = pick(cls);
                    final int charId = pool.charId(botId);
                    if (charId > 0) {
                        fight.set(charId, -1, Set.of(), false); // hold from the first brain tick: no strolling
                    }
                    final Player[] got = new Player[1];
                    final String why = pool.enter(botId, x + (out.size() * 40), y, z, 0, level, p -> {
                        fight.set(p.getObjectId(), -1, Set.of(), false);
                        got[0] = p;
                    });
                    if ((why != null) || (got[0] == null)) {
                        ctx.log().warn("arena bot (class " + cls + ") did not enter: " + why);
                        busy.remove(botId);
                        if (charId > 0) {
                            fight.clear(charId);
                        }
                        continue;
                    }
                    active.put(got[0].getObjectId(), botId);
                    prepare.accept(got[0]);
                    out.add(got[0]);
                } catch (Exception | LinkageError e) {
                    ctx.log().warn("arena bot (class " + cls + ") failed: " + e);
                    if (botId >= 0) {
                        busy.remove(botId);
                    }
                }
            }
            done.accept(out);
        });
    }

    @Override
    public void despawn(Player bot) {
        if (bot == null) {
            return;
        }
        final int oid = bot.getObjectId();
        fight.clear(oid);
        final Integer botId = active.remove(oid);
        if (botId == null) {
            return;
        }
        ctx.scheduler().schedule("arena bot out", Duration.ZERO, () -> {
            try {
                pool.leave(botId);
            } finally {
                busy.remove(botId);
            }
        });
    }

    @Override
    public void mark(Player bot, int gameId, Set<Integer> enemies, boolean started) {
        fight.set(bot.getObjectId(), gameId, enemies, started);
    }

    @Override
    public void markPve(Player bot, int gameId, Set<Integer> mobs, boolean started) {
        fight.setPve(bot.getObjectId(), gameId, mobs, started);
    }

    @Override
    public void markCampaign(Player bot, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        fight.setCampaign(bot.getObjectId(), gameId, mobs, rivals, started);
    }

    @Override
    public void markDefense(Player bot, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started) {
        markDefense(bot, gameId, mobs, rivals, started, started);
    }

    @Override
    public void markDefense(Player bot, int gameId, Set<Integer> mobs, Set<Integer> rivals, boolean started,
            boolean waveFight) {
        fight.setDefense(bot.getObjectId(), gameId, mobs, rivals, started, waveFight);
    }

    @Override
    public void unmark(int objectId) {
        fight.clear(objectId);
    }

    @Override
    public int inWorld() {
        return active.size();
    }

    @Override
    public void despawnAll() {
        for (int id : pool.all()) {
            final Player p = pool.player(id);
            if (p != null) {
                fight.clear(p.getObjectId());
                pool.leave(id);
            }
        }
        active.clear();
        busy.clear();
    }
}
