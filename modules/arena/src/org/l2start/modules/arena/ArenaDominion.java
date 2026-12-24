package org.l2start.modules.arena;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import java.time.Duration;

import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.creature.Team;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.enums.player.ShortcutType;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.entity.actor.holders.player.Shortcut;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.item.Henna;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.mechanics.options.Augmentation;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.stats.Stat;
import org.l2jmobius.gameserver.mechanics.stats.functions.FuncMul;
import org.l2jmobius.gameserver.network.serverpackets.EtcStatusUpdate;
import org.l2jmobius.gameserver.network.serverpackets.ExAutoSoulShot;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.network.serverpackets.ShortcutInit;
import org.l2jmobius.gameserver.util.StatSet;
import org.l2start.platform.api.ModuleContext;

/**
 * Dominion: Blue vs Red capture at Aden Coliseum (docs/DOMINION_PLAN.md). Queue on a side in Giran lobby,
 * match in a dynamic instance with isolated run gear (Defense-style stash), bots fill empty seats, three control points,
 * flank farming and periodic Mini-RB. Alt+B HUD for score, orders and paid GM shop.
 */
final class ArenaDominion {
    static final int HERALD_NPC_ID = 95101;
    static final int ALTAR_NPC_ID = 95122;

    enum Phase {
        STARTING,
        FIGHT,
        END
    }

    static final class Queued {
        final DominionRules.Side side;
        final long joinedAt;

        Queued(DominionRules.Side side, long joinedAt) {
            this.side = side;
            this.joinedAt = joinedAt;
        }
    }

    static final class Member {
        final int id;
        final String name;
        final DominionRules.Side side;
        final int slot;
        final boolean bot;
        int goal;
        long reviveAt;
        Saved saved;

        Member(Player p, DominionRules.Side side, int slot, boolean bot) {
            id = p.getObjectId();
            name = p.getName();
            this.side = side;
            this.slot = slot;
            this.bot = bot;
        }
    }

    static final class Saved {
        final DefenseProgress.Snap snap;
        final int[] hennas;
        final int[] paper = new int[Inventory.PAPERDOLL_TOTALSLOTS];
        final List<int[]> shortcuts = new ArrayList<>();
        final List<Integer> issued = new ArrayList<>();
        final int[] crystals = new int[5];
        final List<int[]> enchants = new ArrayList<>();

        Saved(DefenseProgress.Snap snap, int[] hennas) {
            this.snap = snap;
            this.hennas = hennas;
        }
    }

    final class Match {
        final int instanceId;
        final long startedAt = System.currentTimeMillis();
        long endsAt;
        long holdTickAt;
        long nextMiniRbAt;
        long lastCaptureTick;
        Phase phase = Phase.STARTING;
        int blueScore;
        int redScore;
        DominionBots.Order blueOrder = DominionBots.Order.AUTO;
        DominionBots.Order redOrder = DominionBots.Order.AUTO;
        final List<Member> members = new ArrayList<>();
        final DominionCapture.Point pointA = new DominionCapture.Point(DominionCapture.PointId.A);
        final DominionCapture.Point pointB = new DominionCapture.Point(DominionCapture.PointId.B);
        final DominionCapture.Point pointC = new DominionCapture.Point(DominionCapture.PointId.C);
        Npc altarA;
        Npc altarB;
        Npc altarC;
        final List<Npc> shops = new ArrayList<>();
        final List<Npc> northMobs = new ArrayList<>();
        final List<Npc> southMobs = new ArrayList<>();
        Npc miniRb;
        boolean miniRbUp;
        boolean botsFilling;

        Match(int instanceId) {
            this.instanceId = instanceId;
        }
    }

    private final ModuleContext ctx;
    private final ArenaModule module;
    ArenaMatches matches;
    ArenaWaves waves;
    ArenaFfa ffa;
    ArenaDefense defense;
    ArenaShop gmShop;

    private final Map<Integer, Queued> queue = new LinkedHashMap<>();
    private final Map<Integer, Match> byPlayer = new ConcurrentHashMap<>();
    private final Set<Match> all = ConcurrentHashMap.newKeySet();
    private final Set<Integer> lockedItems = ConcurrentHashMap.newKeySet();
    private final Set<Integer> trackedMobs = ConcurrentHashMap.newKeySet();
    private final Set<Integer> paidMobs = ConcurrentHashMap.newKeySet();
    private static final Object BOT_WEIGHT_OWNER = new Object();
    private final java.util.Random rnd = new java.util.Random();

    ArenaDominion(ModuleContext ctx, ArenaModule module) {
        this.ctx = ctx;
        this.module = module;
    }

    boolean active(Player p) {
        return (p != null) && byPlayer.containsKey(p.getObjectId());
    }

    boolean queued(Player p) {
        return (p != null) && queue.containsKey(p.getObjectId());
    }

    int running() {
        return all.size();
    }

    private String t(Player p, String key, Object... args) {
        return ctx.i18n().get(p, key, args);
    }

    /**
     * Busy for joining the Dominion queue: already queued/active here, or another arena mode.
     * Do not use this for {@link #matesFromQueue()} / {@link #launchMatch(Player)} — every queued
     * player would look busy and the match could never start.
     */
    private boolean busy(Player p) {
        return queued(p) || busyOutsideQueue(p);
    }

    /** Busy for launching: active Dominion match or another arena mode — not mere presence in this queue. */
    private boolean busyOutsideQueue(Player p) {
        return active(p) || matches.inMatch(p) || matches.queuedAnywhere(p) || waves.active(p) || ffa.involved(p)
            || ((defense != null) && defense.active(p));
    }

    private DominionRules.Zone zone() {
        return DominionRules.zone(ctx.config().getString("DominionZone"), ctx.config().getInt("DominionZoneMinZ"), ctx.config().getInt("DominionZoneMaxZ"));
    }

    private int teamSize() {
        return DominionRules.clampTeamSize(ctx.config().getInt("DominionTeamSize"));
    }

    // ==================== Lobby ====================

    void show(Npc npc, Player p) {
        final String bp = "bypass -h npc_" + npc.getObjectId() + "_dominion ";
        final StringBuilder sb = new StringBuilder("<html><title>").append(t(p, "arena.dominion.title")).append("</title><body>");
        sb.append("<center><font color=\"LEVEL\">").append(t(p, "arena.dominion.title")).append("</font></center><br>");
        sb.append(t(p, "arena.dominion.menu", ctx.config().getInt("DominionScoreToWin"), Math.max(1, ctx.config().getInt("DominionMatchSeconds") / 60))).append("<br><br>");
        if (active(p)) {
            sb.append("<a action=\"").append(bp).append("leave\">").append(t(p, "arena.dominion.leave")).append("</a>");
        } else if (queued(p)) {
            final Queued q = queue.get(p.getObjectId());
            sb.append(queueStatus(p, q.side)).append("<br>");
            sb.append("<a action=\"").append(bp).append("start\">").append(t(p, "arena.dominion.start")).append("</a><br>");
            sb.append("<a action=\"").append(bp).append("leave\">").append(t(p, "arena.dominion.leave")).append("</a>");
        } else {
            sb.append("<a action=\"").append(bp).append("blue\">").append(t(p, "arena.dominion.go.blue")).append("</a><br>");
            sb.append("<a action=\"").append(bp).append("red\">").append(t(p, "arena.dominion.go.red")).append("</a><br>");
            sb.append("<a action=\"").append(bp).append("auto\">").append(t(p, "arena.dominion.go.auto")).append("</a><br>");
            sb.append("<a action=\"").append(bp).append("start\">").append(t(p, "arena.dominion.start")).append("</a>");
        }
        sb.append("</body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    /** Join the thinner side (Blue on a tie). */
    synchronized void joinAuto(Player p) {
        int blue = 0;
        int red = 0;
        for (Queued q : queue.values()) {
            if (q.side == DominionRules.Side.BLUE) {
                blue++;
            } else {
                red++;
            }
        }
        join(p, DominionRules.thinner(blue, red));
    }

    synchronized void join(Player p, DominionRules.Side side) {
        if (!ctx.config().getBoolean("DominionEnabled")) {
            p.sendMessage(t(p, "arena.dominion.off"));
            return;
        }
        if (queued(p)) {
            final Queued q = queue.get(p.getObjectId());
            p.sendMessage(queueStatus(p, q.side));
            return;
        }
        if (p.isSubClassActive()) {
            p.sendMessage(t(p, "arena.dominion.subclass", p.getName()));
            return;
        }
        int blue = 0;
        int red = 0;
        for (Queued q : queue.values()) {
            if (q.side == DominionRules.Side.BLUE) {
                blue++;
            } else {
                red++;
            }
        }
        final DominionRules.Verdict v = DominionRules.join(true, side, blue, red, teamSize(), ArenaLoadout.inLobby(p) && !p.isDead(), busy(p), false);
        // p is not in queue yet, so matesFromQueue() cannot name them — fall back to p.getName().
        refuse(p, v, DominionRules.problem(v, matesFromQueue(), p.getName()), "");
        if (v != DominionRules.Verdict.OK) {
            return;
        }
        queue.put(p.getObjectId(), new Queued(side, System.currentTimeMillis()));
        p.sendMessage(queueStatus(p, side));
        tryAutoStart();
    }

    /**
     * Start now: if the clicker is not queued yet, seat them on the thinner side first
     * (same as «Auto»), then launch. Already-queued players just kick off the match.
     */
    synchronized void start(Player p) {
        if (!queued(p)) {
            joinAuto(p);
            if (!queued(p)) {
                return;
            }
        }
        if (queue.isEmpty()) {
            return;
        }
        launchMatch(p);
    }

    private synchronized void tryAutoStart() {
        final int fill = ctx.config().getInt("DominionFillSeconds");
        if (fill <= 0) {
            return;
        }
        long oldest = Long.MAX_VALUE;
        for (Queued q : queue.values()) {
            oldest = Math.min(oldest, q.joinedAt);
        }
        if ((System.currentTimeMillis() - oldest) < (fill * 1000L)) {
            return;
        }
        final Player any = World.getPlayer(queue.keySet().iterator().next());
        if (any != null) {
            launchMatch(any);
        }
    }

    private List<DominionRules.Mate> matesFromQueue() {
        final List<DominionRules.Mate> out = new ArrayList<>();
        for (Map.Entry<Integer, Queued> e : queue.entrySet()) {
            final Player o = World.getPlayer(e.getKey());
            final String name = o == null ? "?" : o.getName();
            final Queued q = e.getValue();
            // Seated in this queue is expected — only other modes / active Dominion count as busy.
            out.add(new DominionRules.Mate(name, q.side, ArenaLoadout.inLobby(o) && (o != null) && !o.isDead(), busyOutsideQueue(o), o != null && o.isSubClassActive()));
        }
        return out;
    }

    private String queueStatus(Player p, DominionRules.Side mySide) {
        int blue = 0;
        int red = 0;
        long oldest = Long.MAX_VALUE;
        for (Queued q : queue.values()) {
            if (q.side == DominionRules.Side.BLUE) {
                blue++;
            } else {
                red++;
            }
            oldest = Math.min(oldest, q.joinedAt);
        }
        final int cap = teamSize();
        final int fillSec = ctx.config().getInt("DominionFillSeconds");
        final int wait = fillSec <= 0 ? 0 : Math.max(0, fillSec - (int) ((System.currentTimeMillis() - oldest) / 1000));
        final String team = mySide == DominionRules.Side.BLUE ? t(p, "arena.dominion.point.blue") : t(p, "arena.dominion.point.red");
        return t(p, "arena.dominion.queued", team, blue, red, cap, wait);
    }

    private void refuse(Player p, DominionRules.Verdict verdict, String who, String extra) {
        switch (verdict) {
            case OFF -> p.sendMessage(t(p, "arena.dominion.off"));
            case BUSY -> p.sendMessage(t(p, "arena.dominion.busy", who));
            case NOT_LOBBY -> p.sendMessage(t(p, "arena.dominion.notLobby", who));
            case FULL -> p.sendMessage(t(p, "arena.dominion.full"));
            case SUBCLASS -> p.sendMessage(t(p, "arena.dominion.subclass", who.isEmpty() ? p.getName() : who));
            default -> {
            }
        }
    }

    private synchronized void launchMatch(Player starter) {
        if (queue.isEmpty()) {
            return;
        }
        final List<DominionRules.Mate> mates = matesFromQueue();
        final DominionRules.Verdict v = DominionRules.start(ctx.config().getBoolean("DominionEnabled"), running(), ctx.config().getInt("DominionMaxMatches"), mates);
        if (v != DominionRules.Verdict.OK) {
            if (starter != null) {
                refuse(starter, v, DominionRules.problem(v, mates), "");
            }
            return;
        }
        final Map<Integer, Queued> seated = new LinkedHashMap<>(queue);
        queue.clear();
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(0);
        instance.setEjectTime(0);
        instance.setAllowSummon(true);
        final Match m = new Match(instance.getId());
        final int matchSec = ctx.config().getInt("DominionMatchSeconds");
        m.endsAt = System.currentTimeMillis() + (matchSec * 1000L);
        m.holdTickAt = System.currentTimeMillis() + (ctx.config().getInt("DominionHoldTickSeconds") * 1000L);
        m.nextMiniRbAt = System.currentTimeMillis() + (ctx.config().getInt("DominionMiniRbSeconds") * 1000L);
        m.lastCaptureTick = System.currentTimeMillis();
        all.add(m);
        try {
            spawnWorld(m);
        } catch (RuntimeException ex) {
            ctx.log().warn("dominion spawn failed: " + ex.getMessage());
            tearDown(m);
            if (starter != null) {
                starter.sendMessage(t(starter, "arena.dominion.fail"));
            }
            for (Map.Entry<Integer, Queued> entry : seated.entrySet()) {
                queue.put(entry.getKey(), entry.getValue());
            }
            return;
        }
        int blueSlot = 0;
        int redSlot = 0;
        for (Map.Entry<Integer, Queued> e : seated.entrySet()) {
            final Player o = World.getPlayer(e.getKey());
            if ((o == null) || !o.isOnline()) {
                continue;
            }
            final DominionRules.Side side = e.getValue().side;
            final int slot = side == DominionRules.Side.BLUE ? blueSlot++ : redSlot++;
            final Member mem = new Member(o, side, slot, false);
            m.members.add(mem);
            byPlayer.put(o.getObjectId(), m);
            try {
                enterBase(m, mem, o, true);
                adopt(mem, o);
            } catch (RuntimeException ex) {
                ctx.log().warn("dominion adopt failed: " + ex.getMessage());
                removeMember(m, mem, o, false);
            }
        }
        if (m.members.stream().noneMatch(x -> !x.bot)) {
            tearDown(m);
            return;
        }
        m.phase = Phase.STARTING;
        fillBots(m);
        m.phase = Phase.FIGHT;
        say(m, "arena.dominion.startMsg", ctx.config().getInt("DominionStartLevel"));
        ctx.log().info("dominion match in instance " + m.instanceId + " with " + m.members.size() + " fighters");
        ctx.metrics().counter("dominionMatches").inc();
    }

    private void spawnWorld(Match m) {
        final Instance instance = InstanceManager.getInstance().getInstance(m.instanceId);
        if (instance == null) {
            throw new IllegalStateException("dominion instance missing: " + m.instanceId);
        }
        openDoors(instance);
        final ArenaRules.Point a = ArenaRules.parsePoint(ctx.config().getString("DominionPointA"));
        final ArenaRules.Point b = ArenaRules.parsePoint(ctx.config().getString("DominionPointB"));
        final ArenaRules.Point c = ArenaRules.parsePoint(ctx.config().getString("DominionPointC"));
        m.altarA = spawnAltar(m, a, "A");
        m.altarB = spawnAltar(m, b, "B");
        m.altarC = spawnAltar(m, c, "C");
        spawnBaseShops(m, true);
        spawnBaseShops(m, false);
        refreshFlanks(m);
    }

    private List<Integer> doorIds() {
        final List<Integer> ids = new ArrayList<>();
        for (String raw : ctx.config().getList("DominionDoors")) {
            if (!raw.isBlank()) {
                ids.add(Integer.parseInt(raw.trim()));
            }
        }
        if (ids.isEmpty()) {
            throw new IllegalStateException("DominionDoors is empty");
        }
        return ids;
    }

    /**
     * Copy Aden Coliseum gates into the dynamic instance and open them. Without DoorInfo /
     * DoorStatusUpdate(open) the Interlude client draws stock gates closed and blocks movement
     * from the team bases into the pit and outer flanks. Destroyed with the instance.
     */
    private void openDoors(Instance instance) {
        final List<Integer> ids = doorIds();
        for (int id : ids) {
            if (DoorData.getInstance().getDoorTemplate(id) == null) {
                throw new IllegalStateException("dominion door template missing: " + id);
            }
            final StatSet set = new StatSet();
            set.set("DoorId", id);
            instance.addDoor(set);
        }
        instance.spawnDoors();
        if (instance.getDoors().size() != ids.size()) {
            throw new IllegalStateException("spawned " + instance.getDoors().size() + " dominion doors, expected " + ids.size());
        }
        for (Door door : instance.getDoors()) {
            door.openMe();
            door.setIsAttackableDoor(false);
        }
    }

    private Npc spawnAltar(Match m, ArenaRules.Point at, String label) {
        final int z = GeoEngine.getInstance().getHeight(at.x(), at.y(), at.z());
        final Npc n = Quest.addSpawn(ALTAR_NPC_ID, at.x(), at.y(), z, at.heading(), false, 0, false, m.instanceId);
        if (n == null) {
            throw new IllegalStateException("altar " + label + " did not spawn");
        }
        n.setRandomWalking(false);
        setAltarTitle(m, n, DominionCapture.Owner.NEUTRAL);
        return n;
    }

    private void setAltarTitle(Match match, Npc altar, DominionCapture.Owner owner) {
        if (altar == null) {
            return;
        }
        final String key = "arena.dominion.point." + DominionCapture.ownerKey(owner);
        final Player p = firstReal(match);
        altar.setTitle(p != null ? t(p, key) : ctx.i18n().get("ru", key));
    }

    private void spawnBaseShops(Match m, boolean blue) {
        final ArenaRules.Point base = ArenaRules.parsePoint(ctx.config().getString(blue ? "DominionBaseBlue" : "DominionBaseRed"));
        final int step = 60;
        final int[] ids = { ArenaDefense.MERCHANT_NPC_ID, ArenaDefense.MASTER_NPC_ID };
        for (int i = 0; i < ids.length; i++) {
            final Npc n = Quest.addSpawn(ids[i], base.x() + (i * step), base.y(), base.z(), base.heading(), false, 0, false, m.instanceId);
            if (n != null) {
                n.setRandomWalking(false);
                m.shops.add(n);
            }
        }
    }

    // ==================== Tick ====================

    synchronized void tick() {
        final long now = System.currentTimeMillis();
        if (!queue.isEmpty()) {
            tryAutoStart();
        }
        for (Match m : new ArrayList<>(all)) {
            if (m.phase == Phase.END) {
                continue;
            }
            stepCapture(m, now);
            if (now >= m.holdTickAt) {
                holdTick(m);
                m.holdTickAt = now + (ctx.config().getInt("DominionHoldTickSeconds") * 1000L);
            }
            if (now >= m.nextMiniRbAt) {
                spawnMiniRb(m);
                m.nextMiniRbAt = now + (ctx.config().getInt("DominionMiniRbSeconds") * 1000L);
            }
            if (now >= m.endsAt) {
                finish(m, true);
                continue;
            }
            refreshFlanks(m);
            for (Member mem : m.members) {
                final Player p = World.getPlayer(mem.id);
                if (p != null) {
                    pull(p);
                    if (p.isDead() && (mem.reviveAt != 0) && (now >= mem.reviveAt)) {
                        raise(m, mem, p);
                    }
                }
            }
            final DominionRules.Winner w = DominionRules.winner(m.blueScore, m.redScore, ctx.config().getInt("DominionScoreToWin"), false);
            if (w != DominionRules.Winner.NONE) {
                finish(m, false);
                continue;
            }
            markBots(m);
        }
    }

    private void stepCapture(Match m, long now) {
        final long dt = Math.max(0, now - m.lastCaptureTick);
        m.lastCaptureTick = now;
        final int radius = ctx.config().getInt("DominionCaptureRadius");
        final int capSec = ctx.config().getInt("DominionCaptureSeconds");
        final ArenaRules.Point pa = ArenaRules.parsePoint(ctx.config().getString("DominionPointA"));
        final ArenaRules.Point pb = ArenaRules.parsePoint(ctx.config().getString("DominionPointB"));
        final ArenaRules.Point pc = ArenaRules.parsePoint(ctx.config().getString("DominionPointC"));
        capturePoint(m, m.pointA, pa, radius, capSec, dt);
        capturePoint(m, m.pointB, pb, radius, capSec, dt);
        capturePoint(m, m.pointC, pc, radius, capSec, dt);
        setAltarTitle(m, m.altarA, m.pointA.owner);
        setAltarTitle(m, m.altarB, m.pointB.owner);
        setAltarTitle(m, m.altarC, m.pointC.owner);
    }

    private void capturePoint(Match m, DominionCapture.Point pt, ArenaRules.Point at, int radius, int capSec, long dtMs) {
        int blue = 0;
        int red = 0;
        for (Member mem : m.members) {
            final Player p = World.getPlayer(mem.id);
            if ((p == null) || !p.isOnline() || p.isDead() || (p.getInstanceId() != m.instanceId)) {
                continue;
            }
            if (!DominionCapture.inRadius(p.getX(), p.getY(), at.x(), at.y(), radius)) {
                continue;
            }
            if (mem.side == DominionRules.Side.BLUE) {
                blue++;
            } else {
                red++;
            }
        }
        final DominionCapture.Owner adv = DominionCapture.advantage(blue, red);
        if (DominionCapture.tick(pt, adv, dtMs, capSec)) {
            say(m, "arena.dominion.capture", DominionCapture.ownerKey(pt.owner), pt.id.name());
        }
    }

    private void holdTick(Match m) {
        final int base = ctx.config().getInt("DominionHoldScore");
        final int mul = ctx.config().getInt("DominionPointBScoreMul");
        final long adenaBase = ctx.config().getInt("DominionHoldAdena");
        addHold(m, m.pointA, base, mul, adenaBase);
        addHold(m, m.pointB, base, mul, adenaBase);
        addHold(m, m.pointC, base, mul, adenaBase);
    }

    private void addHold(Match m, DominionCapture.Point pt, int baseScore, int centerMul, long baseAdena) {
        if (pt.owner == DominionCapture.Owner.NEUTRAL) {
            return;
        }
        final int score = DominionCapture.holdScore(pt, baseScore, centerMul);
        if (score > 0) {
            if (pt.owner == DominionCapture.Owner.BLUE) {
                m.blueScore += score;
            } else {
                m.redScore += score;
            }
        }
        final long adena = DominionCapture.holdAdena(pt, baseAdena, centerMul);
        if (adena > 0) {
            for (Member mem : m.members) {
                if (((pt.owner == DominionCapture.Owner.BLUE) && (mem.side != DominionRules.Side.BLUE)) || ((pt.owner == DominionCapture.Owner.RED) && (mem.side != DominionRules.Side.RED))) {
                    continue;
                }
                final Player p = World.getPlayer(mem.id);
                if ((p != null) && !p.isDead() && (p.getInstanceId() == m.instanceId) && !mem.bot) {
                    p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, adena), null, true);
                }
            }
        }
    }

    private void refreshFlanks(Match m) {
        final int want = ctx.config().getInt("DominionFlankCount");
        final int tier = DominionBots.mobTier(System.currentTimeMillis() - m.startedAt, ctx.config().getInt("DominionMatchSeconds"));
        final List<Integer> pack = flankPack(tier);
        if (pack.isEmpty()) {
            return;
        }
        trimDead(m.northMobs);
        trimDead(m.southMobs);
        final ArenaRules.Point north = ArenaRules.parsePoint(ctx.config().getString("DominionFlankNorth"));
        final ArenaRules.Point south = ArenaRules.parsePoint(ctx.config().getString("DominionFlankSouth"));
        while (m.northMobs.size() < want) {
            final Npc mob = spawnFlankMob(m, north, pack);
            if (mob != null) {
                m.northMobs.add(mob);
            } else {
                break;
            }
        }
        while (m.southMobs.size() < want) {
            final Npc mob = spawnFlankMob(m, south, pack);
            if (mob != null) {
                m.southMobs.add(mob);
            } else {
                break;
            }
        }
    }

    private List<Integer> flankPack(int tier) {
        final String key = "DominionFlankMobs" + Math.max(0, Math.min(4, tier));
        final List<Integer> out = new ArrayList<>();
        for (String s : ctx.config().getList(key)) {
            if (!s.isBlank()) {
                out.add(Integer.parseInt(s.trim()));
            }
        }
        return out;
    }

    private Npc spawnFlankMob(Match m, ArenaRules.Point at, List<Integer> pack) {
        final int npcId = pack.get(rnd.nextInt(pack.size()));
        final int spread = rnd.nextInt(120) - 60;
        final int z = GeoEngine.getInstance().getHeight(at.x(), at.y(), at.z());
        final Npc mob = Quest.addSpawn(npcId, at.x() + spread, at.y() + spread, z, at.heading(), false, 0, false, m.instanceId);
        if ((mob == null) || !mob.isAttackable()) {
            return null;
        }
        trackedMobs.add(mob.getObjectId());
        return mob;
    }

    private void spawnMiniRb(Match m) {
        if ((m.miniRb != null) && m.miniRb.isSpawned() && !m.miniRb.isDead()) {
            return;
        }
        final int tier = DominionBots.mobTier(System.currentTimeMillis() - m.startedAt, ctx.config().getInt("DominionMatchSeconds"));
        final List<Integer> list = miniRbList();
        if (list.isEmpty()) {
            return;
        }
        final int npcId = list.get(Math.min(tier, list.size() - 1));
        final ArenaRules.Point at = ArenaRules.parsePoint(ctx.config().getString("DominionPointB"));
        final Npc rb = Quest.addSpawn(npcId, at.x(), at.y(), at.z(), at.heading(), false, 0, false, m.instanceId);
        if ((rb == null) || !rb.isAttackable()) {
            return;
        }
        m.miniRb = rb;
        m.miniRbUp = true;
        trackedMobs.add(rb.getObjectId());
        say(m, "arena.dominion.minirb");
    }

    private List<Integer> miniRbList() {
        final List<Integer> out = new ArrayList<>();
        for (String s : ctx.config().getList("DominionMiniRbNpc")) {
            if (!s.isBlank()) {
                out.add(Integer.parseInt(s.trim()));
            }
        }
        return out;
    }

    // ==================== Combat / death ====================

    synchronized void onDeath(Player p, Creature killer) {
        final Match m = byPlayer.get(p.getObjectId());
        final Member mem = member(m, p.getObjectId());
        if ((m == null) || (mem == null) || (m.phase == Phase.END)) {
            return;
        }
        creditKill(m, killer, mem.side);
        final int seconds = ctx.config().getInt("DominionReviveSeconds");
        mem.reviveAt = System.currentTimeMillis() + (seconds * 1000L);
        final long exp = p.getExp();
        final long sp = p.getSp();
        final int penalty = p.getDeathPenaltyBuffLevel();
        final int id = p.getObjectId();
        ctx.scheduler().schedule("dominion-nodeath", Duration.ofMillis(200), () -> keepExp(id, exp, sp, penalty));
        if (!mem.bot) {
            p.sendMessage(t(p, "arena.dominion.dead", seconds));
        }
    }

    synchronized void onDeath(Player p) {
        onDeath(p, null);
    }

    private void creditKill(Match m, Creature killer, DominionRules.Side victimSide) {
        final Player kp = killer == null ? null : killer.asPlayer();
        if (kp == null) {
            return;
        }
        final Member km = member(m, kp.getObjectId());
        if ((km == null) || (km.side == victimSide)) {
            return;
        }
        final int score = ctx.config().getInt("DominionKillScore");
        final int adena = ctx.config().getInt("DominionKillAdena");
        if (km.side == DominionRules.Side.BLUE) {
            m.blueScore += score;
        } else {
            m.redScore += score;
        }
        if ((adena > 0) && !km.bot) {
            kp.addAdena(ItemProcessType.REWARD, adena, null, true);
        }
    }

    private void keepExp(int id, long exp, long sp, int penalty) {
        synchronized (this) {
            if (!byPlayer.containsKey(id)) {
                return;
            }
            final Player p = World.getPlayer(id);
            if ((p == null) || !p.isOnline()) {
                return;
            }
            if (p.getExp() < exp) {
                p.getStat().addExp(exp - p.getExp());
            }
            if (p.getSp() < sp) {
                p.getStat().setSp(sp);
            }
            if (p.getDeathPenaltyBuffLevel() != penalty) {
                setPenalty(p, penalty);
            }
            p.setExpBeforeDeath(0);
        }
    }

    synchronized void onWorldDeath(OnCreatureDeath event) {
        final Creature target = event == null ? null : event.getTarget();
        if ((target == null) || !target.isNpc()) {
            return;
        }
        final int oid = target.getObjectId();
        if (!trackedMobs.contains(oid) || !paidMobs.add(oid)) {
            return;
        }
        Match m = null;
        for (Match run : all) {
            if (run.instanceId == target.getInstanceId()) {
                m = run;
                break;
            }
        }
        if (m == null) {
            return;
        }
        final boolean mini = (m.miniRb != null) && (m.miniRb.getObjectId() == oid);
        if (mini) {
            m.miniRbUp = false;
            m.miniRb = null;
        }
        payMob(m, target.asNpc(), event.getAttacker(), mini);
    }

    private void payMob(Match m, Npc npc, Creature killer, boolean miniRb) {
        DominionRules.Side side = sideOf(killer);
        if (side == null) {
            side = DominionRules.Side.BLUE;
        }
        final List<Player> recipients = livingOnSide(m, side, false);
        if (recipients.isEmpty()) {
            return;
        }
        final int expRate = ctx.config().getInt("DominionExpRate");
        final int adenaRate = ctx.config().getInt("DominionAdenaRate");
        final long exp = miniRb ? DefenseProgress.reward(ctx.config().getInt("DominionMiniRbExp"), 100, recipients.size())
            : DefenseProgress.reward(Math.round(npc.getTemplate().getExp()), expRate, recipients.size());
        final long sp = miniRb ? 0 : DefenseProgress.reward(Math.round(npc.getTemplate().getSP()), expRate, recipients.size());
        for (Player p : recipients) {
            if ((exp > 0) || (sp > 0)) {
                p.addExpAndSp(exp, sp, false);
            }
            if (!miniRb) {
                final long adena = DefenseProgress.reward(templateAdena(npc), adenaRate, recipients.size());
                if (adena > 0) {
                    p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, adena), npc, true);
                }
            }
        }
        if (miniRb) {
            if (side == DominionRules.Side.BLUE) {
                m.blueScore += ctx.config().getInt("DominionMiniRbScore");
            } else {
                m.redScore += ctx.config().getInt("DominionMiniRbScore");
            }
            final long pool = ctx.config().getInt("DominionMiniRbAdena");
            if (pool > 0) {
                final long share = Math.max(1, pool / recipients.size());
                for (Player p : recipients) {
                    p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, share), npc, true);
                }
            }
            final Player banner = firstReal(m);
            final String sideName = side == DominionRules.Side.BLUE
                ? (banner == null ? "Blue" : t(banner, "arena.dominion.point.blue"))
                : (banner == null ? "Red" : t(banner, "arena.dominion.point.red"));
            say(m, "arena.dominion.minirb.kill", sideName, ctx.config().getInt("DominionMiniRbScore"));
        }
    }

    private static long templateAdena(Npc npc) {
        long sum = 0;
        final List<DropGroupHolder> groups = npc.getTemplate().getDropGroups();
        if (groups != null) {
            for (DropGroupHolder g : groups) {
                for (DropHolder d : g.getDropList()) {
                    if (d.getItemId() == Inventory.ADENA_ID) {
                        sum += (d.getMin() + (long) d.getMax()) / 2;
                    }
                }
            }
        }
        return sum;
    }

    boolean friendly(Creature attacker, Creature target) {
        if ((attacker == null) || (target == null)) {
            return false;
        }
        final Player ap = attacker.isPlayer() ? attacker.asPlayer() : (attacker.isSummon() ? attacker.asSummon().getOwner() : null);
        Player tp = target.isPlayer() ? target.asPlayer() : null;
        if ((tp == null) && target.isSummon()) {
            tp = target.asSummon().getOwner();
        }
        if ((ap == null) || (tp == null)) {
            return false;
        }
        final Member ma = member(byPlayer.get(ap.getObjectId()), ap.getObjectId());
        final Member mt = member(byPlayer.get(tp.getObjectId()), tp.getObjectId());
        return (ma != null) && (mt != null) && (ma.side == mt.side);
    }

    List<org.l2jmobius.gameserver.entity.item.holders.ItemHolder> swallow(Creature victim) {
        if ((victim == null) || !trackedMobs.contains(victim.getObjectId())) {
            return null;
        }
        return List.of();
    }

    boolean locked(Item item) {
        return (item != null) && lockedItems.contains(item.getObjectId());
    }

    boolean shopAllowed(Player p) {
        return shopOpen(p);
    }

    boolean shopOpen(Player p) {
        final Match m = p == null ? null : byPlayer.get(p.getObjectId());
        if ((m == null) || (m.phase == Phase.END) || p.isDead() || (p.getInstanceId() != m.instanceId)) {
            return false;
        }
        final Member mem = member(m, p.getObjectId());
        return (mem != null) && !mem.bot && (mem.saved != null);
    }

    synchronized void markBought(Player p, Item it) {
        final Member m = member(byPlayer.get(p.getObjectId()), p.getObjectId());
        if ((m == null) || (m.saved == null) || (it == null)) {
            return;
        }
        m.saved.issued.add(it.getObjectId());
        lockedItems.add(it.getObjectId());
    }

    // ==================== Leave / end ====================

    synchronized boolean leave(Player p) {
        if (queue.remove(p.getObjectId()) != null) {
            p.sendMessage(t(p, "arena.dominion.leave"));
            return true;
        }
        final Match m = byPlayer.get(p.getObjectId());
        if (m == null) {
            return false;
        }
        removeMember(m, member(m, p.getObjectId()), p, true);
        if (m.members.stream().noneMatch(x -> !x.bot && online(x.id))) {
            tearDown(m);
        }
        return true;
    }

    synchronized void onLogout(Player p) {
        queue.remove(p.getObjectId());
        final Match m = byPlayer.get(p.getObjectId());
        if (m == null) {
            return;
        }
        removeMember(m, member(m, p.getObjectId()), p, false);
        if (m.members.stream().noneMatch(x -> !x.bot && online(x.id))) {
            tearDown(m);
        }
    }

    synchronized void stopAll() {
        for (Match m : new ArrayList<>(all)) {
            tearDown(m);
        }
    }

    private void finish(Match m, boolean timeUp) {
        if (m.phase == Phase.END) {
            return;
        }
        m.phase = Phase.END;
        final DominionRules.Winner w = DominionRules.winner(m.blueScore, m.redScore, ctx.config().getInt("DominionScoreToWin"), timeUp);
        final String key = switch (w) {
            case BLUE -> "arena.dominion.win.blue";
            case RED -> "arena.dominion.win.red";
            case DRAW -> "arena.dominion.win.draw";
            default -> "arena.dominion.end";
        };
        final Player banner = firstReal(m);
        final String screenText = banner == null ? key : ctx.i18n().get(banner, key);
        screen(m, screenText, ExShowScreenMessage.TOP_CENTER, 8000);
        say(m, key);
        tearDown(m);
    }

    private void tearDown(Match m) {
        if (!all.remove(m)) {
            return;
        }
        for (Npc n : m.shops) {
            delete(n);
        }
        delete(m.altarA);
        delete(m.altarB);
        delete(m.altarC);
        delete(m.miniRb);
        for (Npc n : m.northMobs) {
            trackedMobs.remove(n.getObjectId());
            delete(n);
        }
        for (Npc n : m.southMobs) {
            trackedMobs.remove(n.getObjectId());
            delete(n);
        }
        m.phase = Phase.END;
        for (Member mem : new ArrayList<>(m.members)) {
            byPlayer.remove(mem.id, m);
            final Player p = World.getPlayer(mem.id);
            if (mem.bot) {
                releaseBot(mem, p);
            } else if ((p != null) && p.isOnline()) {
                if (p.isDead()) {
                    p.doRevive();
                }
                try {
                    revert(mem, p);
                } catch (RuntimeException e) {
                    ctx.log().warn("dominion revert: " + e.getMessage());
                }
                p.setTeam(Team.NONE);
                module.toLobby(p);
                p.sendMessage(t(p, "arena.dominion.end"));
            }
        }
        m.members.clear();
        InstanceManager.getInstance().destroyInstance(m.instanceId);
    }

    private static void delete(Npc n) {
        if ((n != null) && n.isSpawned()) {
            n.deleteMe();
        }
    }

    private static void trimDead(List<Npc> list) {
        list.removeIf(n -> (n == null) || !n.isSpawned() || n.isDead());
    }

    private boolean online(int id) {
        final Player p = World.getPlayer(id);
        return (p != null) && p.isOnline();
    }

    synchronized void pull(Player p) {
        final Match m = p == null ? null : byPlayer.get(p.getObjectId());
        if ((m == null) || !p.isOnline() || p.isTeleporting()) {
            return;
        }
        final DominionRules.Zone z = zone();
        final boolean inside = (p.getInstanceId() == m.instanceId) && z.contains(p.getX(), p.getY(), p.getZ());
        if (p.isDead()) {
            if (!inside) {
                final Member mem = member(m, p.getObjectId());
                enterBase(m, mem, p, false);
            }
            return;
        }
        if (inside) {
            return;
        }
        final Member mem = member(m, p.getObjectId());
        enterBase(m, mem, p, false);
        if (!mem.bot) {
            p.sendMessage(t(p, "arena.dominion.back"));
        }
    }

    // ==================== Bots ====================

    private void fillBots(Match m) {
        if (!ctx.config().getBoolean("DominionBots")) {
            return;
        }
        final BotSupply supply = matches.bots;
        if ((supply == null) || !ctx.config().getBoolean("BotsEnabled")) {
            return;
        }
        final int size = teamSize();
        int blueReal = 0;
        int redReal = 0;
        for (Member mem : m.members) {
            if (!mem.bot) {
                if (mem.side == DominionRules.Side.BLUE) {
                    blueReal++;
                } else {
                    redReal++;
                }
            }
        }
        final int blueSeated = blueReal;
        final int redSeated = redReal;
        final int blueBots = DominionRules.botSlots(size, blueSeated);
        final int redBots = DominionRules.botSlots(size, redSeated);
        final int total = blueBots + redBots;
        if (total <= 0) {
            return;
        }
        final List<Integer> dps = DominionBots.dpsPool(new HashSet<>(BotRules.pool(ctx.config().getString("BotClasses"), Loadouts.classes())));
        final List<Integer> blueClasses = DominionBots.lineup(blueBots, dps, rnd);
        final List<Integer> redClasses = DominionBots.lineup(redBots, dps, rnd);
        final List<Integer> allClasses = new ArrayList<>(blueClasses);
        allClasses.addAll(redClasses);
        m.botsFilling = true;
        final ArenaRules.Point blueBase = ArenaRules.parsePoint(ctx.config().getString("DominionBaseBlue"));
        supply.spawn(allClasses, blueBase.x(), blueBase.y(), blueBase.z(), ctx.config().getInt("DominionStartLevel"), bot -> {
        }, list -> {
            synchronized (ArenaDominion.this) {
                m.botsFilling = false;
                if (!all.contains(m) || (m.phase == Phase.END)) {
                    for (Player b : list) {
                        supply.despawn(b);
                    }
                    return;
                }
                int bi = 0;
                int ri = 0;
                for (Player b : list) {
                    DominionRules.Side side;
                    int slot;
                    if (bi < blueClasses.size()) {
                        side = DominionRules.Side.BLUE;
                        slot = blueSeated + bi;
                        bi++;
                    } else {
                        side = DominionRules.Side.RED;
                        slot = redSeated + ri;
                        ri++;
                    }
                    final Member mem = new Member(b, side, slot, true);
                    mem.goal = b.getPlayerClass().getId();
                    m.members.add(mem);
                    byPlayer.put(b.getObjectId(), m);
                    try {
                        enterBase(m, mem, b, true);
                        adopt(mem, b);
                    } catch (RuntimeException e) {
                        releaseBot(mem, b);
                    }
                }
            }
        });
    }

    private void markBots(Match m) {
        final BotSupply supply = matches.bots;
        if (supply == null) {
            return;
        }
        final Set<Integer> northIds = mobIds(m.northMobs);
        final Set<Integer> southIds = mobIds(m.southMobs);
        final Integer miniId = (m.miniRb != null) && m.miniRb.isSpawned() && !m.miniRb.isDead() ? m.miniRb.getObjectId() : null;
        for (Member mem : m.members) {
            if (!mem.bot) {
                continue;
            }
            final Player p = World.getPlayer(mem.id);
            if ((p == null) || !p.isOnline() || p.isDead()) {
                continue;
            }
            final DominionBots.Objective obj;
            if (mem.side == DominionRules.Side.BLUE) {
                obj = m.blueOrder == DominionBots.Order.AUTO
                    ? DominionBots.enemyAuto(m.blueScore, m.redScore, m.miniRbUp, m.pointA.owner, m.pointB.owner, m.pointC.owner, DominionRules.Side.BLUE)
                    : DominionBots.fromOrder(m.blueOrder, DominionRules.Side.BLUE, m.miniRbUp);
            } else {
                obj = m.redOrder == DominionBots.Order.AUTO
                    ? DominionBots.enemyAuto(m.redScore, m.blueScore, m.miniRbUp, m.pointA.owner, m.pointB.owner, m.pointC.owner, DominionRules.Side.RED)
                    : DominionBots.fromOrder(m.redOrder, DominionRules.Side.RED, m.miniRbUp);
            }
            steerObjective(m, p, obj);
            if (obj == DominionBots.Objective.FOLLOW) {
                final Player lead = teamLeader(m, mem.side);
                if (lead != null) {
                    nudgeNear(p, lead.getX(), lead.getY(), lead.getZ(), m.instanceId, 250);
                }
            }
            applyBotMark(supply, m, p, obj, northIds, southIds, miniId, enemyIds(m, mem.side));
        }
    }

    private void applyBotMark(BotSupply supply, Match m, Player p, DominionBots.Objective obj, Set<Integer> northIds, Set<Integer> southIds, Integer miniId, Set<Integer> enemies) {
        switch (obj) {
            case FARM_NORTH -> supply.markPve(p, m.instanceId, northIds, true);
            case FARM_SOUTH -> supply.markPve(p, m.instanceId, southIds, true);
            case MINI_RB -> {
                if (miniId != null) {
                    supply.markPve(p, m.instanceId, Set.of(miniId), true);
                } else {
                    supply.mark(p, m.instanceId, enemies, true);
                }
            }
            default -> supply.mark(p, m.instanceId, enemies, true);
        }
    }

    private void steerObjective(Match m, Player p, DominionBots.Objective obj) {
        final ArenaRules.Point at = switch (obj) {
            case POINT_A -> ArenaRules.parsePoint(ctx.config().getString("DominionPointA"));
            case POINT_B -> ArenaRules.parsePoint(ctx.config().getString("DominionPointB"));
            case POINT_C -> ArenaRules.parsePoint(ctx.config().getString("DominionPointC"));
            case FARM_NORTH -> ArenaRules.parsePoint(ctx.config().getString("DominionFlankNorth"));
            case FARM_SOUTH -> ArenaRules.parsePoint(ctx.config().getString("DominionFlankSouth"));
            case MINI_RB -> ArenaRules.parsePoint(ctx.config().getString("DominionPointB"));
            default -> null;
        };
        if (at != null) {
            nudgeNear(p, at.x(), at.y(), at.z(), m.instanceId, 600);
        }
    }

    private static void nudgeNear(Player p, int x, int y, int z, int instanceId, int maxDist) {
        if ((p == null) || p.isDead() || p.isCastingNow()) {
            return;
        }
        final long dx = (long) p.getX() - x;
        final long dy = (long) p.getY() - y;
        if ((dx * dx + dy * dy) > (long) maxDist * maxDist) {
            final int spread = ThreadLocalRandom.current().nextInt(40) - 20;
            p.teleToLocation(x + spread, y + spread, z, p.getHeading(), instanceId);
        }
    }

    private Set<Integer> enemyIds(Match m, DominionRules.Side mine) {
        final Set<Integer> out = new HashSet<>();
        for (Member mem : m.members) {
            if (mem.side == mine) {
                continue;
            }
            final Player o = World.getPlayer(mem.id);
            if ((o != null) && o.isOnline() && !o.isDead() && (o.getInstanceId() == m.instanceId)) {
                out.add(o.getObjectId());
            }
        }
        return out;
    }

    private static Set<Integer> mobIds(List<Npc> mobs) {
        final Set<Integer> out = new HashSet<>();
        for (Npc n : mobs) {
            if ((n != null) && n.isSpawned() && !n.isDead()) {
                out.add(n.getObjectId());
            }
        }
        return out;
    }

    private Player firstReal(Match m) {
        for (Member mem : m.members) {
            if (mem.bot) {
                continue;
            }
            final Player p = World.getPlayer(mem.id);
            if (p != null) {
                return p;
            }
        }
        return null;
    }

    private Player teamLeader(Match m, DominionRules.Side side) {
        for (Member mem : m.members) {
            if (mem.bot || (mem.side != side)) {
                continue;
            }
            final Player p = World.getPlayer(mem.id);
            if ((p != null) && !p.isDead()) {
                return p;
            }
        }
        return null;
    }

    private void releaseBot(Member m, Player p) {
        if (p != null) {
            if (p.isDead()) {
                p.doRevive();
            }
            try {
                revert(m, p);
            } catch (RuntimeException ignored) {
            }
            p.setTeam(Team.NONE);
        }
        final BotSupply supply = matches.bots;
        if ((supply == null) || (p == null)) {
            return;
        }
        supply.unmark(p.getObjectId());
        supply.despawn(p);
    }

    // ==================== Movement / gear ====================

    private void enterBase(Match m, Member mem, Player p, boolean revive) {
        if (revive && p.isDead()) {
            p.doRevive();
        }
        final ArenaRules.Point base = ArenaRules.parsePoint(ctx.config().getString(mem.side == DominionRules.Side.BLUE ? "DominionBaseBlue" : "DominionBaseRed"));
        final int step = 45;
        p.teleToLocation(base.x(), base.y() + (mem.slot * step), base.z(), base.heading(), m.instanceId);
        p.setTeam(mem.side == DominionRules.Side.BLUE ? Team.BLUE : Team.RED);
        ArenaLoadout.restore(p);
    }

    private void raise(Match m, Member mem, Player p) {
        if (p.isDead()) {
            p.doRevive();
        }
        mem.reviveAt = 0;
        enterBase(m, mem, p, false);
        if (!mem.bot) {
            p.sendMessage(t(p, "arena.dominion.up"));
        }
    }

    private void removeMember(Match m, Member mem, Player p, boolean lobby) {
        if ((mem == null) || (p == null)) {
            return;
        }
        byPlayer.remove(p.getObjectId());
        m.members.remove(mem);
        if (mem.bot) {
            releaseBot(mem, p);
        } else {
            if (p.isDead()) {
                p.doRevive();
            }
            try {
                revert(mem, p);
            } catch (RuntimeException e) {
                ctx.log().warn("dominion revert: " + e.getMessage());
            }
            p.setTeam(Team.NONE);
            if (lobby && p.isOnline()) {
                module.toLobby(p);
                p.sendMessage(t(p, "arena.dominion.end"));
            }
        }
        say(m, "arena.dominion.left", p.getName());
    }

    // ==================== Adopt / revert (Defense-style) ====================

    private void adopt(Member m, Player p) {
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        final int[] hennas = new int[3];
        for (int slot = 1; slot <= 3; slot++) {
            final Henna h = p.getHenna(slot);
            hennas[slot - 1] = h == null ? 0 : h.getDyeId();
        }
        final DefenseProgress.Snap snap = new DefenseProgress.Snap(p.getLevel(), p.getPlayerClass().getId(), p.getBaseClass(), p.getExp(), p.getSp(), p.getAdena(), p.getDeathPenaltyBuffLevel());
        final Saved saved = new Saved(snap, hennas);
        for (Shortcut sc : new ArrayList<>(p.getAllShortcuts())) {
            saved.shortcuts.add(new int[] { sc.getSlot(), sc.getPage(), sc.getType().ordinal(), sc.getId(), sc.getLevel() });
        }
        for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++) {
            final Item it = p.getInventory().getPaperdollItem(slot);
            if (it != null) {
                saved.paper[slot] = it.getObjectId();
                lockedItems.add(it.getObjectId());
            }
        }
        for (int i = 0; i < saved.crystals.length; i++) {
            saved.crystals[i] = countItem(p, 1458 + i);
        }
        for (Item it : new ArrayList<>(p.getInventory().getItems())) {
            if (it.isEquipable()) {
                saved.enchants.add(new int[] { it.getObjectId(), it.getEnchantLevel() });
            }
        }
        m.saved = saved;
        for (int slot = Inventory.PAPERDOLL_TOTALSLOTS - 1; slot >= 0; slot--) {
            if (p.getInventory().getPaperdollItem(slot) != null) {
                p.getInventory().unEquipItemInSlot(slot);
            }
        }
        final int[] dyeBefore = dyeCounts(p, hennas);
        final int root = p.getPlayerClass().getRootClass().getId();
        final PlayerClass old = p.getPlayerClass();
        final int start = ctx.config().getInt("DominionStartLevel");
        p.getStat().setLevel((byte) start);
        p.getStat().setExp(ExperienceData.getInstance().getExpForLevel(start));
        p.getStat().setSp(0);
        p.setPlayerClass(root);
        p.setBaseClass(root);
        ArenaLoadout.relearn(p, old);
        p.checkPlayerSkills();
        trimDyes(p, hennas, dyeBefore);
        setPenalty(p, 0);
        if (!m.bot) {
            stashToDb(p, saved);
            clearInventory(p);
        }
        setAdena(p, ctx.config().getInt("DominionStartAdena"));
        giveStarterKit(p, saved, DefenseProgress.mage(root));
        if (m.bot) {
            p.removeStatsOwner(BOT_WEIGHT_OWNER);
            p.addStatFunc(new FuncMul(Stat.WEIGHT_LIMIT, 0x50, BOT_WEIGHT_OWNER, 10.0, null));
            p.refreshOverloaded();
        }
        ArenaLoadout.restore(p);
        p.refreshExpertisePenalty();
        p.refreshOverloaded();
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
    }

    private void giveStarterKit(Player p, Saved saved, boolean mage) {
        for (int id : DefenseProgress.kit(p.getPlayerClass().getRootClass().getId())) {
            give(p, saved, id, 1, true);
        }
        final int shots = Math.max(100, ctx.config().getInt("DominionShotCount"));
        final int shotId = mage ? DefenseProgress.SPIRITSHOT_D : DefenseProgress.SOULSHOT_D;
        give(p, saved, shotId, shots, false);
        give(p, saved, 1539, 30, false);
        give(p, saved, 728, 30, false);
        if (!p.getAutoSoulShot().contains(shotId)) {
            p.addAutoSoulShot(shotId);
            p.sendPacket(new ExAutoSoulShot(shotId, 1));
        }
        p.rechargeShots(true, true);
    }

    private void stashToDb(Player p, Saved saved) {
        final String tbl = ctx.db().table("dominion_stash");
        try {
            ctx.db().update(
                "INSERT INTO " + tbl + " (char_id, level, class_id, base_class, exp, sp, adena, death_penalty, hennas, shortcuts, items, saved_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?) "
                    + "ON DUPLICATE KEY UPDATE level=VALUES(level), class_id=VALUES(class_id), base_class=VALUES(base_class), exp=VALUES(exp), sp=VALUES(sp), adena=VALUES(adena), "
                    + "death_penalty=VALUES(death_penalty), hennas=VALUES(hennas), shortcuts=VALUES(shortcuts), items=VALUES(items), saved_at=VALUES(saved_at)",
                p.getObjectId(), saved.snap.level(), saved.snap.classId(), saved.snap.baseClass(), saved.snap.exp(), saved.snap.sp(), saved.snap.adena(), saved.snap.deathPenalty(),
                hennasCsv(saved.hennas), shortcutsCsv(saved), itemsCsv(p, saved), System.currentTimeMillis());
        } catch (SQLException e) {
            throw new IllegalStateException("dominion stash save failed: " + e.getMessage(), e);
        }
    }

    synchronized void recoverOnLogin(Player p) {
        if ((p == null) || active(p)) {
            return;
        }
        if (restoreFromStash(p)) {
            module.toLobby(p);
            p.sendMessage(t(p, "arena.dominion.end"));
        }
    }

    private boolean restoreFromStash(Player p) {
        final String tbl = ctx.db().table("dominion_stash");
        final Optional<StashRow> found;
        try {
            found = ctx.db().queryOne(
                "SELECT level, class_id, base_class, exp, sp, adena, death_penalty, hennas, shortcuts, items FROM " + tbl + " WHERE char_id = ?",
                rs -> new StashRow(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getLong(4), rs.getInt(5), rs.getLong(6), rs.getInt(7), rs.getString(8), rs.getString(9), rs.getString(10)),
                p.getObjectId());
        } catch (SQLException e) {
            return false;
        }
        if (found.isEmpty()) {
            return false;
        }
        applyStashRow(p, found.get());
        try {
            ctx.db().update("DELETE FROM " + tbl + " WHERE char_id = ?", p.getObjectId());
        } catch (SQLException ignored) {
        }
        return true;
    }

    private record StashRow(int level, int classId, int baseClass, long exp, int sp, long adena, int deathPenalty, String hennas, String shortcuts, String items) {
    }

    private void revert(Member m, Player p) {
        final Saved saved = m.saved;
        m.saved = null;
        if (saved != null) {
            for (int id : saved.issued) {
                lockedItems.remove(id);
            }
            for (int id : saved.paper) {
                lockedItems.remove(id);
            }
        }
        if (!m.bot && restoreFromStash(p)) {
            return;
        }
        if (saved == null) {
            return;
        }
        clearRunItems(p, saved);
        restoreSnap(p, saved.snap);
        restoreHennasShortcuts(p, saved);
        p.removeStatsOwner(BOT_WEIGHT_OWNER);
        p.refreshExpertisePenalty();
        p.refreshOverloaded();
        ArenaLoadout.restore(p);
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
        p.storeMe();
    }

    private void applyStashRow(Player p, StashRow row) {
        clearInventory(p);
        final PlayerClass runClass = p.getPlayerClass();
        p.setPlayerClass(row.classId());
        p.setBaseClass(row.baseClass());
        ArenaLoadout.relearn(p, runClass);
        p.getStat().setLevel((byte) row.level());
        p.getStat().setExp(row.exp());
        p.getStat().setSp(row.sp());
        p.checkPlayerSkills();
        setPenalty(p, row.deathPenalty());
        setAdena(p, row.adena());
        restoreItemsFromCsv(p, row.items());
        restoreHennasFromCsv(p, row.hennas());
        restoreShortcutsFromCsv(p, row.shortcuts());
    }

    // ==================== NPC / shop / board ====================

    synchronized void shop(Npc npc, Player p, String command) {
        final Match m = byPlayer.get(p.getObjectId());
        if ((m == null) || (p.getInstanceId() != m.instanceId) || (npc == null)) {
            return;
        }
        if (p.isDead()) {
            p.sendMessage(t(p, "arena.defense.shop.dead"));
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String what = a.length > 1 ? a[1] : "main";
        if (npc.getId() == ArenaDefense.MERCHANT_NPC_ID) {
            if (gmShop != null) {
                gmShop.handleDefense(p, ArenaShop.PAID);
            }
            return;
        }
        if ((npc.getId() == ArenaDefense.MASTER_NPC_ID) && what.startsWith("buff")) {
            buffMaster(npc, p, a.length > 2 ? a[2] : "WARRIOR");
        } else if (npc.getId() == ArenaDefense.MASTER_NPC_ID) {
            masterPage(npc, p);
        }
    }

    private void masterPage(Npc npc, Player p) {
        final StringBuilder sb = new StringBuilder("<html><body><center><font color=\"LEVEL\">").append(t(p, "arena.defense.master")).append("</font></center><br>");
        final String bp = "bypass -h npc_" + npc.getObjectId() + "_dominion buff ";
        sb.append("<a action=\"").append(bp).append("WARRIOR\">").append(t(p, "arena.defense.shop.warrior")).append("</a><br>");
        sb.append("<a action=\"").append(bp).append("DAGGER_ARCHER\">").append(t(p, "arena.defense.shop.archer")).append("</a><br>");
        sb.append("<a action=\"").append(bp).append("MAGE\">").append(t(p, "arena.defense.shop.mage")).append("</a><br>");
        sb.append("</body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    private void buffMaster(Npc npc, Player p, String profileName) {
        final Loadouts.Profile pr;
        try {
            pr = Loadouts.Profile.valueOf(profileName);
        } catch (IllegalArgumentException e) {
            return;
        }
        final int seconds = ArenaBuffs.seconds(ctx.config().has("DominionBuffSeconds") ? ctx.config().getInt("DominionBuffSeconds") : ctx.config().getInt("DefenseBuffSeconds"));
        for (int[] b : Loadouts.buffs(pr)) {
            final Skill s = SkillData.getInstance().getSkill(b[0], b[1]);
            if (s != null) {
                s.applyEffects(npc, p, false, seconds);
            }
        }
        p.sendMessage(t(p, "arena.defense.shop.buff"));
    }

    synchronized void bbs(Player p, String command) {
        if ((p == null) || !p.isOnline()) {
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String act = a.length > 1 ? a[1] : "main";
        final Match m = byPlayer.get(p.getObjectId());
        if (m == null) {
            CommunityBoardHandler.separateAndSend("<html><body><br><center><font color=\"LEVEL\">Dominion</font><br>" + t(p, "arena.dominion.end") + "</center></body></html>", p);
            return;
        }
        if (act.startsWith("order")) {
            final String name = a.length > 2 ? a[2].toUpperCase() : "AUTO";
            try {
                final DominionBots.Order order = DominionBots.Order.valueOf(name);
                final Member mem = member(m, p.getObjectId());
                if ((mem != null) && !mem.bot) {
                    if (mem.side == DominionRules.Side.BLUE) {
                        m.blueOrder = order;
                    } else {
                        m.redOrder = order;
                    }
                    p.sendMessage(t(p, "arena.dominion.order.set", name));
                }
            } catch (IllegalArgumentException ignored) {
            }
        } else if ("shop".equals(act)) {
            if (gmShop != null) {
                gmShop.handleDefense(p, ArenaShop.PAID);
            }
        } else if ("leave".equals(act)) {
            leave(p);
            CommunityBoardHandler.separateAndSend("<html><body><br><center>" + t(p, "arena.dominion.end") + "</center></body></html>", p);
            return;
        }
        showBbs(p, m);
    }

    private void showBbs(Player p, Match m) {
        final Member mem = member(m, p.getObjectId());
        final int secLeft = (int) Math.max(0, (m.endsAt - System.currentTimeMillis()) / 1000);
        final String order = (mem != null && mem.side == DominionRules.Side.RED) ? m.redOrder.name() : m.blueOrder.name();
        final StringBuilder sb = new StringBuilder(2048);
        sb.append("<html><body><br><center><table width=610 bgcolor=000000 cellpadding=6><tr><td align=center><font color=\"LEVEL\">").append(t(p, "arena.dominion.title")).append("</font></td></tr></table><br>");
        sb.append("<table width=610 bgcolor=000000 cellpadding=4>");
        sb.append("<tr><td><font color=\"6699FF\">Blue</font></td><td><font color=\"LEVEL\">").append(m.blueScore).append("</font></td>");
        sb.append("<td><font color=\"FF6666\">Red</font></td><td><font color=\"LEVEL\">").append(m.redScore).append("</font></td></tr>");
        sb.append("<tr><td>A</td><td>").append(DominionCapture.ownerKey(m.pointA.owner)).append("</td><td>B</td><td>").append(DominionCapture.ownerKey(m.pointB.owner)).append("</td></tr>");
        sb.append("<tr><td colspan=4>").append(t(p, "arena.dominion.bbs.timer", secLeft)).append("</td></tr>");
        sb.append("<tr><td colspan=4>").append(t(p, "arena.dominion.bbs.points", DominionCapture.ownerKey(m.pointA.owner), DominionCapture.ownerKey(m.pointB.owner), DominionCapture.ownerKey(m.pointC.owner))).append("</td></tr>");
        sb.append("<tr><td colspan=4>").append(t(p, "arena.dominion.order.set", order)).append("</td></tr>");
        sb.append("</table><br><table width=610>");
        for (DominionBots.Order o : DominionBots.Order.values()) {
            if (o == DominionBots.Order.AUTO) {
                continue;
            }
            sb.append("<tr><td><button value=\"").append(o.name()).append("\" action=\"bypass _bbsdominion order ").append(o.name()).append("\" width=120 height=21 back=\"bigbutton_over\" fore=\"bigbutton\"></td></tr>");
        }
        sb.append("<tr><td><button value=\"Shop\" action=\"bypass _bbsdominion shop\" width=120 height=21 back=\"bigbutton_over\" fore=\"bigbutton\"></td></tr>");
        sb.append("<tr><td><button value=\"Leave\" action=\"bypass _bbsdominion leave\" width=120 height=21 back=\"bigbutton_over\" fore=\"bigbutton\"></td></tr>");
        sb.append("</table></center></body></html>");
        CommunityBoardHandler.separateAndSend(sb.toString(), p);
    }

  // Continued helpers below

    private static Member member(Match m, int id) {
        if (m == null) {
            return null;
        }
        for (Member mem : m.members) {
            if (mem.id == id) {
                return mem;
            }
        }
        return null;
    }

    private DominionRules.Side sideOf(Creature c) {
        if (c == null) {
            return null;
        }
        Player p = c.isPlayer() ? c.asPlayer() : null;
        if ((p == null) && c.isSummon()) {
            p = c.asSummon().getOwner();
        }
        if (p == null) {
            return null;
        }
        final Member m = member(byPlayer.get(p.getObjectId()), p.getObjectId());
        return m == null ? null : m.side;
    }

    private List<Player> livingOnSide(Match m, DominionRules.Side side, boolean includeBots) {
        final List<Player> out = new ArrayList<>();
        for (Member mem : m.members) {
            if (mem.side != side) {
                continue;
            }
            if (!includeBots && mem.bot) {
                continue;
            }
            final Player p = World.getPlayer(mem.id);
            if ((p != null) && !p.isDead() && (p.getInstanceId() == m.instanceId)) {
                out.add(p);
            }
        }
        return out;
    }

    private void say(Match m, String key, Object... args) {
        for (Member mem : m.members) {
            if (mem.bot) {
                continue;
            }
            final Player p = World.getPlayer(mem.id);
            if ((p != null) && p.isOnline()) {
                p.sendMessage(ctx.i18n().get(p, key, args));
            }
        }
    }

    private void screen(Match m, String text, int pos, int time) {
        final ExShowScreenMessage msg = new ExShowScreenMessage(text, pos, time);
        for (Member mem : m.members) {
            if (mem.bot) {
                continue;
            }
            final Player p = World.getPlayer(mem.id);
            if ((p != null) && p.isOnline()) {
                p.sendPacket(msg);
            }
        }
    }

    private void give(Player p, Saved saved, int itemId, int count, boolean equip) {
        final Item it = p.addItem(ItemProcessType.REWARD, itemId, count, null, false);
        if (it == null) {
            return;
        }
        saved.issued.add(it.getObjectId());
        lockedItems.add(it.getObjectId());
        if (equip && it.isEquipable() && !it.isEquipped()) {
            p.useEquippableItem(it, true);
        }
    }

    private static void clearInventory(Player p) {
        for (int id : new ArrayList<>(p.getAutoSoulShot())) {
            p.removeAutoSoulShot(id);
            p.sendPacket(new ExAutoSoulShot(id, 0));
        }
        for (int slot = Inventory.PAPERDOLL_TOTALSLOTS - 1; slot >= 0; slot--) {
            if (p.getInventory().getPaperdollItem(slot) != null) {
                p.getInventory().unEquipItemInSlot(slot);
            }
        }
        for (Item it : new ArrayList<>(p.getInventory().getItems())) {
            if (it != null) {
                p.destroyItem(ItemProcessType.DESTROY, it, null, false);
            }
        }
    }

    private void clearRunItems(Player p, Saved saved) {
        for (int id : new ArrayList<>(saved.issued)) {
            lockedItems.remove(id);
            final Item it = p.getInventory().getItemByObjectId(id);
            if (it == null) {
                continue;
            }
            if (it.isEquipped()) {
                p.getInventory().unEquipItemInSlot(it.getLocationSlot());
            }
            p.destroyItem(ItemProcessType.DESTROY, it, null, false);
        }
        saved.issued.clear();
    }

    private void restoreSnap(Player p, DefenseProgress.Snap snap) {
        final PlayerClass runClass = p.getPlayerClass();
        p.setPlayerClass(snap.classId());
        p.setBaseClass(snap.baseClass());
        ArenaLoadout.relearn(p, runClass);
        p.getStat().setLevel((byte) snap.level());
        p.getStat().setExp(snap.exp());
        p.getStat().setSp(snap.sp());
        p.checkPlayerSkills();
        setPenalty(p, snap.deathPenalty());
        setAdena(p, snap.adena());
    }

    private static void setAdena(Player p, long want) {
        final int have = p.getAdena();
        final int next = (int) Math.max(0, Math.min(Integer.MAX_VALUE, want));
        if (have > next) {
            p.reduceAdena(ItemProcessType.FEE, have - next, null, false);
        } else if (next > have) {
            p.addAdena(ItemProcessType.REWARD, next - have, null, false);
        }
    }

    private static void setPenalty(Player p, int level) {
        final int cur = p.getDeathPenaltyBuffLevel();
        if (cur > 0) {
            final Skill skill = SkillData.getInstance().getSkill(5076, cur);
            if (skill != null) {
                p.removeSkill(skill, false);
            }
        }
        p.setDeathPenaltyBuffLevel(Math.max(0, level));
        if (level > 0) {
            final Skill skill = SkillData.getInstance().getSkill(5076, level);
            if (skill != null) {
                p.addSkill(skill, false);
            }
        }
        p.sendPacket(new EtcStatusUpdate(p));
    }

    private static int countItem(Player p, int itemId) {
        if (itemId <= 0) {
            return 0;
        }
        final Item it = p.getInventory().getItemByItemId(itemId);
        return it == null ? 0 : (int) Math.min(Integer.MAX_VALUE, it.getCount());
    }

    private static int[] dyeCounts(Player p, int[] hennas) {
        final int[] counts = new int[hennas.length];
        for (int i = 0; i < hennas.length; i++) {
            if (hennas[i] != 0) {
                final Henna henna = HennaData.getInstance().getHenna(hennas[i]);
                if (henna != null) {
                    counts[i] = countItem(p, henna.getDyeItemId());
                }
            }
        }
        return counts;
    }

    private static void trimDyes(Player p, int[] hennas, int[] before) {
        for (int i = 0; i < hennas.length; i++) {
            if (hennas[i] == 0) {
                continue;
            }
            final Henna henna = HennaData.getInstance().getHenna(hennas[i]);
            if (henna == null) {
                continue;
            }
            final int extra = countItem(p, henna.getDyeItemId()) - before[i];
            if (extra > 0) {
                p.destroyItemByItemId(ItemProcessType.DESTROY, henna.getDyeItemId(), extra, null, false);
            }
        }
    }

    private static String hennasCsv(int[] hennas) {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hennas.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(hennas[i]);
        }
        return sb.toString();
    }

    private static String shortcutsCsv(Saved saved) {
        final StringBuilder sb = new StringBuilder();
        for (int[] sc : saved.shortcuts) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(sc[0]).append(',').append(sc[1]).append(',').append(sc[2]).append(',').append(sc[3]).append(',').append(sc[4]);
        }
        return sb.toString();
    }

    private String itemsCsv(Player p, Saved saved) {
        final Set<Integer> equipped = new HashSet<>();
        for (int objId : saved.paper) {
            if (objId != 0) {
                equipped.add(objId);
            }
        }
        final StringBuilder items = new StringBuilder();
        for (Item it : new ArrayList<>(p.getInventory().getItems())) {
            if ((it == null) || (it.getId() == Inventory.ADENA_ID)) {
                continue;
            }
            final int augId = (it.isAugmented() && (it.getAugmentation() != null)) ? it.getAugmentation().getAugmentationId() : 0;
            final int eq = equipped.contains(it.getObjectId()) ? 1 : 0;
            if (items.length() > 0) {
                items.append(';');
            }
            items.append(it.getObjectId()).append(',').append(it.getId()).append(',').append(it.getCount()).append(',').append(it.getEnchantLevel()).append(',').append(eq).append(',').append(augId);
        }
        return items.toString();
    }

    private void restoreItemsFromCsv(Player p, String csv) {
        if ((csv == null) || csv.isEmpty()) {
            return;
        }
        final Map<Integer, Integer> objMap = new HashMap<>();
        for (String entry : csv.split(";")) {
            if (entry.isEmpty()) {
                continue;
            }
            final String[] f = entry.split(",");
            if (f.length < 6) {
                continue;
            }
            try {
                final int oldObj = Integer.parseInt(f[0]);
                final int itemId = Integer.parseInt(f[1]);
                final int count = Integer.parseInt(f[2]);
                final int enchant = Integer.parseInt(f[3]);
                final int eq = Integer.parseInt(f[4]);
                final int augId = Integer.parseInt(f[5]);
                final Item created = p.getInventory().addItem(ItemProcessType.REWARD, itemId, count, p, null);
                if (created != null) {
                    if (enchant > 0) {
                        created.setEnchantLevel(enchant);
                    }
                    if (augId != 0) {
                        created.setAugmentation(new Augmentation(augId));
                    }
                    objMap.put(oldObj, created.getObjectId());
                    if ((eq != 0) && created.isEquipable() && !created.isEquipped()) {
                        p.useEquippableItem(created, true);
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void restoreHennasFromCsv(Player p, String csv) {
        if ((csv == null) || csv.isEmpty()) {
            return;
        }
        for (String hs : csv.split(",")) {
            try {
                final int dye = Integer.parseInt(hs.trim());
                if (dye != 0) {
                    final Henna henna = HennaData.getInstance().getHenna(dye);
                    if (henna != null) {
                        p.addHenna(henna);
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void restoreShortcutsFromCsv(Player p, String csv) {
        if ((csv == null) || csv.isEmpty()) {
            return;
        }
        for (String ss : csv.split(";")) {
            final String[] f = ss.split(",");
            if (f.length < 5) {
                continue;
            }
            try {
                final int slot = Integer.parseInt(f[0]);
                final int page = Integer.parseInt(f[1]);
                final ShortcutType type = ShortcutType.values()[Integer.parseInt(f[2])];
                final int id = Integer.parseInt(f[3]);
                final int level = Integer.parseInt(f[4]);
                p.registerShortcut(new Shortcut(slot, page, type, id, level));
            } catch (RuntimeException ignored) {
            }
        }
    }

    private void restoreHennasShortcuts(Player p, Saved saved) {
        for (int i = 0; i < saved.hennas.length; i++) {
            if (saved.hennas[i] != 0) {
                final Henna henna = HennaData.getInstance().getHenna(saved.hennas[i]);
                if (henna != null) {
                    p.addHenna(henna);
                }
            }
        }
        for (int[] sc : saved.shortcuts) {
            p.registerShortcut(new Shortcut(sc[0], sc[1], ShortcutType.values()[sc[2]], sc[3], sc[4]));
        }
    }
}