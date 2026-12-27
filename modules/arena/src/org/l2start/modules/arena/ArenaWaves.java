package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.groups.PartyDistributionType;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.stats.Stat;
import org.l2jmobius.gameserver.mechanics.stats.functions.FuncMul;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2start.platform.api.ModuleContext;

/**
 * "Волны": a PvE run in a private copy of the PvP instance (same mechanism as the match maps), solo or as a group. Endless
 * waves of stock level ~80 monsters (melee, archers, mages), more of them and stronger every wave; the wave size grows with the
 * number of participants. WavesSeconds per wave, WavesBreakSeconds of rest between waves (full HP/MP/CP, lobby buffs, the dead
 * are revived when WavesReviveOnBreak). Time out, everybody dead, .leave of the last real player or logout ends the run.
 * <p>
 * Group (fixes2): the party leader starts with .waves or the NPC; his party members in the lobby join the same instance.
 * .waves N (or the NPC size choice) fills the group up to N with bot allies (a solo player too). Everybody, players and bots,
 * is one real party. A dead participant stays dead until the break.
 * <p>
 * Records (mod_arena_waves): solo record (best_wave) and group record (group_best_wave, runs with more than one participant)
 * per real character; .waves top shows both. Bots never get records.
 */
final class ArenaWaves {
    enum Phase {
        START,
        FIGHT,
        BREAK,
        END
    }

    static final class Member {
        final int id;
        final String name;
        final boolean bot;

        Member(Player p, boolean bot) {
            id = p.getObjectId();
            name = p.getName();
            this.bot = bot;
        }
    }

    final class Run {
        final int charId;
        final String name;
        final int instanceId;
        final ArenaMaps.ArenaMap map;
        final List<Member> members = new ArrayList<>();
        final boolean group;
        int wave;
        int cleared;
        Phase phase = Phase.START;
        long phaseEnds;
        int lastAnnounced = -1;
        boolean botsComing;
        final List<Npc> mobs = new ArrayList<>();

        Run(Player p, int instanceId, ArenaMaps.ArenaMap map, long now, boolean group) {
            charId = p.getObjectId();
            name = p.getName();
            this.instanceId = instanceId;
            this.map = map;
            this.group = group;
            phaseEnds = now + (ctx.config().getInt("WavesStartSeconds") * 1000L);
        }

        List<Player> online() {
            final List<Player> out = new ArrayList<>();
            for (Member m : members) {
                final Player p = World.getPlayer(m.id);
                if ((p != null) && p.isOnline()) {
                    out.add(p);
                }
            }
            return out;
        }

        boolean hasPlayer() {
            for (Member m : members) {
                final Player p = World.getPlayer(m.id);
                if (!m.bot && (p != null) && p.isOnline()) {
                    return true;
                }
            }
            return false;
        }
    }

    private final ModuleContext ctx;
    private final ArenaLoadout loadout;
    private final ArenaModule module;
    ArenaMatches matches;
    ArenaFfa ffa;
    ArenaDefense defense;
    ArenaDominion dominion;
    ArenaCampaign campaign;
    /** participant object id (players and bot allies) -> run */
    private final Map<Integer, Run> runs = new ConcurrentHashMap<>();
    private final java.util.Set<Run> all = ConcurrentHashMap.newKeySet();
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
        return all.size();
    }

    private String t(Player p, String key, Object... args) {
        return ctx.i18n().get(p, key, args);
    }

    synchronized void start(Player p) {
        start(p, 0);
    }

    /**
     * @param size 0 = the party as it is (solo if not in a party); 2..9 = a group of this size, bot allies fill the free places
     */
    synchronized void start(Player p, int size) {
        if (!ctx.config().getBoolean("WavesEnabled")) {
            p.sendMessage(t(p, "arena.waves.off"));
            return;
        }
        if (active(p) || matches.inMatch(p) || matches.queuedAnywhere(p) || ffa.involved(p) || ((defense != null) && defense.active(p))
            || ((dominion != null) && (dominion.active(p) || dominion.queued(p))) || ((campaign != null) && campaign.active(p))) {
            p.sendMessage(t(p, "arena.mode.busy"));
            return;
        }
        final Party party = p.getParty();
        if ((party != null) && !party.isLeader(p)) {
            p.sendMessage(t(p, "arena.waves.notLeader"));
            return;
        }
        final List<Player> team = new ArrayList<>();
        team.add(p);
        if (party != null) {
            for (Player o : party.getMembers()) {
                if ((o != p) && (o != null) && o.isOnline()) {
                    team.add(o);
                }
            }
        }
        for (Player o : team) {
            if (active(o) || matches.inMatch(o) || matches.queuedAnywhere(o) || ffa.involved(o) || ((defense != null) && defense.active(o))
                || ((dominion != null) && (dominion.active(o) || dominion.queued(o))) || ((campaign != null) && campaign.active(o)) || !matches.readyBase(o)) {
                for (Player x : team) {
                    x.sendMessage(t(x, "arena.party.notReady", o.getName()));
                }
                return;
            }
        }
        final int maxSize = Math.min(9, ctx.config().getInt("WavesMaxGroup"));
        if ((size != 0) && ((size < 2) || (size > maxSize))) {
            p.sendMessage(t(p, "arena.waves.badSize", maxSize));
            return;
        }
        if (team.size() > Math.max(1, size == 0 ? 9 : size)) {
            p.sendMessage(t(p, "arena.waves.tooMany", size));
            return;
        }
        final int allies = (size == 0) ? 0 : size - team.size();
        final BotSupply supply = matches.bots;
        if ((allies > 0) && ((supply == null) || !ctx.config().getBoolean("BotsEnabled"))) {
            p.sendMessage(t(p, "arena.waves.noBots"));
            return;
        }
        if ((allies > 0) && ((supply.inWorld() + allies) > ctx.config().getInt("BotMaxInWorld"))) {
            p.sendMessage(t(p, "arena.waves.noBots"));
            return;
        }
        if (all.size() >= ctx.config().getInt("WavesMaxRuns")) {
            p.sendMessage(t(p, "arena.waves.full"));
            return;
        }
        final ArenaMaps.ArenaMap map = matches.mapFor(ctx.config().getString("WavesMap"));
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(ctx.config().getInt("InstanceTemplate"));
        instance.setEjectTime(0); // a dead participant stays in the run until the break revives him
        instance.setAllowSummon(true);
        final Run r = new Run(p, instance.getId(), map, System.currentTimeMillis(), (team.size() + allies) > 1);
        all.add(r);
        int slot = 0;
        for (Player o : team) {
            r.members.add(new Member(o, false));
            runs.put(o.getObjectId(), r);
            enter(r, o, slot++);
        }
        makeParty(r, p);
        ctx.log().info("waves start: " + p.getName() + " with " + team.size() + " player(s)" + (allies > 0 ? " + " + allies + " bot allies coming" : "") + " in instance " + r.instanceId + " on map " + map.id());
        ctx.metrics().counter("wavesRuns").inc();
        announce(r, t(p, "arena.waves.start", ctx.config().getInt("WavesStartSeconds")));
        if (allies > 0) {
            r.botsComing = true;
            final List<Integer> classes = BotRules.team(allies, BotRules.pool(ctx.config().getString("BotClasses"), Loadouts.classes()), rnd);
            final ArenaRules.Point at = map.member(0, 0);
            final List<Player> snapshot = new ArrayList<>(team);
            supply.spawn(classes, at.x(), at.y(), at.z(), ctx.config().getInt("BotLevel"), loadout::equipBot, list -> {
                synchronized (this) {
                    r.botsComing = false;
                    if (!all.contains(r) || (r.phase == Phase.END)) {
                        for (Player b : list) {
                            supply.despawn(b);
                        }
                        return;
                    }
                    int s = snapshot.size();
                    for (Player b : list) {
                        supply.unmark(b.getObjectId()); // not an arena fight: the normal brain fights the monsters
                        r.members.add(new Member(b, true));
                        runs.put(b.getObjectId(), r);
                        enter(r, b, s++);
                    }
                    makeParty(r, p);
                    ctx.log().info("waves: " + list.size() + " bot allies joined " + r.name);
                }
            });
        }
    }

    private void enter(Run r, Player p, int slot) {
        final ArenaRules.Point at = r.map.member(0, slot % 9);
        if (p.isDead()) {
            p.doRevive();
        }
        p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), r.instanceId);
        restore(p);
    }

    /** Everybody of the run (players and bot allies) in one real party, led by the starter. */
    private void makeParty(Run r, Player leader) {
        final List<Player> all = r.online();
        if ((all.size() < 2) || (leader == null) || !leader.isOnline()) {
            return;
        }
        Party party = leader.getParty();
        if (party == null) {
            party = new Party(leader, PartyDistributionType.FINDERS_KEEPERS);
            leader.setParty(party);
        }
        for (Player o : all) {
            if ((o == leader) || (o.getParty() == party)) {
                continue;
            }
            if (o.isInParty()) {
                o.leaveParty();
            }
            o.joinParty(party);
        }
    }

    private void restore(Player p) {
        if (p.isDead() && !p.isTeleporting()) {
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

    private void announce(Run r, String text) {
        for (Player p : r.online()) {
            if (!runs.containsKey(p.getObjectId()) || (runs.get(p.getObjectId()) != r)) {
                continue;
            }
            screen(p, text);
        }
    }

    private void say(Run r, String key, Object... args) {
        for (Player p : r.online()) {
            p.sendMessage(t(p, key, args));
        }
    }

    synchronized void tick() {
        final long now = System.currentTimeMillis();
        for (Run r : new ArrayList<>(all)) {
            try {
                step(r, now);
            } catch (RuntimeException e) {
                ctx.log().warn("waves run of " + r.name + " failed, ending it", e);
                end(r, "error");
            }
        }
    }

    private void step(Run r, long now) {
        // members who logged out or left the instance are out of the run
        for (Member m : new ArrayList<>(r.members)) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline()) {
                removeMember(r, m, "logout");
            } else if (!p.isTeleporting() && (p.getInstanceId() != r.instanceId)) {
                if (m.bot && p.isDead()) {
                    // a dead bot pressed "To village": back into the run, dead until the break
                    final ArenaRules.Point at = r.map.member(0, 0);
                    p.setIsPendingRevive(false);
                    p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), r.instanceId);
                } else if (m.bot && !p.isDead()) {
                    final ArenaRules.Point at = r.map.member(0, 0);
                    p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), r.instanceId);
                } else {
                    removeMember(r, m, "left the instance");
                }
            }
        }
        if (!all.contains(r)) {
            return;
        }
        if (!r.hasPlayer()) {
            end(r, "no players left");
            return;
        }
        final List<Player> here = r.online();
        for (Player p : here) {
            if (!p.isTeleporting() && !p.isDead() && !r.map.inside(p.getX(), p.getY(), p.getZ())) {
                final ArenaRules.Point at = r.map.member(0, 0);
                p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), r.instanceId);
                p.sendMessage(t(p, "arena.map.bounds"));
            }
        }
        switch (r.phase) {
            case START, BREAK -> {
                final int left = (int) Math.ceil((r.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != r.lastAnnounced) && ((left <= 5) || ((left % 10) == 0))) {
                    r.lastAnnounced = left;
                    say(r, "arena.waves.next", r.wave + 1, left);
                }
                if ((now >= r.phaseEnds) && !r.botsComing) {
                    spawnWave(r, now);
                }
            }
            case FIGHT -> {
                boolean anyAlive = false;
                for (Player p : here) {
                    if (!p.isDead() && !p.isTeleporting()) {
                        anyAlive = true;
                    }
                }
                // teleports right after entering: do not end a run while somebody is still arriving
                if (!anyAlive && here.stream().noneMatch(Player::isTeleporting)) {
                    end(r, "all dead");
                    return;
                }
                r.mobs.removeIf(n -> (n == null) || n.isDead() || !n.isSpawned());
                if (r.mobs.isEmpty()) {
                    r.cleared = ModeRules.clearedWave(r.wave, true);
                    r.phase = Phase.BREAK;
                    r.lastAnnounced = -1;
                    r.phaseEnds = now + (ctx.config().getInt("WavesBreakSeconds") * 1000L);
                    final boolean revive = ctx.config().getBoolean("WavesReviveOnBreak");
                    for (Player p : here) {
                        if (p.isDead()) {
                            if (revive && !p.isTeleporting()) {
                                p.setIsPendingRevive(false);
                                p.doRevive();
                            } else {
                                continue;
                            }
                        }
                        restore(p);
                    }
                    ctx.log().info("waves: " + r.name + " cleared wave " + r.wave);
                    announce(r, t(here.get(0), "arena.waves.cleared", r.wave, ctx.config().getInt("WavesBreakSeconds")));
                    return;
                }
                final List<Player> alive = new ArrayList<>();
                for (Player p : here) {
                    if (!p.isDead()) {
                        alive.add(p);
                    }
                }
                int k = 0;
                for (Npc n : r.mobs) {
                    if (alive.isEmpty()) {
                        break;
                    }
                    final Player target = (n.getTarget() instanceof Player tp) && alive.contains(tp) ? tp : alive.get(k++ % alive.size());
                    if (!n.isInCombat() || (n.getTarget() != target)) {
                        n.asAttackable().addDamageHate(target, 0, 100);
                        n.getAI().setIntentionAttack(target);
                    }
                }
                final int left = (int) Math.ceil((r.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != r.lastAnnounced) && ((left == 60) || (left == 30) || (left <= 10))) {
                    r.lastAnnounced = left;
                    say(r, "arena.waves.left", left, r.mobs.size());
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

    private void removeMember(Run r, Member m, String why) {
        r.members.remove(m);
        runs.remove(m.id, r);
        final Player p = World.getPlayer(m.id);
        if (m.bot) {
            dropBot(p);
        } else if ((p != null) && p.isOnline()) {
            if (p.isInParty() && (r.members.size() > 0)) {
                p.leaveParty();
            }
            if (p.isDead()) {
                p.doRevive();
            }
            module.toLobby(p);
        }
        ctx.log().info("waves: " + m.name + " left the run of " + r.name + " (" + why + ")");
    }

    private void dropBot(Player b) {
        final BotSupply s = matches.bots;
        if ((b == null) || (s == null)) {
            return;
        }
        if (b.isInParty()) {
            b.leaveParty();
        }
        s.despawn(b);
    }

    private boolean inside(Run r, Player p) {
        return r.map.inside(p.getX(), p.getY(), p.getZ());
    }

    private void spawnWave(Run r, long now) {
        r.wave++;
        final int participants = Math.max(1, r.members.size());
        final int solo = ModeRules.waveCount(r.wave, ctx.config().getInt("WavesBaseCount"), ctx.config().getInt("WavesCountStep"), ctx.config().getInt("WavesMaxMobs"));
        final int count = ModeRules.groupWaveCount(solo, participants, ctx.config().getInt("WavesExtraPerParticipantPercent"), ctx.config().getInt("WavesGroupMaxMobs"));
        final double mul = ModeRules.waveMultiplier(r.wave, ctx.config().getInt("WavesStatStepPercent"));
        final List<Integer> npcs = mix(r.wave);
        final List<Player> alive = new ArrayList<>();
        for (Player p : r.online()) {
            if (!p.isDead()) {
                alive.add(p);
            }
        }
        for (int i = 0; i < count; i++) {
            final ArenaRules.Point at = i < 3 ? r.map.member(1, i) : ModeRules.randomPoint(r.map, 250, rnd);
            final Npc n = Quest.addSpawn(npcs.get(i % npcs.size()), at.x(), at.y(), at.z(), at.heading(), false, 0, false, r.instanceId);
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
            if (n.isAttackable() && !alive.isEmpty()) {
                final Player target = alive.get(i % alive.size());
                n.asAttackable().addDamageHate(target, 0, 100);
                n.getAI().setIntentionAttack(target);
            }
            r.mobs.add(n);
        }
        r.phase = Phase.FIGHT;
        r.lastAnnounced = -1;
        r.phaseEnds = now + (ctx.config().getInt("WavesSeconds") * 1000L);
        ctx.log().info("waves: " + r.name + " wave " + r.wave + ": " + r.mobs.size() + " mobs (" + participants + " participants) x" + String.format(java.util.Locale.ROOT, "%.2f", mul));
        announce(r, ctx.i18n().get("ru", "arena.waves.wave", r.wave, r.mobs.size(), ctx.config().getInt("WavesSeconds")));
    }

    private List<Integer> ids(String key) {
        final List<Integer> out = new ArrayList<>();
        for (String s : ctx.config().getList(key)) {
            try {
                out.add(Integer.parseInt(s.trim()));
            } catch (NumberFormatException e) {
                ctx.log().warn(key + ": '" + s + "' is not an npc id");
            }
        }
        return out;
    }

    /** The wave's mob list in mix order: melee, archers and mages by WavesMixMelee/Archer/Mage, rotated by wave. */
    private List<Integer> mix(int wave) {
        final List<Integer> melee = ids("WavesNpcsMelee");
        if (melee.isEmpty()) {
            melee.addAll(ids("WavesNpcs"));
        }
        final List<Integer> order = ModeRules.mixOrder(melee, ids("WavesNpcsArcher"), ids("WavesNpcsMage"), ctx.config().getInt("WavesMixMelee"), ctx.config().getInt("WavesMixArcher"), ctx.config().getInt("WavesMixMage"), wave);
        if (order.isEmpty()) {
            order.add(22137);
        }
        return order;
    }

    /** Player died in a run: he stays dead until the break; the run ends when everybody is dead. */
    void onDeath(Player p) {
        final Run r = runs.get(p.getObjectId());
        if ((r != null) && (r.phase != Phase.END)) {
            p.sendMessage(t(p, "arena.waves.dead"));
        }
    }

    synchronized boolean leave(Player p) {
        final Run r = runs.get(p.getObjectId());
        if (r == null) {
            return false;
        }
        if (p.getObjectId() == r.charId) {
            end(r, "leader left");
            return true;
        }
        for (Member m : new ArrayList<>(r.members)) {
            if (m.id == p.getObjectId()) {
                removeMember(r, m, "leave");
            }
        }
        if (!r.hasPlayer()) {
            end(r, "no players left");
        }
        return true;
    }

    synchronized void onLogout(Player p) {
        final Run r = runs.get(p.getObjectId());
        if (r == null) {
            return;
        }
        for (Member m : new ArrayList<>(r.members)) {
            if (m.id == p.getObjectId()) {
                removeMember(r, m, "logout");
            }
        }
        if (!r.hasPlayer()) {
            end(r, "logout");
        }
    }

    private void end(Run r, String why) {
        if (!all.remove(r)) {
            return;
        }
        r.phase = Phase.END;
        for (Npc n : r.mobs) {
            if ((n != null) && n.isSpawned()) {
                n.deleteMe();
            }
        }
        r.mobs.clear();
        final boolean group = r.group;
        for (Member m : new ArrayList<>(r.members)) {
            runs.remove(m.id, r);
            final Player p = World.getPlayer(m.id);
            if (m.bot) {
                dropBot(p);
                continue;
            }
            if ((p != null) && p.isOnline()) {
                if (p.hasSummon()) {
                    p.getSummon().unSummon(p);
                }
                if (p.isDead()) {
                    p.setIsPendingRevive(false);
                    p.doRevive();
                }
                ArenaLoadout.restore(p);
                module.toLobby(p);
                screen(p, t(p, "arena.waves.end", r.cleared));
            }
            store(m.id, m.name, r.cleared, group);
        }
        r.members.clear();
        InstanceManager.getInstance().destroyInstance(r.instanceId);
        ctx.log().info("waves end: " + r.name + " (" + why + ", " + (group ? "group" : "solo") + "), best wave of the run " + r.cleared + ", reached " + r.wave);
    }

    private void store(int charId, String name, int cleared, boolean group) {
        final String t = ctx.db().table("waves");
        final long now = System.currentTimeMillis();
        final String col = group ? "group_best_wave" : "best_wave";
        final String at = group ? "group_best_at" : "best_at";
        ctx.scheduler().schedule("waves-store", Duration.ZERO, () -> {
            try {
                ctx.db().update("INSERT INTO " + t + " (char_id, char_name, " + col + ", " + at + ", runs) VALUES (?, ?, ?, ?, 1)"
                    + " ON DUPLICATE KEY UPDATE char_name = VALUES(char_name), " + at + " = IF(VALUES(" + col + ") > " + col + ", VALUES(" + at + "), " + at + "), " + col + " = GREATEST(" + col + ", VALUES(" + col + ")), runs = runs + 1", charId, name, cleared, now);
            } catch (Exception e) {
                ctx.log().warn("waves result not stored: " + e.getMessage());
            }
        });
    }

    record Top(String name, int wave) {
    }

    /** .waves top: the 10 best solo runs, the 10 best group runs, and the player's own records (read off the game thread). */
    void showTop(Player p, int npcObjectId) {
        final String t = ctx.db().table("waves");
        final int charId = p.getObjectId();
        ctx.scheduler().schedule("waves-top", Duration.ZERO, () -> {
            List<Top> solo;
            List<Top> group;
            int ownSolo = 0;
            int ownGroup = 0;
            try {
                solo = ctx.db().query("SELECT char_name, best_wave FROM " + t + " WHERE best_wave > 0 ORDER BY best_wave DESC, best_at ASC LIMIT 10", rs -> new Top(rs.getString(1), rs.getInt(2)));
                group = ctx.db().query("SELECT char_name, group_best_wave FROM " + t + " WHERE group_best_wave > 0 ORDER BY group_best_wave DESC, group_best_at ASC LIMIT 10", rs -> new Top(rs.getString(1), rs.getInt(2)));
                for (var row : ctx.db().query("SELECT best_wave, group_best_wave FROM " + t + " WHERE char_id = ?", rs -> new int[] { rs.getInt(1), rs.getInt(2) }, charId)) {
                    ownSolo = row[0];
                    ownGroup = row[1];
                }
            } catch (Exception e) {
                ctx.log().warn("waves top failed: " + e.getMessage());
                return;
            }
            final Player online = World.getPlayer(charId);
            if (online == null) {
                return;
            }
            final StringBuilder sb = new StringBuilder("<html><title>").append(t(online, "arena.waves.title")).append("</title><body><center><font color=\"LEVEL\">").append(t(online, "arena.waves.top")).append("</font></center><br>");
            table(sb, online, "arena.waves.topSolo", solo);
            sb.append("<br>");
            table(sb, online, "arena.waves.topGroup", group);
            sb.append("<br>").append(t(online, "arena.waves.own", ownSolo, ownGroup)).append("<br><br><font color=\"808080\">").append(t(online, "arena.waves.note")).append("</font></body></html>");
            final NpcHtmlMessage msg = new NpcHtmlMessage(npcObjectId);
            msg.setHtml(sb.toString());
            online.sendPacket(msg);
        });
    }

    private void table(StringBuilder sb, Player p, String title, List<Top> top) {
        sb.append("<font color=\"LEVEL\">").append(t(p, title)).append("</font><table width=270>");
        int i = 1;
        for (Top x : top) {
            sb.append("<tr><td width=30>").append(i++).append(".</td><td width=170>").append(x.name()).append("</td><td width=70><font color=\"00FF00\">").append(x.wave()).append("</font></td></tr>");
        }
        if (top.isEmpty()) {
            sb.append("<tr><td>").append(t(p, "arena.waves.empty")).append("</td></tr>");
        }
        sb.append("</table>");
    }

    /** NPC: solo, or a group of 2..9 with bot allies. */
    void menu(org.l2jmobius.gameserver.entity.actor.Npc npc, Player p) {
        final String bp = "bypass -h npc_" + npc.getObjectId() + "_arena ";
        final StringBuilder sb = new StringBuilder("<html><title>Arena Manager</title><body><center><font color=\"LEVEL\">").append(t(p, "arena.waves.title")).append("</font></center><br>");
        sb.append("<a action=\"").append(bp).append("wavesgo 0\">").append(t(p, "arena.waves.menu.solo")).append("</a><br><br>");
        sb.append(t(p, "arena.waves.menu.allies")).append("<br><table width=270>");
        final int max = Math.min(9, ctx.config().getInt("WavesMaxGroup"));
        for (int n = 2; n <= max; n++) {
            sb.append(n % 2 == 0 ? "<tr>" : "").append("<td><a action=\"").append(bp).append("wavesgo ").append(n).append("\">").append(t(p, "arena.waves.menu.size", n)).append("</a></td>").append(n % 2 == 1 ? "</tr>" : "");
        }
        if ((max % 2) == 0) {
            sb.append("</tr>");
        }
        sb.append("</table><br><a action=\"").append(bp).append("wavestop\">").append(t(p, "arena.waves.top")).append("</a><br><br><font color=\"808080\">").append(t(p, "arena.waves.menu.note")).append("</font><br><center><a action=\"").append(bp).append("main\">").append(t(p, "arena.shop.back")).append("</a></center></body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    /** Module stop / //arena stopall: every run ends, results are kept. */
    synchronized void stopAll() {
        for (Run r : new ArrayList<>(all)) {
            end(r, "stop");
        }
    }
}
