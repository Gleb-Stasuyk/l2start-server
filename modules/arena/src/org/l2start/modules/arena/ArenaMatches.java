package org.l2start.modules.arena;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.entity.zone.ZoneType;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.network.serverpackets.SkillCoolTime;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2start.platform.api.ModuleContext;

/**
 * Stage E3: 1x1 queue and match engine. Every match runs in its own dynamic copy of the Coliseum instance (template 3049),
 * so several matches run at once and players of one match see only each other. One 1-second tick drives all matches.
 */
final class ArenaMatches {
    enum Phase {
        FOUND,
        COUNTDOWN,
        FIGHT,
        BETWEEN,
        END
    }

    final class Match {
        final int[] ids;
        final String[] names;
        final MatchScore score;
        int instanceId;
        volatile Phase phase = Phase.FOUND;
        long phaseEnds;
        int lastAnnounced = -1;

        Match(Player a, Player b, int bestOf, long now, int foundSeconds) {
            ids = new int[] { a.getObjectId(), b.getObjectId() };
            names = new String[] { a.getName(), b.getName() };
            score = new MatchScore(bestOf);
            phaseEnds = now + (foundSeconds * 1000L);
        }

        int side(int objectId) {
            return ids[0] == objectId ? 0 : 1;
        }

        Player player(int side) {
            return World.getPlayer(ids[side]);
        }
    }

    final MatchQueue queue = new MatchQueue();
    private final Map<Integer, Match> byPlayer = new ConcurrentHashMap<>();
    private final List<Match> matches = new CopyOnWriteArrayList<>();
    private final ModuleContext ctx;
    private final ArenaLoadout loadout;
    private final ArenaModule module;
    private volatile ZoneType zone;

    ArenaMatches(ModuleContext ctx, ArenaLoadout loadout, ArenaModule module) {
        this.ctx = ctx;
        this.loadout = loadout;
        this.module = module;
    }

    void resolveZone() {
        final String name = ctx.config().getString("MatchZone");
        zone = ZoneManager.getInstance().getZoneByName(name);
        if (zone == null) {
            ctx.log().warn("match zone " + name + " not found: 1x1 matches are off");
        }
    }

    int running() {
        return matches.size();
    }

    boolean inMatch(Player p) {
        return byPlayer.containsKey(p.getObjectId());
    }

    /** Participant who must not act: countdown, between rounds, match end. */
    boolean held(Player p) {
        final Match m = byPlayer.get(p.getObjectId());
        return (m != null) && ((m.phase == Phase.COUNTDOWN) || (m.phase == Phase.BETWEEN) || (m.phase == Phase.END));
    }

    // ---------- queue ----------

    boolean ready(Player p) {
        return (p != null) && p.isOnline() && !p.isDead() && ArenaLoadout.inLobby(p) && ArenaLoadout.thirdClass(p) && hasArenaWeapon(p) && !inMatch(p);
    }

    static boolean hasArenaWeapon(Player p) {
        return (p.getActiveWeaponInstance() != null) && ArenaLoadout.GEAR.contains(p.getActiveWeaponInstance().getId());
    }

    void join(Player p) {
        if (inMatch(p) || queue.contains(p.getObjectId())) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.already"));
            return;
        }
        if (zone == null) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.off"));
            return;
        }
        if (!ready(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.notReady"));
            return;
        }
        queue.join(p.getObjectId());
        p.sendMessage(ctx.i18n().get(p, "arena.queue.joined", queue.size()));
    }

    void leave(Player p) {
        if (queue.leave(p.getObjectId())) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.left"));
        } else if (inMatch(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.inMatch"));
        } else {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.notIn"));
        }
    }

    /** GM: start a match of two online players at once (no queue). */
    boolean force(Player a, Player b) {
        if ((a == null) || (b == null) || (a == b) || inMatch(a) || inMatch(b) || (zone == null)) {
            return false;
        }
        queue.leave(a.getObjectId());
        queue.leave(b.getObjectId());
        create(a, b);
        return true;
    }

    // ---------- events ----------

    void onDeath(Player p) {
        final Match m = byPlayer.get(p.getObjectId());
        if ((m != null) && (m.phase == Phase.FIGHT)) {
            endRound(m, 1 - m.side(p.getObjectId()));
        }
    }

    void onLogout(Player p) {
        queue.leave(p.getObjectId());
        final Match m = byPlayer.get(p.getObjectId());
        if (m != null) {
            forfeit(m, m.side(p.getObjectId()));
        }
    }

    // ---------- tick ----------

    synchronized void tick() {
        final long now = System.currentTimeMillis();
        for (Match m : matches) {
            try {
                step(m, now);
            } catch (RuntimeException e) {
                ctx.log().warn("match " + m.names[0] + " vs " + m.names[1] + " failed, ending it", e);
                release(m);
            }
        }
        while ((zone != null) && (matches.size() < ctx.config().getInt("MaxMatches"))) {
            final int[] pair = queue.pollPair(id -> ready(World.getPlayer(id)));
            if (pair == null) {
                break;
            }
            create(World.getPlayer(pair[0]), World.getPlayer(pair[1]));
        }
    }

    private void create(Player a, Player b) {
        final int found = ctx.config().getInt("FoundSeconds");
        final Match m = new Match(a, b, ctx.config().getInt("Rounds"), System.currentTimeMillis(), found);
        byPlayer.put(m.ids[0], m);
        byPlayer.put(m.ids[1], m);
        matches.add(m);
        a.sendMessage(ctx.i18n().get(a, "arena.match.found", b.getName(), found));
        b.sendMessage(ctx.i18n().get(b, "arena.match.found", a.getName(), found));
        screen(m, ctx.i18n().get(a, "arena.screen.found"));
        ctx.log().info("1x1 match found: " + a.getName() + " vs " + b.getName() + " (running " + matches.size() + ")");
    }

    private void step(Match m, long now) {
        switch (m.phase) {
            case FOUND -> {
                for (int s = 0; s < 2; s++) {
                    final Player p = m.player(s);
                    if ((p == null) || !p.isOnline() || p.isDead() || !ArenaLoadout.inLobby(p)) {
                        cancel(m, s);
                        return;
                    }
                }
                if (now >= m.phaseEnds) {
                    enter(m);
                }
            }
            case COUNTDOWN -> {
                if (lost(m)) {
                    return;
                }
                final int left = (int) Math.ceil((m.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != m.lastAnnounced) && ((left <= 5) || ((left % 5) == 0))) {
                    m.lastAnnounced = left;
                    message(m, new SystemMessage(SystemMessageId.IN_S1_SECOND_S_THE_GAME_WILL_BEGIN).addInt(left));
                }
                if (now >= m.phaseEnds) {
                    fight(m, now);
                }
            }
            case FIGHT -> {
                if (lost(m)) {
                    return;
                }
                final int left = (int) Math.ceil((m.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != m.lastAnnounced) && ((left == 30) || (left == 10) || (left <= 5))) {
                    m.lastAnnounced = left;
                    message(m, new SystemMessage(SystemMessageId.THE_GAME_WILL_END_IN_S1_SECOND_S).addInt(left));
                }
                if (now >= m.phaseEnds) {
                    final Player a = m.player(0);
                    final Player b = m.player(1);
                    endRound(m, MatchScore.byHp(a.getCurrentHp(), a.getMaxHp(), b.getCurrentHp(), b.getMaxHp()));
                }
            }
            case BETWEEN -> {
                if (lost(m)) {
                    return;
                }
                if (now >= m.phaseEnds) {
                    if (m.score.finished()) {
                        finish(m);
                    } else {
                        prepareRound(m);
                    }
                }
            }
            case END -> {
                if (now >= m.phaseEnds) {
                    release(m);
                }
            }
        }
    }

    /** Disconnect, teleport out, left the zone: forfeit. */
    private boolean lost(Match m) {
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            if ((p != null) && p.isTeleporting()) {
                continue;
            }
            if ((p == null) || !p.isOnline() || (p.getInstanceId() != m.instanceId) || !zone.isInsideZone(p.getX(), p.getY(), p.getZ())) {
                forfeit(m, s);
                return true;
            }
        }
        return false;
    }

    private void cancel(Match m, int missingSide) {
        matches.remove(m);
        byPlayer.remove(m.ids[0]);
        byPlayer.remove(m.ids[1]);
        final Player other = m.player(1 - missingSide);
        if ((other != null) && other.isOnline()) {
            queue.requeueFirst(other.getObjectId());
            other.sendMessage(ctx.i18n().get(other, "arena.match.lost"));
        }
        ctx.log().info("1x1 match cancelled before start: " + m.names[missingSide] + " is not ready");
    }

    private void enter(Match m) {
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(ctx.config().getInt("InstanceTemplate"));
        instance.setAllowSummon(false);
        m.instanceId = instance.getId();
        ctx.log().info("1x1 match start: " + m.names[0] + " vs " + m.names[1] + " in instance " + m.instanceId);
        prepareRound(m);
    }

    private void prepareRound(Match m) {
        final ArenaRules.Point[] start = { ArenaRules.parsePoint(ctx.config().getString("StartA")), ArenaRules.parsePoint(ctx.config().getString("StartB")) };
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            if (p.isDead()) {
                p.doRevive();
            }
            if (p.hasSummon()) {
                p.getSummon().unSummon(p);
            }
            p.abortAttack();
            p.abortCast();
            p.setTarget(null);
            p.stopAllEffects();
            loadout.applyBuffs(p, p);
            p.resetTimeStamps();
            p.resetDisabledSkills();
            p.sendPacket(new SkillCoolTime(p));
            ArenaLoadout.restore(p);
            p.setInvul(true);
            p.setImmobilized(true);
            p.teleToLocation(start[s].x(), start[s].y(), start[s].z(), start[s].heading(), m.instanceId);
        }
        m.phase = Phase.COUNTDOWN;
        m.lastAnnounced = -1;
        m.phaseEnds = System.currentTimeMillis() + (ctx.config().getInt("CountdownSeconds") * 1000L);
        screen(m, ctx.i18n().get(m.player(0), "arena.round", m.score.nextRound()) + "  " + m.names[0] + " " + m.score.wins(0) + " : " + m.score.wins(1) + " " + m.names[1]);
    }

    private void fight(Match m, long now) {
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            ArenaLoadout.restore(p);
            p.setImmobilized(false);
            p.setInvul(false);
        }
        m.phase = Phase.FIGHT;
        m.lastAnnounced = -1;
        m.phaseEnds = now + (ctx.config().getInt("RoundSeconds") * 1000L);
        message(m, new SystemMessage(SystemMessageId.THE_MATCH_HAS_STARTED_FIGHT));
    }

    private void endRound(Match m, int winner) {
        if (m.phase != Phase.FIGHT) {
            return;
        }
        m.score.round(winner);
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            if (p != null) {
                p.abortAttack();
                p.abortCast();
                p.setInvul(true);
            }
        }
        // death is not a real death: revive at once (closes the restart dialog before "to village" can be pressed)
        ctx.scheduler().schedule("revive", Duration.ofMillis(1500), () -> {
            for (int s = 0; s < 2; s++) {
                final Player p = m.player(s);
                if ((p != null) && p.isOnline() && p.isDead() && byPlayer.containsKey(p.getObjectId())) {
                    p.doRevive();
                    p.setInvul(true);
                    ArenaLoadout.restore(p);
                }
            }
        });
        final int round = m.score.played();
        final Player any = m.player(0);
        final String text = winner == MatchScore.TIE ? ctx.i18n().get(any, "arena.round.tie", round, m.score.wins(0), m.score.wins(1)) : ctx.i18n().get(any, "arena.round.won", round, m.names[winner], m.score.wins(0), m.score.wins(1));
        screen(m, text);
        message(m, text);
        m.phase = Phase.BETWEEN;
        m.phaseEnds = System.currentTimeMillis() + (ctx.config().getInt("BetweenSeconds") * 1000L);
    }

    private void forfeit(Match m, int loser) {
        if (m.phase == Phase.END) {
            return;
        }
        if (m.phase == Phase.FOUND) {
            cancel(m, loser);
            return;
        }
        m.score.forfeit(loser);
        final Player other = m.player(1 - loser);
        if (other != null) {
            other.sendMessage(ctx.i18n().get(other, "arena.match.forfeit", m.names[loser]));
        }
        ctx.log().info("1x1 forfeit: " + m.names[loser]);
        finish(m);
    }

    private void finish(Match m) {
        m.phase = Phase.END;
        final int winner = m.score.winner();
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            if (p != null) {
                p.abortAttack();
                p.abortCast();
                p.setInvul(true);
            }
        }
        if (winner == MatchScore.TIE) {
            message(m, new SystemMessage(SystemMessageId.THERE_IS_NO_VICTOR_THE_MATCH_ENDS_IN_A_TIE));
        } else {
            message(m, new SystemMessage(SystemMessageId.CONGRATULATIONS_S1_YOU_WIN_THE_MATCH).addString(m.names[winner]));
            screen(m, m.names[winner] + "  " + m.score.wins(0) + " : " + m.score.wins(1));
        }
        final int back = ctx.config().getInt("ReturnSeconds");
        message(m, new SystemMessage(SystemMessageId.YOU_WILL_BE_MOVED_BACK_TO_TOWN_IN_S1_SECOND_S).addInt(back));
        m.phaseEnds = System.currentTimeMillis() + (back * 1000L);
        ctx.log().info("1x1 match end: " + m.names[0] + " " + m.score.wins(0) + ":" + m.score.wins(1) + " " + m.names[1] + (winner == MatchScore.TIE ? " tie" : " winner " + m.names[winner]) + (m.score.forfeited() ? " (forfeit)" : ""));
        ctx.metrics().counter("matches1x1").inc();
        store(m, winner);
    }

    private void release(Match m) {
        matches.remove(m);
        for (int s = 0; s < 2; s++) {
            byPlayer.remove(m.ids[s]);
            final Player p = m.player(s);
            if ((p != null) && p.isOnline()) {
                if (p.isDead()) {
                    p.doRevive();
                }
                p.setImmobilized(false);
                p.setInvul(false);
                ArenaLoadout.restore(p);
                module.toLobby(p);
            }
        }
        if (m.instanceId > 0) {
            InstanceManager.getInstance().destroyInstance(m.instanceId);
        }
    }

    /** Ends every match at once (module disable / shutdown): players go to the lobby, no result is stored. */
    synchronized void stopAll() {
        for (Match m : matches) {
            release(m);
        }
    }

    private void store(Match m, int winner) {
        final String table = ctx.db().table("player");
        final int[] ids = m.ids.clone();
        ctx.scheduler().schedule("match-result", Duration.ZERO, () -> {
            for (int s = 0; s < 2; s++) {
                final String col = winner == MatchScore.TIE ? "draws" : (winner == s ? "wins" : "losses");
                try {
                    ctx.db().update("UPDATE " + table + " SET " + col + " = " + col + " + 1 WHERE char_id = ?", ids[s]);
                } catch (Exception e) {
                    ctx.log().warn("match result not stored: " + e.getMessage());
                }
            }
        });
    }

    private void message(Match m, SystemMessage sm) {
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            if (p != null) {
                p.sendPacket(sm);
            }
        }
    }

    private void message(Match m, String text) {
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            if (p != null) {
                p.sendMessage(text);
            }
        }
    }

    private void screen(Match m, String text) {
        final ExShowScreenMessage msg = new ExShowScreenMessage(text, 4000);
        for (int s = 0; s < 2; s++) {
            final Player p = m.player(s);
            if (p != null) {
                p.sendPacket(msg);
            }
        }
    }

    String status() {
        final StringBuilder sb = new StringBuilder("queue=" + queue.size() + ", matches=" + matches.size());
        for (Match m : matches) {
            sb.append("; ").append(m.names[0]).append(' ').append(m.score.wins(0)).append(':').append(m.score.wins(1)).append(' ').append(m.names[1]).append(' ').append(m.phase);
        }
        return sb.toString();
    }
}
