package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.stats.Stat;
import org.l2jmobius.gameserver.mechanics.stats.functions.FuncMul;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2start.platform.api.ModuleContext;

/**
 * "Волны": a solo PvE run in a private copy of the PvP instance (same mechanism as the match maps). Endless waves of stock
 * level 80 monsters, more of them and stronger every wave; WavesSeconds per wave, WavesBreakSeconds of rest between waves
 * (full HP/MP/CP and the lobby buffs). Time out, death, .leave or logout ends the run; the best cleared wave is stored
 * (mod_arena_waves) and .waves top shows the top 10. No bots.
 */
final class ArenaWaves {
    enum Phase {
        START,
        FIGHT,
        BREAK,
        END
    }

    final class Run {
        final int charId;
        final String name;
        final int instanceId;
        final ArenaMaps.ArenaMap map;
        int wave;
        int cleared;
        Phase phase = Phase.START;
        long phaseEnds;
        int lastAnnounced = -1;
        final List<Npc> mobs = new ArrayList<>();

        Run(Player p, int instanceId, ArenaMaps.ArenaMap map, long now) {
            charId = p.getObjectId();
            name = p.getName();
            this.instanceId = instanceId;
            this.map = map;
            phaseEnds = now + (ctx.config().getInt("WavesStartSeconds") * 1000L);
        }
    }

    private final ModuleContext ctx;
    private final ArenaLoadout loadout;
    private final ArenaModule module;
    ArenaMatches matches;
    ArenaFfa ffa;
    private final Map<Integer, Run> runs = new ConcurrentHashMap<>();
    private final java.util.Random rnd = new java.util.Random();

    ArenaWaves(ModuleContext ctx, ArenaLoadout loadout, ArenaModule module) {
        this.ctx = ctx;
        this.loadout = loadout;
        this.module = module;
    }

    boolean active(Player p) {
        return (p != null) && runs.containsKey(p.getObjectId());
    }

    int running() {
        return runs.size();
    }

    private String t(Player p, String key, Object... args) {
        return ctx.i18n().get(p, key, args);
    }

    synchronized void start(Player p) {
        if (!ctx.config().getBoolean("WavesEnabled")) {
            p.sendMessage(t(p, "arena.waves.off"));
            return;
        }
        if (active(p) || matches.inMatch(p) || matches.queuedAnywhere(p) || ffa.involved(p)) {
            p.sendMessage(t(p, "arena.mode.busy"));
            return;
        }
        if (!matches.readyBase(p)) {
            p.sendMessage(t(p, "arena.party.notReady", p.getName()));
            return;
        }
        if (runs.size() >= ctx.config().getInt("WavesMaxRuns")) {
            p.sendMessage(t(p, "arena.waves.full"));
            return;
        }
        final ArenaMaps.ArenaMap map = matches.mapFor(ctx.config().getString("WavesMap"));
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(ctx.config().getInt("InstanceTemplate"));
        final Run r = new Run(p, instance.getId(), map, System.currentTimeMillis());
        runs.put(p.getObjectId(), r);
        if (p.isInParty()) {
            p.leaveParty();
        }
        final ArenaRules.Point at = map.member(0, 0);
        p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), r.instanceId);
        restore(p);
        ctx.log().info("waves start: " + p.getName() + " in instance " + r.instanceId + " on map " + map.id());
        ctx.metrics().counter("wavesRuns").inc();
        screen(p, t(p, "arena.waves.start", ctx.config().getInt("WavesStartSeconds")));
    }

    private void restore(Player p) {
        if (p.isDead()) {
            p.doRevive();
        }
        p.stopAllEffects();
        loadout.applyBuffs(p, p);
        ArenaLoadout.restore(p);
    }

    private static void screen(Player p, String text) {
        p.sendPacket(new ExShowScreenMessage(text, ExShowScreenMessage.TOP_CENTER, 4000));
        p.sendMessage(text);
    }

    synchronized void tick() {
        final long now = System.currentTimeMillis();
        for (Run r : new ArrayList<>(runs.values())) {
            try {
                step(r, now);
            } catch (RuntimeException e) {
                ctx.log().warn("waves run of " + r.name + " failed, ending it", e);
                end(r, "error");
            }
        }
    }

    private void step(Run r, long now) {
        final Player p = World.getPlayer(r.charId);
        if ((p == null) || !p.isOnline()) {
            end(r, "logout");
            return;
        }
        if (!p.isTeleporting() && (p.getInstanceId() != r.instanceId)) {
            end(r, "left the instance");
            return;
        }
        if (!p.isTeleporting() && !p.isDead() && !inside(r, p)) {
            final ArenaRules.Point at = r.map.member(0, 0);
            p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), r.instanceId);
            p.sendMessage(t(p, "arena.map.bounds"));
        }
        switch (r.phase) {
            case START, BREAK -> {
                final int left = (int) Math.ceil((r.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != r.lastAnnounced) && ((left <= 5) || ((left % 10) == 0))) {
                    r.lastAnnounced = left;
                    p.sendMessage(t(p, "arena.waves.next", r.wave + 1, left));
                }
                if (now >= r.phaseEnds) {
                    spawnWave(r, p, now);
                }
            }
            case FIGHT -> {
                r.mobs.removeIf(n -> (n == null) || n.isDead() || !n.isSpawned());
                if (r.mobs.isEmpty()) {
                    r.cleared = ModeRules.clearedWave(r.wave, true);
                    r.phase = Phase.BREAK;
                    r.lastAnnounced = -1;
                    r.phaseEnds = now + (ctx.config().getInt("WavesBreakSeconds") * 1000L);
                    restore(p);
                    ctx.log().info("waves: " + r.name + " cleared wave " + r.wave);
                    screen(p, t(p, "arena.waves.cleared", r.wave, ctx.config().getInt("WavesBreakSeconds")));
                    return;
                }
                for (Npc n : r.mobs) {
                    if (!n.isInCombat() || (n.getTarget() != p)) {
                        n.asAttackable().addDamageHate(p, 0, 100);
                        n.getAI().setIntentionAttack(p);
                    }
                }
                final int left = (int) Math.ceil((r.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != r.lastAnnounced) && ((left == 60) || (left == 30) || (left <= 10))) {
                    r.lastAnnounced = left;
                    p.sendMessage(t(p, "arena.waves.left", left, r.mobs.size()));
                }
                if (now >= r.phaseEnds) {
                    end(r, "time");
                }
            }
            case END -> {
                // ended
            }
        }
    }

    private boolean inside(Run r, Player p) {
        return r.map.inside(p.getX(), p.getY(), p.getZ());
    }

    private void spawnWave(Run r, Player p, long now) {
        r.wave++;
        final int count = ModeRules.waveCount(r.wave, ctx.config().getInt("WavesBaseCount"), ctx.config().getInt("WavesCountStep"), ctx.config().getInt("WavesMaxMobs"));
        final double mul = ModeRules.waveMultiplier(r.wave, ctx.config().getInt("WavesStatStepPercent"));
        final List<Integer> npcs = npcs();
        for (int i = 0; i < count; i++) {
            final ArenaRules.Point at = i < 3 ? r.map.member(1, i) : ModeRules.randomPoint(r.map, 250, rnd);
            final Npc n = Quest.addSpawn(ModeRules.waveNpc(npcs, r.wave, i), at.x(), at.y(), at.z(), at.heading(), false, 0, false, r.instanceId);
            if (n == null) {
                continue;
            }
            if (mul > 1.0) {
                for (Stat s : new Stat[] { Stat.MAX_HP, Stat.POWER_ATTACK, Stat.MAGIC_ATTACK, Stat.POWER_DEFENCE, Stat.MAGIC_DEFENCE }) {
                    n.addStatFunc(new FuncMul(s, 0x30, this, mul, null));
                }
                n.setCurrentHpMp(n.getMaxHp(), n.getMaxMp());
            }
            n.setRandomWalking(false);
            if (n.isAttackable()) {
                n.asAttackable().addDamageHate(p, 0, 100);
                n.getAI().setIntentionAttack(p);
            }
            r.mobs.add(n);
        }
        r.phase = Phase.FIGHT;
        r.lastAnnounced = -1;
        r.phaseEnds = now + (ctx.config().getInt("WavesSeconds") * 1000L);
        ctx.log().info("waves: " + r.name + " wave " + r.wave + ": " + r.mobs.size() + " mobs x" + String.format(java.util.Locale.ROOT, "%.2f", mul));
        screen(p, t(p, "arena.waves.wave", r.wave, r.mobs.size(), ctx.config().getInt("WavesSeconds")));
    }

    private List<Integer> npcs() {
        final List<Integer> out = new ArrayList<>();
        for (String s : ctx.config().getList("WavesNpcs")) {
            try {
                out.add(Integer.parseInt(s.trim()));
            } catch (NumberFormatException e) {
                ctx.log().warn("WavesNpcs: '" + s + "' is not an npc id");
            }
        }
        if (out.isEmpty()) {
            out.add(22137);
        }
        return out;
    }

    /** Player died in a run: it ends after a short pause (he is revived in the lobby). */
    void onDeath(Player p) {
        final Run r = runs.get(p.getObjectId());
        if ((r != null) && (r.phase != Phase.END)) {
            p.sendMessage(t(p, "arena.waves.dead"));
            ctx.scheduler().schedule("waves-death", Duration.ofSeconds(3), () -> {
                synchronized (this) {
                    if (runs.get(r.charId) == r) {
                        end(r, "death");
                    }
                }
            });
        }
    }

    synchronized boolean leave(Player p) {
        final Run r = runs.get(p.getObjectId());
        if (r == null) {
            return false;
        }
        end(r, "leave");
        return true;
    }

    synchronized void onLogout(Player p) {
        final Run r = runs.get(p.getObjectId());
        if (r != null) {
            end(r, "logout");
        }
    }

    private void end(Run r, String why) {
        if (!runs.remove(r.charId, r)) {
            return;
        }
        r.phase = Phase.END;
        for (Npc n : r.mobs) {
            if ((n != null) && n.isSpawned()) {
                n.deleteMe();
            }
        }
        r.mobs.clear();
        final Player p = World.getPlayer(r.charId);
        if ((p != null) && p.isOnline()) {
            if (p.hasSummon()) {
                p.getSummon().unSummon(p);
            }
            if (p.isDead()) {
                p.doRevive();
            }
            ArenaLoadout.restore(p);
            module.toLobby(p);
            screen(p, t(p, "arena.waves.end", r.cleared));
        }
        InstanceManager.getInstance().destroyInstance(r.instanceId);
        ctx.log().info("waves end: " + r.name + " (" + why + "), best wave of the run " + r.cleared + ", reached " + r.wave);
        store(r.charId, r.name, r.cleared);
    }

    private void store(int charId, String name, int cleared) {
        final String t = ctx.db().table("waves");
        final long now = System.currentTimeMillis();
        ctx.scheduler().schedule("waves-store", Duration.ZERO, () -> {
            try {
                ctx.db().update("INSERT INTO " + t + " (char_id, char_name, best_wave, best_at, runs) VALUES (?, ?, ?, ?, 1)"
                    + " ON DUPLICATE KEY UPDATE char_name = VALUES(char_name), best_at = IF(VALUES(best_wave) > best_wave, VALUES(best_at), best_at), best_wave = GREATEST(best_wave, VALUES(best_wave)), runs = runs + 1", charId, name, cleared, now);
            } catch (Exception e) {
                ctx.log().warn("waves result not stored: " + e.getMessage());
            }
        });
    }

    record Top(String name, int wave) {
    }

    /** .waves top: the 10 best runs and the player's own best (read off the game thread). */
    void showTop(Player p, int npcObjectId) {
        final String t = ctx.db().table("waves");
        final int charId = p.getObjectId();
        ctx.scheduler().schedule("waves-top", Duration.ZERO, () -> {
            List<Top> top;
            int own;
            try {
                top = ctx.db().query("SELECT char_name, best_wave FROM " + t + " WHERE best_wave > 0 ORDER BY best_wave DESC, best_at ASC LIMIT 10", rs -> new Top(rs.getString(1), rs.getInt(2)));
                final List<Integer> mine = ctx.db().query("SELECT best_wave FROM " + t + " WHERE char_id = ?", rs -> rs.getInt(1), charId);
                own = mine.isEmpty() ? 0 : mine.get(0);
            } catch (Exception e) {
                ctx.log().warn("waves top failed: " + e.getMessage());
                return;
            }
            final Player online = World.getPlayer(charId);
            if (online == null) {
                return;
            }
            final StringBuilder sb = new StringBuilder("<html><title>").append(t(online, "arena.waves.title")).append("</title><body><center><font color=\"LEVEL\">").append(t(online, "arena.waves.top")).append("</font></center><br><table width=270>");
            int i = 1;
            for (Top x : top) {
                sb.append("<tr><td width=30>").append(i++).append(".</td><td width=170>").append(x.name()).append("</td><td width=70><font color=\"00FF00\">").append(x.wave()).append("</font></td></tr>");
            }
            if (top.isEmpty()) {
                sb.append("<tr><td>").append(t(online, "arena.waves.empty")).append("</td></tr>");
            }
            sb.append("</table><br>").append(t(online, "arena.waves.own", own)).append("<br><br><font color=\"808080\">").append(t(online, "arena.waves.note")).append("</font></body></html>");
            final NpcHtmlMessage msg = new NpcHtmlMessage(npcObjectId);
            msg.setHtml(sb.toString());
            online.sendPacket(msg);
        });
    }

    /** Module stop / //arena stopall: every run ends, results are kept. */
    synchronized void stopAll() {
        for (Run r : new ArrayList<>(runs.values())) {
            end(r, "stop");
        }
    }
}
