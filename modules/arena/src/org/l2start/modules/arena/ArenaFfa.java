package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2start.platform.api.ModuleContext;

/**
 * "Каждый сам за себя" (FFA): FfaMin..FfaMax fighters in a private copy of the PvP instance on FfaMap, everyone against
 * everyone for FfaSeconds. Death = respawn after FfaRespawnSeconds at a random point, fully restored; a kill = 1 point
 * (not on the same IP / HWID when the AntiFeed checks are on). Most kills wins, tie = fewer deaths, else draw. When fewer
 * than FfaMin real players wait FfaFillSeconds, arena bots (bots-core) fill up to FfaMin within BotMaxInWorld; they fight
 * everybody. Own stats (ffa_*), never Elo.
 */
final class ArenaFfa {
    enum Phase {
        COUNTDOWN,
        FIGHT
    }

    static final class Fighter {
        final int id;
        final String name;
        final boolean bot;
        final Elo.Identity identity;
        int kills;
        int deaths;
        long respawnAt;
        boolean out;

        Fighter(Player p, boolean bot) {
            id = p.getObjectId();
            name = p.getName();
            this.bot = bot;
            identity = ArenaRating.identity(p);
        }
    }

    final class Game {
        final int instanceId;
        final ArenaMaps.ArenaMap map;
        final Map<Integer, Fighter> fighters = new LinkedHashMap<>();
        Phase phase = Phase.COUNTDOWN;
        long phaseEnds;
        int lastAnnounced = -1;

        Game(int instanceId, ArenaMaps.ArenaMap map) {
            this.instanceId = instanceId;
            this.map = map;
        }
    }

    private final ModuleContext ctx;
    private final ArenaLoadout loadout;
    private final ArenaModule module;
    ArenaMatches matches;
    ArenaWaves waves;
    ArenaDefense defense;
    ArenaDominion dominion;
    ArenaCampaign campaign;
    private final Map<Integer, Long> queue = new LinkedHashMap<>();
    private final List<Game> games = new CopyOnWriteArrayList<>();
    private final Map<Integer, Game> byPlayer = new ConcurrentHashMap<>();
    private volatile boolean filling;
    private final java.util.Random rnd = new java.util.Random();

    ArenaFfa(ModuleContext ctx, ArenaLoadout loadout, ArenaModule module) {
        this.ctx = ctx;
        this.loadout = loadout;
        this.module = module;
    }

    private String t(Player p, String key, Object... args) {
        return ctx.i18n().get(p, key, args);
    }

    synchronized boolean queued(Player p) {
        return (p != null) && queue.containsKey(p.getObjectId());
    }

    boolean inGame(Player p) {
        return (p != null) && byPlayer.containsKey(p.getObjectId());
    }

    boolean involved(Player p) {
        return queued(p) || inGame(p);
    }

    /** Countdown: fighters stand still (same rule as the matches). */
    boolean held(Player p) {
        final Game g = p == null ? null : byPlayer.get(p.getObjectId());
        return (g != null) && (g.phase == Phase.COUNTDOWN);
    }

    synchronized void join(Player p) {
        if (!ctx.config().getBoolean("FfaEnabled")) {
            p.sendMessage(t(p, "arena.ffa.off"));
            return;
        }
        if (queued(p)) {
            p.sendMessage(t(p, "arena.ffa.queued", queue.size(), ctx.config().getInt("FfaMin")));
            return;
        }
        if (inGame(p) || matches.inMatch(p) || matches.queuedAnywhere(p) || waves.active(p) || ((defense != null) && defense.active(p))
            || ((dominion != null) && (dominion.active(p) || dominion.queued(p))) || ((campaign != null) && campaign.active(p))) {
            p.sendMessage(t(p, "arena.mode.busy"));
            return;
        }
        if (!matches.readyBase(p)) {
            p.sendMessage(t(p, "arena.party.notReady", p.getName()));
            return;
        }
        queue.put(p.getObjectId(), System.currentTimeMillis());
        ctx.log().info("ffa queue: " + p.getName() + " (" + queue.size() + " waiting)");
        p.sendMessage(t(p, "arena.ffa.joined", queue.size(), ctx.config().getInt("FfaMin"), ctx.config().getInt("FfaMax"), ctx.config().getInt("FfaFillSeconds")));
    }

    synchronized boolean leave(Player p) {
        if (queue.remove(p.getObjectId()) != null) {
            p.sendMessage(t(p, "arena.queue.left"));
            return true;
        }
        final Game g = byPlayer.get(p.getObjectId());
        if (g == null) {
            return false;
        }
        drop(g, p.getObjectId(), true);
        return true;
    }

    synchronized void onLogout(Player p) {
        queue.remove(p.getObjectId());
        final Game g = byPlayer.get(p.getObjectId());
        if (g != null) {
            drop(g, p.getObjectId(), false);
        }
    }

    /** A fighter leaves the game for good (.leave, logout, left the instance): back to the lobby, his score stays on the board. */
    private void drop(Game g, int id, boolean lobby) {
        final Fighter f = g.fighters.get(id);
        if ((f == null) || f.out) {
            return;
        }
        f.out = true;
        byPlayer.remove(id);
        final Player p = World.getPlayer(id);
        if (f.bot) {
            despawnBot(p, id);
        } else if ((p != null) && lobby && p.isOnline()) {
            toLobby(p);
        }
        ctx.log().info("ffa: " + f.name + " left the game");
        if (g.fighters.values().stream().filter(x -> !x.out && !x.bot).count() == 0) {
            finish(g, "no players left");
        }
    }

    private void toLobby(Player p) {
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        if (p.isDead()) {
            p.doRevive();
        }
        p.setImmobilized(false);
        p.setInvul(false);
        ArenaLoadout.restore(p);
        module.toLobby(p);
    }

    private void despawnBot(Player p, int id) {
        final BotSupply b = matches.bots;
        if (b == null) {
            return;
        }
        b.unmark(id);
        if (p != null) {
            if (p.hasSummon()) {
                p.getSummon().unSummon(p);
            }
            b.despawn(p);
        }
    }

    synchronized void tick() {
        final long now = System.currentTimeMillis();
        queueStep(now);
        for (Game g : games) {
            try {
                step(g, now);
            } catch (RuntimeException e) {
                ctx.log().warn("ffa game failed, ending it", e);
                finish(g, "error");
            }
        }
    }

    private void queueStep(long now) {
        queue.keySet().removeIf(id -> {
            final Player p = World.getPlayer(id);
            return (p == null) || !p.isOnline() || !matches.readyBase(p);
        });
        if (queue.isEmpty() || filling || (games.size() >= ctx.config().getInt("FfaMaxGames"))) {
            return;
        }
        final int min = ctx.config().getInt("FfaMin");
        final int max = ctx.config().getInt("FfaMax");
        final long waited = now - queue.values().iterator().next();
        switch (ModeRules.ffaStart(queue.size(), waited, min, max, ctx.config().getInt("FfaFillSeconds"))) {
            case START -> start(take(max), List.of());
            case FILL_BOTS -> fill(min, now);
            case WAIT -> {
                // wait for more players
            }
        }
    }

    private List<Player> take(int max) {
        final List<Player> out = new ArrayList<>();
        for (Integer id : new ArrayList<>(queue.keySet())) {
            if (out.size() >= max) {
                break;
            }
            queue.remove(id);
            out.add(World.getPlayer(id));
        }
        return out;
    }

    private void fill(int min, long now) {
        final BotSupply b = matches.bots;
        final int add = (b == null) || !ctx.config().getBoolean("BotsEnabled") ? 0 : ModeRules.botsToAdd(queue.size(), min, b.inWorld(), ctx.config().getInt("BotMaxInWorld"));
        if (add <= 0) {
            if ((queue.size() >= 2) && ((now - queue.values().iterator().next()) >= (ctx.config().getInt("FfaFillSeconds") * 3000L))) {
                ctx.log().info("ffa: no bots available, starting with " + queue.size() + " players");
                start(take(queue.size()), List.of());
            }
            return;
        }
        final List<Integer> classes = BotRules.team(add, BotRules.pool(ctx.config().getString("BotClasses"), Loadouts.classes()), rnd);
        filling = true;
        final ArenaRules.Point at = ArenaRules.parsePoint(ctx.config().getString("StartB"));
        ctx.log().info("ffa fill: " + queue.size() + " players + " + classes.size() + " bots, classes " + classes);
        b.spawn(classes, at.x(), at.y(), at.z(), ctx.config().getInt("BotLevel"), loadout::equipBot, list -> {
            synchronized (this) {
                filling = false;
                if (queue.isEmpty()) {
                    for (Player bot : list) {
                        b.despawn(bot);
                    }
                    ctx.log().info("ffa fill dropped: the queue emptied");
                    return;
                }
                start(take(ctx.config().getInt("FfaMax")), list);
            }
        });
    }

    private void start(List<Player> players, List<Player> bots) {
        final ArenaMaps.ArenaMap map = matches.mapFor(ctx.config().getString("FfaMap"));
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(ctx.config().getInt("InstanceTemplate"));
        instance.setAllowSummon(true);
        final Game g = new Game(instance.getId(), map);
        for (Player p : players) {
            if ((p != null) && p.isOnline()) {
                g.fighters.put(p.getObjectId(), new Fighter(p, false));
            }
        }
        for (Player p : bots) {
            g.fighters.put(p.getObjectId(), new Fighter(p, true));
        }
        g.phaseEnds = System.currentTimeMillis() + (ctx.config().getInt("FfaCountdownSeconds") * 1000L);
        games.add(g);
        for (Fighter f : g.fighters.values()) {
            byPlayer.put(f.id, g);
            final Player p = World.getPlayer(f.id);
            if (p == null) {
                continue;
            }
            if (p.isInParty()) {
                p.leaveParty(); // every man for himself
            }
            if (p.hasSummon()) {
                p.getSummon().unSummon(p);
            }
            prepare(g, p);
            p.setImmobilized(true);
            p.setInvul(true);
            if (!f.bot) {
                final String name = t(p, "arena.map." + map.id());
                p.sendPacket(new ExShowScreenMessage(t(p, "arena.ffa.start", name, ctx.config().getInt("FfaSeconds") / 60), ExShowScreenMessage.MIDDLE_CENTER, 5000));
                p.sendMessage(t(p, "arena.ffa.start", name, ctx.config().getInt("FfaSeconds") / 60));
            }
        }
        ctx.log().info("ffa start: " + g.fighters.size() + " fighters (" + bots.size() + " bots) in instance " + g.instanceId + " on map " + map.id());
        ctx.metrics().counter("ffaGames").inc();
    }

    /** Revive if needed, full restore and lobby buffs, teleport to a random point of the map. */
    private void prepare(Game g, Player p) {
        if (p.isDead()) {
            p.doRevive();
        }
        p.abortAttack();
        p.abortCast();
        p.setTarget(null);
        if (!ArenaModule.isBot(p)) {
            p.stopAllEffects();
            loadout.applyBuffs(p, p);
        }
        ArenaLoadout.restore(p);
        final ArenaRules.Point at = ModeRules.randomPoint(g.map, 200, rnd);
        p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), g.instanceId);
    }

    private void step(Game g, long now) {
        for (Fighter f : g.fighters.values()) {
            if (f.out) {
                continue;
            }
            final Player p = World.getPlayer(f.id);
            if ((p == null) || !p.isOnline()) {
                drop(g, f.id, false);
                continue;
            }
            if (p.isTeleporting()) {
                continue;
            }
            if (p.getInstanceId() != g.instanceId) {
                drop(g, f.id, true);
                continue;
            }
            if (p.isDead()) {
                if ((f.respawnAt > 0) && (now >= f.respawnAt)) {
                    f.respawnAt = 0;
                    prepare(g, p);
                }
            } else if (!g.map.inside(p.getX(), p.getY(), p.getZ())) {
                final ArenaRules.Point at = ModeRules.randomPoint(g.map, 200, rnd);
                p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), g.instanceId);
                p.sendMessage(t(p, "arena.map.bounds"));
            }
        }
        if (!games.contains(g)) {
            return;
        }
        if (g.phase == Phase.COUNTDOWN) {
            final int left = (int) Math.ceil((g.phaseEnds - now) / 1000.0);
            if ((left > 0) && (left != g.lastAnnounced) && (left <= 5)) {
                g.lastAnnounced = left;
                message(g, "arena.ffa.countdown", left);
            }
            if (now >= g.phaseEnds) {
                g.phase = Phase.FIGHT;
                g.phaseEnds = now + (ctx.config().getInt("FfaSeconds") * 1000L);
                g.lastAnnounced = -1;
                for (Fighter f : g.fighters.values()) {
                    final Player p = World.getPlayer(f.id);
                    if ((p != null) && !f.out) {
                        p.setImmobilized(false);
                        p.setInvul(false);
                    }
                }
                message(g, "arena.ffa.go");
            }
        } else {
            final int left = (int) Math.ceil((g.phaseEnds - now) / 1000.0);
            if ((left > 0) && (left != g.lastAnnounced) && ((left == 60) || (left == 30) || (left <= 5))) {
                g.lastAnnounced = left;
                message(g, "arena.ffa.left", left, leaderLine(g));
            }
            if (now >= g.phaseEnds) {
                finish(g, "time");
                return;
            }
        }
        markBots(g);
    }

    private void markBots(Game g) {
        final BotSupply b = matches.bots;
        if (b == null) {
            return;
        }
        final boolean fight = g.phase == Phase.FIGHT;
        for (Fighter f : g.fighters.values()) {
            if (!f.bot || f.out) {
                continue;
            }
            final Player p = World.getPlayer(f.id);
            if (p == null) {
                continue;
            }
            final Set<Integer> enemies = new java.util.HashSet<>();
            for (Fighter o : g.fighters.values()) {
                if ((o.id != f.id) && !o.out) {
                    enemies.add(o.id);
                }
            }
            b.mark(p, g.instanceId, enemies, fight && !p.isDead());
        }
    }

    private String leaderLine(Game g) {
        final List<ModeRules.Score> r = ModeRules.rank(scores(g));
        return r.isEmpty() ? "-" : r.get(0).name() + " (" + r.get(0).kills() + ")";
    }

    private List<ModeRules.Score> scores(Game g) {
        final List<ModeRules.Score> out = new ArrayList<>();
        for (Fighter f : g.fighters.values()) {
            out.add(new ModeRules.Score(f.id, f.name, f.kills, f.deaths));
        }
        return out;
    }

    private void message(Game g, String key, Object... args) {
        for (Fighter f : g.fighters.values()) {
            final Player p = World.getPlayer(f.id);
            if ((p != null) && !f.bot && !f.out) {
                final String text = t(p, key, args);
                p.sendPacket(new ExShowScreenMessage(text, ExShowScreenMessage.TOP_CENTER, 3000));
            }
        }
    }

    /** Player or bot death in a game: the victim respawns later; the killer (or the owner of the killing summon) scores. */
    synchronized void onDeath(Player victim, Creature attacker) {
        final Game g = byPlayer.get(victim.getObjectId());
        if ((g == null) || (g.phase != Phase.FIGHT)) {
            return;
        }
        final Fighter v = g.fighters.get(victim.getObjectId());
        if ((v == null) || v.out) {
            return;
        }
        v.deaths++;
        v.respawnAt = System.currentTimeMillis() + (ctx.config().getInt("FfaRespawnSeconds") * 1000L);
        if (victim.hasSummon()) {
            victim.getSummon().unSummon(victim);
        }
        final Player killer = attacker == null ? null : attacker.asPlayer() != null ? attacker.asPlayer() : (attacker.isSummon() ? attacker.asSummon().getOwner() : null);
        final Fighter k = killer == null ? null : g.fighters.get(killer.getObjectId());
        if ((k == null) || k.out) {
            return;
        }
        if (ModeRules.killCounts(ctx.config().getBoolean("AntiFeedSameIp"), ctx.config().getBoolean("AntiFeedSameHwid"), k.identity, v.identity, k.id == v.id)) {
            k.kills++;
            if (!k.bot) {
                killer.sendMessage(t(killer, "arena.ffa.kill", v.name, k.kills));
            }
        } else if (k.id != v.id) {
            ctx.log().info("ffa anti-feed: kill of " + v.name + " by " + k.name + " not counted (same IP/HWID)");
            if (!k.bot) {
                killer.sendMessage(t(killer, "arena.ffa.feed"));
            }
        }
        if (!v.bot) {
            victim.sendMessage(t(victim, "arena.ffa.dead", ctx.config().getInt("FfaRespawnSeconds")));
        }
    }

    private void finish(Game g, String why) {
        if (!games.remove(g)) {
            return;
        }
        final List<ModeRules.Score> ranked = ModeRules.rank(scores(g));
        final int winner = ModeRules.winner(ranked);
        final StringBuilder log = new StringBuilder();
        for (ModeRules.Score s : ranked) {
            log.append(s.name()).append(' ').append(s.kills()).append('/').append(s.deaths()).append("; ");
        }
        ctx.log().info("ffa end (" + why + "): winner " + (winner < 0 ? "none (draw)" : g.fighters.get(winner).name) + "; " + log);
        for (Fighter f : g.fighters.values()) {
            final Player p = World.getPlayer(f.id);
            if (f.bot) {
                if (!f.out) {
                    despawnBot(p, f.id);
                }
                byPlayer.remove(f.id);
                continue;
            }
            if ((p != null) && p.isOnline()) {
                p.sendMessage(t(p, "arena.ffa.board"));
                int i = 1;
                for (ModeRules.Score s : ranked) {
                    p.sendMessage(i++ + ". " + s.name() + " - " + s.kills() + " / " + s.deaths());
                }
                final String result = winner < 0 ? t(p, "arena.ffa.draw") : t(p, "arena.ffa.winner", g.fighters.get(winner).name);
                p.sendPacket(new ExShowScreenMessage(result, ExShowScreenMessage.MIDDLE_CENTER, 5000));
                p.sendMessage(result);
                if (!f.out) {
                    byPlayer.remove(f.id);
                    toLobby(p);
                }
            } else {
                byPlayer.remove(f.id);
            }
        }
        InstanceManager.getInstance().destroyInstance(g.instanceId);
        store(g, winner);
    }

    private void store(Game g, int winner) {
        final String table = ctx.db().table("player");
        final List<int[]> rows = new ArrayList<>();
        for (Fighter f : g.fighters.values()) {
            if (!f.bot) {
                rows.add(new int[] { f.id, f.kills, f.deaths, f.id == winner ? 1 : 0 });
            }
        }
        ctx.scheduler().schedule("ffa-store", Duration.ZERO, () -> {
            for (int[] r : rows) {
                try {
                    ctx.db().update("UPDATE " + table + " SET ffa_games = ffa_games + 1, ffa_kills = ffa_kills + ?, ffa_deaths = ffa_deaths + ?, ffa_wins = ffa_wins + ? WHERE char_id = ?", r[1], r[2], r[3], r[0]);
                } catch (Exception e) {
                    ctx.log().warn("ffa result not stored: " + e.getMessage());
                }
            }
        });
    }

    synchronized void stopAll() {
        for (Game g : new ArrayList<>(games)) {
            finish(g, "stop");
        }
        queue.clear();
    }

    /** GM: the first in the queue counts as having waited long enough. */
    synchronized String hurry() {
        if (queue.isEmpty()) {
            return "the FFA queue is empty";
        }
        final Integer first = queue.keySet().iterator().next();
        queue.put(first, 0L);
        return "FFA starts now with " + queue.size() + " player(s)";
    }

    synchronized String status() {
        return "ffa queue=" + queue.size() + ", games=" + games.size() + (filling ? " (bots coming)" : "");
    }
}
