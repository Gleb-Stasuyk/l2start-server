package org.l2start.modules.arena;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Optional;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;

import java.time.Duration;

import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.enums.player.ShortcutType;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.entity.actor.holders.player.Shortcut;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.Henna;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.groups.PartyDistributionType;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.mechanics.options.Augmentation;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.mechanics.stats.Stat;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.network.serverpackets.EtcStatusUpdate;
import org.l2jmobius.gameserver.network.serverpackets.ExAutoSoulShot;
import org.l2jmobius.gameserver.network.serverpackets.ShortcutInit;
import org.l2jmobius.gameserver.mechanics.stats.functions.FuncMul;
import org.l2jmobius.gameserver.mechanics.stats.functions.FuncSet;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.util.StatSet;
import org.l2start.platform.api.ModuleContext;

/**
 * Defense, stage 1 (docs/DEFENSE_PLAN.md): a party of 1..9 from the lobby enters a private copy of Bandit Stronghold.
 * Stock gate templates are copied into the instance, closed, and open to NPC damage (hook P16-DOOR-NPC). Stage 2: twenty
 * waves from outside the gates. Mobs break the outer line, then the inner line, then the crystal. Early mobs turn on a
 * player who stands close; from DefenseRunnerFrom a share ignores players. A dead player stands up at the crystal
 * after DefenseReviveSeconds. Crystal at 0 HP is a loss. Clearing the last wave is a win. Stage 4: during a pause,
 * a merchant and a class master stand by the crystal. What they sell is marked as a run item.
 */
final class ArenaDefense {
    static final int CRYSTAL_NPC_ID = 95104;
    static final int MERCHANT_NPC_ID = 95105;
    static final int MASTER_NPC_ID = 95106;
    /** Reserved NPC id (blacksmith); not spawned — enchant scrolls are sold in the GM Shop. */
    static final int SMITH_NPC_ID = 95107;
    /**
     * Optional Defense buffer (Priest look). Spawned only when chosen at registration.
     * Id 95128: clear of Dominion 95122–95127 and campaign 95130–95145.
     */
    static final int BUFFER_NPC_ID = 95128;
    /** The standard Mobius GM shop, paid with run adena inside a run (merchant NPC only; not Alt+B). */
    ArenaShop gmShop;

    enum Phase {
        WAIT,
        FIGHT,
        BREAK,
        END
    }

    final class Run {
        final int leaderId;
        final String name;
        final int instanceId;
        final List<Member> members = new ArrayList<>();
        final List<Npc> mobs = new ArrayList<>();
        final java.util.Set<Integer> mobIds = new java.util.HashSet<>();
        final java.util.Set<Integer> outer = new java.util.HashSet<>();
        final java.util.Set<Integer> inner = new java.util.HashSet<>();
        final java.util.Set<Integer> runners = new java.util.HashSet<>();
        final List<Npc> shops = new ArrayList<>();
        final List<Npc> guards = new ArrayList<>();
        /** Object ids of free reinforcements (yard crystal fall); excluded from DefenseGuardLimit. */
        final java.util.Set<Integer> freeGuards = ConcurrentHashMap.newKeySet();
        final Map<Integer, Long> healAt = new java.util.HashMap<>();
        int outerLevel;
        int innerLevel;
        Npc crystal;
        Npc yard;
        /**
         * Optional buffer NPC was chosen at Torvald / {@code .defense}. Spawns {@link #BUFFER_NPC_ID}
         * and lifts the hired-guard cap for this run only.
         */
        boolean hasBuffer;
        /** Yard crystal already dropped reinforcements this run. */
        boolean yardReinforced;
        final List<Pending> coming = new ArrayList<>();
        ScheduledFuture<?> spawnTask;
        Phase phase = Phase.WAIT;
        int wave;
        /** Planned mob count of the current wave (roster size); used for mid-wave raider spawn. */
        int wavePlanned;
        /**
         * How many mobs of the current wave have entered the field (dead or alive).
         * Mid-wave raiders key off this, not {@link #mobs}.size() (living only).
         */
        int waveSpawned;
        long phaseEnds;
        int lastCountdown = -1;
        boolean outerTold;
        boolean innerTold;
        boolean botsComing;
        /**
         * Hostile wave-3 bot pack (not party members). Gear/AI tracked here; never in {@link #members}.
         */
        final List<Member> raiders = new ArrayList<>();
        boolean raidersSpawned;
        /** Async BotSupply.spawn still in flight. */
        boolean raidersComing;
        /** Pack is running the bridge route and must not fight yet. */
        boolean raidersApproaching;
        final long startedAt = System.currentTimeMillis();
        int kills;
        final Map<Integer, Score> scores = new ConcurrentHashMap<>();

        Run(Player leader, int instanceId) {
            leaderId = leader.getObjectId();
            name = leader.getName();
            this.instanceId = instanceId;
        }

        boolean hasPlayer() {
            for (Member m : members) {
                if (m.bot) {
                    continue;
                }
                final Player p = World.getPlayer(m.id);
                if ((p != null) && p.isOnline()) {
                    return true;
                }
            }
            return false;
        }
    }

    static final class Pending {
        final int npcId;
        final int index;
        final double scale;
        final boolean runner;

        Pending(int npcId, int index, double scale, boolean runner) {
            this.npcId = npcId;
            this.index = index;
            this.scale = scale;
            this.runner = runner;
        }
    }

    static final class Member {
        final int id;
        final String name;
        final int slot;
        final boolean bot;
        /** Third class this bot grows toward. 0 for a real player. */
        int goal;
        /** Current Defense gear grade equipped on a bot (-1 = none yet, 0=D .. 4=S). */
        int botGrade = -1;
        long reviveAt;
        Saved saved;

        Member(Player p, int slot) {
            this(p, slot, false);
        }

        Member(Player p, int slot, boolean bot) {
            id = p.getObjectId();
            name = p.getName();
            this.slot = slot;
            this.bot = bot;
        }
    }

    /** Numbers and item ids taken at the door and put back on the way out. */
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

    private final ModuleContext ctx;
    private final ArenaModule module;
    ArenaMatches matches;
    ArenaWaves waves;
    ArenaFfa ffa;
    private final Map<Integer, Run> runs = new ConcurrentHashMap<>();
    /** Object id of a mid-wave raider bot → its run (raiders are not in {@link #runs}). */
    private final Map<Integer, Run> raiderOf = new ConcurrentHashMap<>();
    private final java.util.Set<Run> all = ConcurrentHashMap.newKeySet();
    /** Instance door object ids mobs are allowed to damage. World doors are not in here. */
    private final java.util.Set<Integer> gates = ConcurrentHashMap.newKeySet();
    /** Crystal object ids. Players and their summons do not damage these. */
    private final java.util.Set<Integer> crystals = ConcurrentHashMap.newKeySet();
    /** Mob object ids of live runs. Their stock drop is swallowed; the module pays exp and adena. */
    private final java.util.Set<Integer> tracked = ConcurrentHashMap.newKeySet();
    private final java.util.Set<Integer> paid = ConcurrentHashMap.newKeySet();
    /** Item object ids that must not leave the character: lobby gear and the run kit. */
    private final java.util.Set<Integer> lockedItems = ConcurrentHashMap.newKeySet();
    /** Owner key for the 10x weight-limit modifier applied to Defense bots. */
    private static final Object BOT_WEIGHT_OWNER = new Object();

    ArenaDefense(ModuleContext ctx, ArenaModule module) {
        this.ctx = ctx;
        this.module = module;
    }

    boolean active(Player p) {
        return (p != null) && runs.containsKey(p.getObjectId());
    }

    /**
     * Hook P18-LEVEL-VITALS: Defense participants keep current HP/MP/CP on level-up (clamped to new max).
     * Wave-start {@link #restoreTeamVitals} and revive {@link #raise} still full-restore.
     */
    boolean keepVitalsOnLevelUp(Player p) {
        return active(p);
    }

    int running() {
        return all.size();
    }

    private String t(Player p, String key, Object... args) {
        return ctx.i18n().get(p, key, args);
    }

    ArenaDominion dominion;
    ArenaCampaign campaign;

    private boolean busy(Player p) {
        return active(p) || matches.inMatch(p) || matches.queuedAnywhere(p) || waves.active(p) || ffa.involved(p)
            || ((dominion != null) && (dominion.active(p) || dominion.queued(p))) || ((campaign != null) && campaign.active(p));
    }

    /** Lobby NPC: enter, or leave when this player is already in a run. */
    void show(Npc npc, Player p) {
        final String bp = "bypass -h npc_" + npc.getObjectId() + "_defense ";
        final StringBuilder sb = new StringBuilder("<html><title>").append(t(p, "arena.defense.title")).append("</title><body>");
        sb.append("<center><font color=\"LEVEL\">").append(t(p, "arena.defense.title")).append("</font></center><br>");
        sb.append(t(p, "arena.defense.menu")).append("<br><br>");
        if (active(p)) {
            sb.append("<a action=\"").append(bp).append("leave\">").append(t(p, "arena.defense.leave")).append("</a>");
        } else {
            sb.append("<a action=\"").append(bp).append("go\">").append(t(p, "arena.defense.goBots")).append("</a><br>");
            sb.append("<a action=\"").append(bp).append("go buffer\">").append(t(p, "arena.defense.goBotsBuffer")).append("</a><br>");
            sb.append("<a action=\"").append(bp).append("go solo\">").append(t(p, "arena.defense.goSolo")).append("</a><br>");
            sb.append("<a action=\"").append(bp).append("go solo buffer\">").append(t(p, "arena.defense.goSoloBuffer")).append("</a>");
        }
        sb.append("<br><a action=\"bypass _bbsdefense top\">Рекорды Обороны</a>");
        sb.append("</body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    /** Start a Defense run and fill empty seats with bots (default). No buffer NPC. */
    synchronized void start(Player p) {
        start(p, true, false);
    }

    /**
     * @param withBots true = fill empty seats up to DefensePartySize with arena bots (when DefenseBots / bots-core allow);
     *                 false = live players only, no hired hands
     */
    synchronized void start(Player p, boolean withBots) {
        start(p, withBots, false);
    }

    /**
     * @param withBots   fill empty seats with arena bots when allowed
     * @param withBuffer spawn the optional buffer NPC and lift {@code DefenseGuardLimit} for this run
     */
    synchronized void start(Player p, boolean withBots, boolean withBuffer) {
        if (!ctx.config().getBoolean("DefenseEnabled")) {
            p.sendMessage(t(p, "arena.defense.off"));
            return;
        }
        final Party party = p.getParty();
        if ((party != null) && !party.isLeader(p)) {
            p.sendMessage(t(p, "arena.defense.notLeader"));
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
        final int max = ctx.config().getInt("DefenseMaxPlayers");
        final List<DefenseRules.Mate> mates = new ArrayList<>();
        for (Player o : team) {
            mates.add(new DefenseRules.Mate(o.getName(), o == p, ArenaLoadout.inLobby(o) && !o.isDead(), busy(o)));
        }
        final DefenseRules.Verdict verdict = DefenseRules.check(true, all.size(), ctx.config().getInt("DefenseMaxRuns"), max, mates);
        if (verdict != DefenseRules.Verdict.OK) {
            refuse(p, verdict, DefenseRules.problem(verdict, mates), max);
            return;
        }
        for (Player o : team) {
            if (o.isSubClassActive()) {
                p.sendMessage(t(p, "arena.defense.subclass", o.getName()));
                return;
            }
        }
        final List<Integer> doorIds = doorIds();
        if ((doorIds.size() < 2) || ((doorIds.size() % 2) != 0)) {
            ctx.log().warn("defense doors need an even list: outer half, then inner half");
            p.sendMessage(t(p, "arena.defense.fail"));
            return;
        }
        for (int id : doorIds) {
            if (DoorData.getInstance().getDoorTemplate(id) == null) {
                ctx.log().warn("defense door template missing: " + id);
                p.sendMessage(t(p, "arena.defense.fail"));
                return;
            }
        }
        final DefenseRules.Zone zone = zone();
        final ArenaRules.Point court = ArenaRules.parsePoint(ctx.config().getString("DefenseCourt"));
        final ArenaRules.Point crystalAt = ArenaRules.parsePoint(ctx.config().getString("DefenseCrystal"));
        final ArenaRules.Point yardAt = ArenaRules.parsePoint(ctx.config().getString("DefenseYardCrystal"));
        final ArenaRules.Point shopAt = ArenaRules.parsePoint(ctx.config().getString("DefenseShop"));
        if (!zone.contains(court.x(), court.y(), court.z()) || !zone.contains(crystalAt.x(), crystalAt.y(), crystalAt.z()) || !zone.contains(yardAt.x(), yardAt.y(), yardAt.z()) || !zone.contains(shopAt.x(), shopAt.y(), shopAt.z())) {
            ctx.log().warn("defense court, crystal or shops are outside the siege zone");
            p.sendMessage(t(p, "arena.defense.fail"));
            return;
        }
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(0);
        instance.setEjectTime(0);
        instance.setAllowSummon(true);
        final Npc crystal;
        final Npc yard;
        try {
            seal(instance, doorIds);
            crystal = spawnCrystal(instance.getId(), crystalAt);
            yard = spawnCrystal(instance.getId(), yardAt);
        } catch (RuntimeException e) {
            InstanceManager.getInstance().destroyInstance(instance.getId());
            ctx.log().warn("defense start failed: " + e.getMessage());
            p.sendMessage(t(p, "arena.defense.fail"));
            return;
        }
        final Run r = new Run(p, instance.getId());
        r.crystal = crystal;
        r.yard = yard;
        r.hasBuffer = withBuffer;
        final int mid = doorIds.size() / 2;
        r.outer.addAll(doorIds.subList(0, mid));
        r.inner.addAll(doorIds.subList(mid, doorIds.size()));
        armDoors(instance);
        r.phase = Phase.WAIT;
        r.phaseEnds = System.currentTimeMillis() + (ctx.config().getInt("DefenseStartSeconds") * 1000L);
        all.add(r);
        try {
            spawnShops(r);
        } catch (RuntimeException e) {
            ctx.log().warn("defense shops failed: " + e.getMessage());
            end(r, "shop");
            return;
        }
        int slot = 0;
        for (Player o : team) {
            r.members.add(new Member(o, slot));
            runs.put(o.getObjectId(), r);
            enter(r, o, slot++, true);
            try {
                adopt(r.members.get(r.members.size() - 1), o);
            } catch (RuntimeException e) {
                ctx.log().warn("defense adopt failed: " + e.getMessage());
                end(r, "adopt");
                return;
            }
            o.sendMessage(t(o, "arena.defense.start", ctx.config().getInt("DefenseStartLevel"), ctx.config().getInt("DefenseStartSeconds")));
        }
        final int seats = Math.min(max, ctx.config().getInt("DefensePartySize"));
        final int bots = withBots ? fillBots(r, p, Math.max(0, seats - team.size())) : 0;
        ctx.log().info("defense start: " + p.getName() + " with " + team.size() + " player(s)"
            + (bots > 0 ? " + " + bots + " bots" : " (no bots)")
            + (withBuffer ? " + buffer" : " (no buffer)")
            + " in instance " + r.instanceId);
        ctx.metrics().counter("defenseRuns").inc();
    }

    private void refuse(Player p, DefenseRules.Verdict verdict, String who, int max) {
        switch (verdict) {
            case TOO_MANY -> p.sendMessage(t(p, "arena.defense.tooMany", max));
            case NOT_LEADER -> p.sendMessage(t(p, "arena.defense.notLeader"));
            case BUSY -> p.sendMessage(t(p, "arena.defense.busy", who));
            case NOT_LOBBY -> p.sendMessage(t(p, "arena.defense.notLobby", who));
            case FULL -> p.sendMessage(t(p, "arena.defense.full"));
            default -> p.sendMessage(t(p, "arena.defense.off"));
        }
    }

    private List<Integer> doorIds() {
        final List<Integer> ids = new ArrayList<>();
        for (String raw : ctx.config().getList("DefenseDoors")) {
            if (!raw.isBlank()) {
                ids.add(Integer.parseInt(raw.trim()));
            }
        }
        if (ids.isEmpty()) {
            throw new IllegalStateException("DefenseDoors is empty");
        }
        return ids;
    }

    private DefenseRules.Zone zone() {
        return DefenseRules.zone(ctx.config().getString("DefenseZone"), ctx.config().getInt("DefenseZoneMinZ"), ctx.config().getInt("DefenseZoneMaxZ"));
    }

    /** Closed copies. Players still cannot target them as attackable doors; NPCs can, via P16-DOOR-NPC. */
    private void seal(Instance instance, List<Integer> doorIds) {
        for (int id : doorIds) {
            final StatSet set = new StatSet();
            set.set("DoorId", id);
            instance.addDoor(set);
        }
        instance.spawnDoors();
        if (instance.getDoors().size() != doorIds.size()) {
            throw new IllegalStateException("spawned " + instance.getDoors().size() + " doors, expected " + doorIds.size());
        }
    }

    private void armDoors(Instance instance) {
        for (Door door : instance.getDoors()) {
            door.openMe();
            door.setIsAttackableDoor(false);
            door.setTargetable(true);
            door.setInvul(false);
            applyGate(door, 0);
            gates.add(door.getObjectId());
        }
    }

    /** Level 0 is DefenseGateHp. Higher levels replace that HP and multiply defence. */
    private void applyGate(Door door, int level) {
        door.removeStatsOwner(door);
        final int hp = DefenseCommand.gateHp(ctx.config().getInt("DefenseGateHp"), level, ints("DefenseGateHpMul", DefenseCommand.MAX_LEVEL));
        door.addStatFunc(new FuncSet(Stat.MAX_HP, 0x80, door, hp, null));
        final double def = DefenseCommand.gateDef(level, ints("DefenseGateDefMul", DefenseCommand.MAX_LEVEL));
        if (def > 1.01) {
            door.addStatFunc(new FuncMul(Stat.POWER_DEFENCE, 0x40, door, def, null));
            door.addStatFunc(new FuncMul(Stat.MAGIC_DEFENCE, 0x40, door, def, null));
        }
        door.setCurrentHp(door.getMaxHp());
    }

    private static void setHp(Creature creature, int hp) {
        creature.addStatFunc(new FuncSet(Stat.MAX_HP, 0x80, creature, Math.max(1, hp), null));
        creature.setCurrentHp(creature.getMaxHp());
    }

    /** Hook P16-DOOR-NPC: only the gates of a live run, and only an NPC. */
    boolean allowGate(Door door, Creature attacker) {
        return (door != null) && (attacker != null) && !attacker.isPlayable() && gates.contains(door.getObjectId());
    }

    /** Hired guards (Monster-type) and wave mobs of the same run fight each other; stock forbids monster vs monster. */
    boolean allowFight(Monster target, Creature attacker) {
        if ((target == null) || (attacker == null) || !attacker.isNpc()) {
            return false;
        }
        final Npc a = attacker.asNpc();
        for (Run r : runs.values()) {
            if ((r.guards.contains(a) && r.mobs.contains(target)) || (r.mobs.contains(a) && r.guards.contains(target))) {
                return true;
            }
            // The wave of a run may hit the crystals of that run (yard and hall). Players are kept off by protectCrystal.
            if (r.mobs.contains(a) && ((target == r.yard) || (target == r.crystal))) {
                return true;
            }
        }
        return false;
    }

    /** Players and summons do not chip the crystal. Mobs do. Mid-wave raiders may hit hired guards. */
    boolean protectCrystal(Creature target, Creature attacker) {
        if ((target == null) || (attacker == null) || !attacker.isPlayable()) {
            return false;
        }
        if (crystals.contains(target.getObjectId())) {
            return true;
        }
        if (target.isNpc() && DefenseCommand.guard(target.asNpc().getId())) {
            final Player atk = attacker.asPlayer();
            return (atk == null) || !raiderOf.containsKey(atk.getObjectId());
        }
        return false;
    }

    /**
     * P7-ATTACKABLE: mid-wave raider bots and defenders of the same run may hit each other
     * (Defense instance is not a stock PvP arena zone).
     */
    boolean allowRaiderAttack(Player target, Creature attacker) {
        final Player atk = (attacker == null) ? null : attacker.asPlayer();
        if ((target == null) || (atk == null) || (target == atk)) {
            return false;
        }
        final Run asRaider = raiderOf.get(atk.getObjectId());
        if ((asRaider != null) && (runs.get(target.getObjectId()) == asRaider)) {
            return true;
        }
        final Run targetRaider = raiderOf.get(target.getObjectId());
        return (targetRaider != null) && (runs.get(atk.getObjectId()) == targetRaider);
    }

    private void enter(Run r, Player p, int slot, boolean revive) {
        final ArenaRules.Point court = ArenaRules.parsePoint(ctx.config().getString("DefenseCourt"));
        final int step = ctx.config().getInt("DefenseSlotStep");
        if (revive && p.isDead()) {
            p.doRevive();
        }
        p.teleToLocation(court.x(), court.y() + (slot * step), court.z(), court.heading(), r.instanceId);
    }

    /** Back to the courtyard when a living participant left the grounds. A corpse that left is laid by the crystal. */
    synchronized void pull(Player p) {
        final Run r = (p == null) ? null : runs.get(p.getObjectId());
        if ((r == null) || !p.isOnline() || p.isTeleporting()) {
            return;
        }
        final DefenseRules.Zone zone = zone();
        final boolean inside = (p.getInstanceId() == r.instanceId) && zone.contains(p.getX(), p.getY(), p.getZ());
        if (p.isDead()) {
            if (!inside) {
                p.teleToLocation(crystalX(), crystalY(), crystalZ(), 0, r.instanceId);
            }
            return;
        }
        if (inside) {
            return;
        }
        final Member m = member(r, p.getObjectId());
        enter(r, p, m == null ? 0 : m.slot, false);
        p.sendMessage(t(p, "arena.defense.back"));
    }

    private Npc spawnCrystal(int instanceId, ArenaRules.Point at) {
        final int z = GeoEngine.getInstance().getHeight(at.x(), at.y(), at.z());
        final Npc crystal = Quest.addSpawn(ctx.config().getInt("DefenseCrystalNpc"), at.x(), at.y(), z, at.heading(), false, 0, false, instanceId);
        if (crystal == null) {
            throw new IllegalStateException("crystal did not spawn");
        }
        crystal.setInvul(false);
        crystal.setAutoAttackable(true);
        crystal.setRandomWalking(false);
        // A Monster (Folk took no damage at all: FolkStatus.reduceHp is empty). No AI: it never hits back or walks home.
        crystal.disableCoreAI(true);
        if (crystal.isAttackable()) {
            crystal.asAttackable().setCanReturnToSpawnPoint(false);
        }
        setHp(crystal, ctx.config().getInt("DefenseCrystalHp"));
        crystals.add(crystal.getObjectId());
        return crystal;
    }

    private static void holdCrystal(Npc crystal) {
        if ((crystal != null) && crystal.isSpawned() && !crystal.isDead() && crystal.hasAI()) {
            crystal.getAI().setIntentionIdle();
        }
    }

    private static boolean yardUp(Run r) {
        return (r.yard != null) && r.yard.isSpawned() && !r.yard.isDead();
    }

    /** The wave hits the yard crystal first. After it falls, the hall crystal. */
    private static Npc goal(Run r) {
        return yardUp(r) ? r.yard : r.crystal;
    }

    private int crystalX() {
        return ArenaRules.parsePoint(ctx.config().getString("DefenseCrystal")).x();
    }

    private int crystalY() {
        return ArenaRules.parsePoint(ctx.config().getString("DefenseCrystal")).y();
    }

    private int crystalZ() {
        return ArenaRules.parsePoint(ctx.config().getString("DefenseCrystal")).z();
    }

    synchronized void onDeath(Player p) {
        final Run r = (p == null) ? null : runs.get(p.getObjectId());
        final Member m = (r == null) ? null : member(r, p.getObjectId());
        if ((m == null) || (r.phase == Phase.END)) {
            return;
        }
        final Score sc = score(r, p.getObjectId());
        if (sc != null) {
            sc.deaths.incrementAndGet();
        }
        final int seconds = ctx.config().getInt("DefenseReviveSeconds");
        m.reviveAt = System.currentTimeMillis() + (seconds * 1000L);
        final long exp = p.getExp();
        final long sp = p.getSp();
        final int penalty = p.getDeathPenaltyBuffLevel();
        final int id = p.getObjectId();
        ctx.scheduler().schedule("defense-nodeath", Duration.ofMillis(200), () -> keepExp(id, exp, sp, penalty));
        p.sendMessage(t(p, "arena.defense.dead", seconds));
    }

    /** Stock removes exp after the death event. Put back what the player had, and the death-penalty mark. */
    private void keepExp(int id, long exp, long sp, int penalty) {
        synchronized (this) {
            if (!runs.containsKey(id)) {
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
        final Creature target = (event == null) ? null : event.getTarget();
        if ((target == null) || !allActive()) {
            return;
        }
        if (target.isDoor() && gates.contains(target.getObjectId())) {
            ((Door) target).openMe();
            return;
        }
        if (tracked.contains(target.getObjectId()) && paid.add(target.getObjectId()) && target.isNpc()) {
            countKill(event.getAttacker());
            pay(target.asNpc());
        }
        if (crystals.contains(target.getObjectId())) {
            for (Run r : new ArrayList<>(all)) {
                if ((r.yard != null) && (r.yard.getObjectId() == target.getObjectId())) {
                    say(r, "arena.defense.yard.down");
                    spawnYardReinforcements(r);
                } else if ((r.crystal != null) && (r.crystal.getObjectId() == target.getObjectId())) {
                    end(r, "crystal");
                }
            }
        }
    }

    private boolean allActive() {
        return !all.isEmpty();
    }

    synchronized void tick() {
        final long now = System.currentTimeMillis();
        for (Run r : new ArrayList<>(all)) {
            hold(r, now);
            orderGuards(r, now);
            switch (r.phase) {
                case WAIT, BREAK -> {
                    if (!r.botsComing) {
                        if (now >= r.phaseEnds) {
                            spawnWave(r, now);
                        } else {
                            countdown(r, now);
                        }
                    }
                }
                case FIGHT -> fight(r, now);
                case END -> {
                    // ended
                }
            }
            holdCrystal(r.crystal);
            holdCrystal(r.yard);
            if (all.contains(r)) {
                markBots(r);
            }
        }
    }

    private void hold(Run r, long now) {
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline()) {
                continue;
            }
            pull(p);
            if (p.isDead()) {
                if (m.reviveAt == 0) {
                    m.reviveAt = now + (ctx.config().getInt("DefenseReviveSeconds") * 1000L);
                }
                if (now >= m.reviveAt) {
                    raise(r, m, p);
                }
            }
        }
    }

    /**
     * .leave of the leader ends the run for everyone. Another participant leaves alone.
     * @return true when this player was in a defense run
     */
    synchronized boolean leave(Player p) {
        final Run r = runs.get(p.getObjectId());
        if (r == null) {
            return false;
        }
        if ((p.getObjectId() == r.leaderId) || (r.members.size() <= 1)) {
            end(r, "leave");
        } else {
            drop(r, p, true);
            if (!r.hasPlayer()) {
                end(r, "leave");
            }
        }
        return true;
    }

    synchronized void onLogout(Player p) {
        final Run r = (p == null) ? null : runs.get(p.getObjectId());
        if (r == null) {
            return;
        }
        if ((p.getObjectId() == r.leaderId) || (r.members.size() <= 1)) {
            end(r, "logout");
            return;
        }
        drop(r, p, false);
        if (!r.hasPlayer()) {
            end(r, "logout");
        }
    }

    private void drop(Run r, Player p, boolean tell) {
        final Member gone = member(r, p.getObjectId());
        runs.remove(p.getObjectId());
        r.members.removeIf(m -> m.id == p.getObjectId());
        if (p.isDead()) {
            p.doRevive();
        }
        if ((gone != null) && gone.bot) {
            releaseBot(gone, p);
        } else if (gone != null) {
            try {
                revert(gone, p);
            } catch (RuntimeException e) {
                ctx.log().warn("defense revert failed: " + e.getMessage());
            }
        }
        if (tell && (gone == null || !gone.bot) && p.isOnline()) {
            module.toLobby(p);
            p.sendMessage(t(p, "arena.defense.end"));
        }
        for (Member m : r.members) {
            final Player o = World.getPlayer(m.id);
            if ((o != null) && o.isOnline()) {
                o.sendMessage(t(o, "arena.defense.left", p.getName()));
            }
        }
    }

    private static Member member(Run r, int id) {
        for (Member m : r.members) {
            if (m.id == id) {
                return m;
            }
        }
        return null;
    }

    private void fight(Run r, long now) {
        final boolean outerUp = lineUp(r, r.outer);
        final boolean innerUp = lineUp(r, r.inner);
        if (!outerUp && !r.outerTold) {
            r.outerTold = true;
            say(r, "arena.defense.gate");
        }
        if (!innerUp && !r.innerTold && r.outerTold) {
            r.innerTold = true;
            say(r, "arena.defense.gate");
        }
        r.mobs.removeIf(n -> (n == null) || n.isDead() || !n.isSpawned());
        pruneRaiders(r);
        if (r.mobs.isEmpty() && r.coming.isEmpty() && !raidersAlive(r) && !r.raidersComing && !r.raidersApproaching) {
            if (r.wave >= ctx.config().getInt("DefenseWaves")) {
                end(r, "win");
                return;
            }
            final long waveBonus = (7500L * r.wave) + (2500L * r.wave * r.wave);
            for (Member m : r.members) {
                if (m.bot) {
                    continue;
                }
                final Player p = World.getPlayer(m.id);
                if ((p != null) && p.isOnline() && (p.getInstanceId() == r.instanceId)) {
                    p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, waveBonus), null, true);
                    p.sendMessage("Волна " + r.wave + " отбита! Награда: " + money(waveBonus) + " Адены Обороны.");
                    countAdena(r, p, waveBonus);
                }
            }
            logWaveLevels(r);
            r.phase = Phase.BREAK;
            r.phaseEnds = now + (ctx.config().getInt("DefenseBreakSeconds") * 1000L);
            say(r, "arena.defense.break", ctx.config().getInt("DefenseBreakSeconds"));
            return;
        }
        for (Npc n : r.mobs) {
            steer(r, n);
        }
        marchRaiders(r);
    }

    /** A free point 90..220 around the crystal, clipped by geodata, so revived bodies do not stack on one spot. */
    private static Location around(Npc at, int instanceId) {
        final double ang = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
        final int rad = 90 + ThreadLocalRandom.current().nextInt(131);
        final int tx = at.getX() + (int) Math.round(Math.cos(ang) * rad);
        final int ty = at.getY() + (int) Math.round(Math.sin(ang) * rad);
        final Location v = GeoEngine.getInstance().getValidLocation(at.getX(), at.getY(), at.getZ(), tx, ty, at.getZ(), instanceId);
        if (v == null) {
            return new Location(at.getX(), at.getY(), at.getZ());
        }
        return new Location(v.getX(), v.getY(), GeoEngine.getInstance().getHeight(v.getX(), v.getY(), at.getZ()));
    }

    /** Revive first, then put the body at the crystal that is still standing. A teleport before revive leaves a bot dead. */
    private void raise(Run r, Member m, Player p) {
        if (p.isTeleporting()) {
            if (!m.bot) {
                return;
            }
            p.onTeleported();
        }
        if (p.isDead()) {
            p.doRevive();
        }
        if (p.isDead()) {
            return;
        }
        m.reviveAt = 0;
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
        p.setCurrentCp(p.getMaxCp());
        final Npc at = goal(r);
        if (at != null) {
            final Location spot = around(at, r.instanceId);
            p.teleToLocation(spot.getX(), spot.getY(), spot.getZ(), 0, r.instanceId);
            if (m.bot && p.isTeleporting()) {
                p.onTeleported();
            }
        }
        if (!m.bot) {
            p.sendMessage(t(p, "arena.defense.up"));
        }
    }

    /** Fallback when DefenseSpawnDelayMs is missing; half of the former hardcoded 3500 ms. */
    private static final long WAVE_SPAWN_INTERVAL_MS = 1750L;

    private void screen(Run r, String text, int pos, int durationMs) {
        final ExShowScreenMessage msg = new ExShowScreenMessage(text, pos, durationMs);
        for (Member m : r.members) {
            if (m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline()) {
                p.sendPacket(msg);
            }
        }
    }

    private void countdown(Run r, long now) {
        final int sec = (int) Math.ceil((r.phaseEnds - now) / 1000.0);
        if ((sec <= 0) || (sec == r.lastCountdown)) {
            return;
        }
        if ((sec == 30) || (sec == 15) || (sec == 10) || (sec <= 5)) {
            r.lastCountdown = sec;
            screen(r, "Волна " + (r.wave + 1) + " через " + sec + " сек...", ExShowScreenMessage.TOP_CENTER, sec <= 5 ? 1100 : 2500);
        }
    }

    private static void cancelSpawnTask(Run r) {
        if (r.spawnTask != null) {
            r.spawnTask.cancel(false);
            r.spawnTask = null;
        }
        r.coming.clear();
    }

    /** Spawn a single queued mob at the bridge entrance with lateral spread, speed variance, and native AttackableAI. */
    private void spawnOne(Run r) {
        if (r.coming.isEmpty()) {
            return;
        }
        final Pending next = r.coming.remove(0);
        final int spread = ThreadLocalRandom.current().nextInt(-LATERAL_SPREAD, LATERAL_SPREAD + 1);
        final Location spawnLoc = offsetAnchor(0, spread, ANCHORS[0][2], r.instanceId);
        final Npc mob = Quest.addSpawn(next.npcId, spawnLoc.getX(), spawnLoc.getY(), spawnLoc.getZ(), 0, false, 0, false, r.instanceId);
        if ((mob == null) || !mob.isAttackable()) {
            return;
        }
        if (Math.abs(next.scale - 1.0) > 0.01) {
            mob.addStatFunc(new FuncMul(Stat.MAX_HP, 0x50, mob, next.scale, null));
            mob.setCurrentHp(mob.getMaxHp());
        }
        final double defMul = ctx.config().getInt("DefenseMobDefMul") / 100.0;
        if (Math.abs(defMul - 1.0) > 0.01) {
            mob.addStatFunc(new FuncMul(Stat.POWER_DEFENCE, 0x40, mob, defMul, null));
            mob.addStatFunc(new FuncMul(Stat.MAGIC_DEFENCE, 0x40, mob, defMul, null));
        }
        final double speedMul = next.runner
            ? (1.04 + ThreadLocalRandom.current().nextDouble(0.14))
            : (0.86 + ThreadLocalRandom.current().nextDouble(0.28));
        mob.addStatFunc(new FuncMul(Stat.MOVE_SPEED, 0x50, mob, speedMul, null));
        prepareMob(mob);
        final int id = mob.getObjectId();
        lateralSpread.put(id, spread);
        marched.put(id, 1);
        if (next.runner) {
            r.runners.add(id);
        }
        r.mobs.add(mob);
        r.mobIds.add(id);
        tracked.add(id);
        r.waveSpawned++;
        mob.getAI().setIntentionMoveTo(offsetAnchor(1, spread, mob.getZ(), r.instanceId));
        maybeSpawnRaiders(r);
    }

    /**
     * Mid-wave hostile bot pack (waves 3/8/12/18). Spawns at the wave-mob bridge approach
     * ({@link DefenseRaiders#SPAWN}), runs the bridge route, then hunts defenders.
     */
    private void maybeSpawnRaiders(Run r) {
        if (!DefenseRaiders.shouldSpawn(r.wave, r.waveSpawned, r.wavePlanned, r.raidersSpawned || r.raidersComing || r.raidersApproaching)) {
            return;
        }
        final List<Integer> classes = DefenseRaiders.classes(r.wave);
        final BotSupply supply = matches.bots;
        if ((supply == null) || !ctx.config().getBoolean("BotsEnabled")) {
            r.raidersSpawned = true;
            ctx.log().info("defense: wave " + r.wave + " raiders skipped (no bots)");
            return;
        }
        final int room = ctx.config().getInt("BotMaxInWorld") - supply.inWorld();
        if (room < classes.size()) {
            r.raidersSpawned = true;
            ctx.log().warn("defense: wave " + r.wave + " raiders skipped (BotMaxInWorld)");
            return;
        }
        r.raidersComing = true;
        r.raidersSpawned = true;
        final int wave = r.wave;
        final int level = DefenseRaiders.level(partyMaxLevel(r));
        final int sx = DefenseRaiders.SPAWN[0];
        final int sy = DefenseRaiders.SPAWN[1];
        final int sz = DefenseRaiders.SPAWN[2];
        supply.spawn(classes, sx, sy, sz, Math.max(level, 76), bot -> {
        }, list -> {
            synchronized (this) {
                r.raidersComing = false;
                if (!all.contains(r) || (r.phase == Phase.END) || (r.wave != wave) || !DefenseRaiders.hasPack(r.wave)) {
                    for (Player b : list) {
                        supply.despawn(b);
                    }
                    return;
                }
                if (list.isEmpty()) {
                    return;
                }
                int slot = 200;
                int i = 0;
                for (Player b : list) {
                    final Member m = new Member(b, slot++, true);
                    m.goal = b.getPlayerClass().getId();
                    prepareRaider(m, b, level);
                    raiderOf.put(b.getObjectId(), r);
                    r.raiders.add(m);
                    final int spread = ((i % 2 == 0) ? 1 : -1) * Math.min(72, (i / 2 + 1) * 36);
                    final Location at = offsetAnchor(0, spread, sz, r.instanceId);
                    lateralSpread.put(b.getObjectId(), spread);
                    marched.put(b.getObjectId(), 1);
                    b.teleToLocation(at.getX(), at.getY(), at.getZ(), 0, r.instanceId);
                    if (b.isTeleporting()) {
                        b.onTeleported();
                    }
                    if (!b.isRunning()) {
                        b.setRunning();
                    }
                    b.getAI().setIntentionMoveTo(offsetAnchor(1, spread, b.getZ(), r.instanceId));
                    i++;
                }
                r.raidersApproaching = true;
                markRaiders(r);
                ctx.log().info("defense: wave " + wave + " raiders " + r.raiders.size() + " at lv " + level + " vs " + r.name
                    + " classes " + classes + " via bridge");
                say(r, "arena.defense.raiders");
                screen(r, "Вражеский отряд!", ExShowScreenMessage.MIDDLE_CENTER, 3000);
            }
        });
    }

    /**
     * Drive inbound raiders along the same anchors as wave mobs (bridge → yard → hall). While a raider
     * is still inbound it holds ArenaFight with no rivals so the olympiad brain does not cancel MOVE_TO;
     * once a defender is in {@link DefenseRaiders#ENGAGE_RANGE} (or the route ends) that raider unlocks.
     * Unlock is per-raider so one bot stuck just outside an intermediate arrive radius cannot freeze the pack.
     * <p>
     * Needed because after the outer gate the court is ~3800 away — past {@code OLYMPIAD_VIEW} (2200) —
     * so unlocking at the gate left raiders idle with «olympiad: no rival».
     */
    private void marchRaiders(Run r) {
        if (r.raiders.isEmpty()) {
            r.raidersApproaching = false;
            return;
        }
        if (!r.raidersApproaching && !raidersAlive(r)) {
            return;
        }
        boolean anyInbound = false;
        for (Member m : r.raiders) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || p.isDead() || (p.getInstanceId() != r.instanceId)) {
                continue;
            }
            final int id = p.getObjectId();
            final boolean nearDef = nearestDefenderRange(r, p) <= DefenseRaiders.ENGAGE_RANGE;
            final int prev = marched.getOrDefault(id, 1);
            final int idx = DefenseRaiders.nextInboundAnchor(p.getX(), p.getY(), prev);
            marched.put(id, idx);
            if (DefenseRaiders.inboundDone(idx, nearDef)) {
                continue;
            }
            anyInbound = true;
            if (!p.isRunning()) {
                p.setRunning();
            }
            final int destIdx = Math.min(idx, DefenseRaiders.INBOUND.length - 1);
            if ((idx != prev) || !p.isMoving() || (p.getAI().getIntention() != Intention.MOVE_TO)) {
                final Location dest = offsetAnchor(destIdx, lateralSpread.getOrDefault(id, 0), p.getZ(), r.instanceId);
                p.getAI().setIntentionMoveTo(dest);
            }
        }
        r.raidersApproaching = anyInbound;
        markRaiders(r);
    }

    /** 2D distance from raider to nearest living defender in this instance, or {@link Long#MAX_VALUE}. */
    private long nearestDefenderRange(Run r, Player raider) {
        long best = Long.MAX_VALUE;
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || p.isDead() || (p.getInstanceId() != r.instanceId)) {
                continue;
            }
            final long dx = (long) p.getX() - raider.getX();
            final long dy = (long) p.getY() - raider.getY();
            final long d2 = (dx * dx) + (dy * dy);
            if (d2 < best) {
                best = d2;
            }
        }
        if (best == Long.MAX_VALUE) {
            return Long.MAX_VALUE;
        }
        return (long) Math.sqrt(best);
    }

    private int partyMaxLevel(Run r) {
        int max = ctx.config().getInt("DefenseStartLevel");
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && (p.getInstanceId() == r.instanceId)) {
                max = Math.max(max, p.getLevel());
            }
        }
        return max;
    }

    /** Drop raiders to the party level and kit them like Defense bots; keep 3rd class. */
    private void prepareRaider(Member m, Player p, int level) {
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        for (int slot = Inventory.PAPERDOLL_TOTALSLOTS - 1; slot >= 0; slot--) {
            if (p.getInventory().getPaperdollItem(slot) != null) {
                p.getInventory().unEquipItemInSlot(slot);
            }
        }
        for (Item it : new ArrayList<>(p.getInventory().getItems())) {
            if ((it != null) && it.isEquipable()) {
                p.destroyItem(ItemProcessType.DESTROY, it, null, false);
            }
        }
        final int safe = DefenseRaiders.level(level);
        p.getStat().setLevel((byte) safe);
        p.getStat().setExp(ExperienceData.getInstance().getExpForLevel(safe));
        p.getStat().setSp(0);
        final DefenseProgress.Snap snap = new DefenseProgress.Snap(safe, p.getPlayerClass().getId(), p.getBaseClass(), p.getExp(), p.getSp(), 0, 0);
        m.saved = new Saved(snap, new int[] { 0, 0, 0 });
        m.botGrade = -1;
        p.removeStatsOwner(BOT_WEIGHT_OWNER);
        p.addStatFunc(new FuncMul(Stat.WEIGHT_LIMIT, 0x50, BOT_WEIGHT_OWNER, 10.0, null));
        p.refreshOverloaded();
        upgradeBotGear(m, p);
        maintainBotConsumables(m, p);
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
        p.setCurrentCp(p.getMaxCp());
        ArenaLoadout.restore(p);
        p.refreshExpertisePenalty();
        p.refreshOverloaded();
        p.sendSkillList();
        p.broadcastUserInfo();
    }

    private static boolean raidersAlive(Run r) {
        for (Member m : r.raiders) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && !p.isDead() && (p.getInstanceId() == r.instanceId)) {
                return true;
            }
        }
        return false;
    }

    /** Drop offline/dead raiders out of the pack (despawn) so wave clear can proceed. */
    private void pruneRaiders(Run r) {
        final BotSupply supply = matches.bots;
        for (Member m : new ArrayList<>(r.raiders)) {
            final Player p = World.getPlayer(m.id);
            final boolean living = (p != null) && p.isOnline() && (p.getInstanceId() == r.instanceId) && !p.isDead();
            if (living) {
                continue;
            }
            raiderOf.remove(m.id);
            r.raiders.remove(m);
            if (supply == null) {
                continue;
            }
            if (p != null) {
                supply.unmark(p.getObjectId());
                if (p.isDead()) {
                    p.doRevive();
                }
                supply.despawn(p);
            } else {
                supply.unmark(m.id);
            }
        }
    }

    private void markRaiders(Run r) {
        final BotSupply supply = matches.bots;
        if (supply == null) {
            return;
        }
        final Set<Integer> defenders = new HashSet<>();
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && !p.isDead() && (p.getInstanceId() == r.instanceId)) {
                defenders.add(p.getObjectId());
            }
        }
        final boolean fight = (r.phase == Phase.FIGHT) && !defenders.isEmpty();
        for (Member m : r.raiders) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || (p.getInstanceId() != r.instanceId) || p.isDead()) {
                continue;
            }
            // Per-raider unlock: empty rivals while still inbound so MOVE_TO is not cancelled by olympiad idle.
            final int idx = marched.getOrDefault(p.getObjectId(), 1);
            final boolean nearDef = nearestDefenderRange(r, p) <= DefenseRaiders.ENGAGE_RANGE;
            final boolean inbound = !DefenseRaiders.inboundDone(idx, nearDef);
            final Set<Integer> marks = inbound ? Set.of() : defenders;
            supply.mark(p, r.instanceId, marks, inbound || fight);
        }
    }

    private void releaseRaiders(Run r) {
        final BotSupply supply = matches.bots;
        for (Member m : new ArrayList<>(r.raiders)) {
            raiderOf.remove(m.id);
            final Player p = World.getPlayer(m.id);
            if (supply != null) {
                if (p != null) {
                    supply.unmark(p.getObjectId());
                    if (p.isDead()) {
                        p.doRevive();
                    }
                    supply.despawn(p);
                } else {
                    supply.unmark(m.id);
                }
            }
        }
        r.raiders.clear();
        r.raidersComing = false;
        r.raidersApproaching = false;
    }

    private synchronized void spawnNext(Run r) {
        if (!all.contains(r) || (r.phase != Phase.FIGHT) || r.coming.isEmpty()) {
            cancelSpawnTask(r);
            return;
        }
        spawnOne(r);
        if (r.coming.isEmpty() && (r.spawnTask != null)) {
            r.spawnTask.cancel(false);
            r.spawnTask = null;
        }
    }

    /** Restore full HP/MP/CP to all living players, bots and their summons right before a wave starts. */
    private void restoreTeamVitals(Run r) {
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || p.isDead() || (p.getInstanceId() != r.instanceId)) {
                continue;
            }
            p.setCurrentHp(p.getMaxHp());
            p.setCurrentMp(p.getMaxMp());
            p.setCurrentCp(p.getMaxCp());
            p.broadcastStatusUpdate();
            final org.l2jmobius.gameserver.entity.actor.Summon sum = p.getSummon();
            if ((sum != null) && !sum.isDead() && (sum.getInstanceId() == r.instanceId)) {
                sum.setCurrentHp(sum.getMaxHp());
                sum.setCurrentMp(sum.getMaxMp());
                sum.broadcastStatusUpdate();
            }
        }
    }

    private void spawnWave(Run r, long now) {
        r.wave++;
        r.runners.clear();
        r.wavePlanned = 0;
        r.waveSpawned = 0;
        r.raidersSpawned = false;
        r.raidersComing = false;
        r.raidersApproaching = false;
        releaseRaiders(r);
        cancelSpawnTask(r);
        restoreTeamVitals(r);
        final int players = Math.max(1, r.members.size());
        final int count = DefenseRules.mobCount(r.wave, ctx.config().getInt("DefenseBaseMobs"), ctx.config().getInt("DefenseMobsStep"), players, ctx.config().getInt("DefensePlayersStepPercent"), ctx.config().getInt("DefenseMaxMobs"));
        final int tier = DefenseProgress.tier(r.wave, tierFrom());
        final List<Integer> pack = pack(tier, band("DefenseMelee", tier));
        if (pack.isEmpty()) {
            ctx.log().warn("defense: wave pack is empty");
            end(r, "spawn");
            return;
        }
        final boolean mini = listed("DefenseMiniWaves", r.wave) && !ids("DefenseMiniBoss").isEmpty();
        final boolean boss = r.wave == ctx.config().getInt("DefenseBossWave");
        final List<DefenseRules.Slot> roster = DefenseRules.roster(r.wave, count, ctx.config().getInt("DefenseArcherFrom"), ctx.config().getInt("DefenseMageFrom"), ctx.config().getInt("DefenseRunnerFrom"), ctx.config().getInt("DefenseRunnerPercent"), mini, boss);
        final double scale = DefenseRules.playerScale(players, ctx.config().getInt("DefenseHpStepPercent")) * (ctx.config().getInt("DefenseMobHpMul") / 100.0);
        int i = 0;
        for (DefenseRules.Slot slot : roster) {
            final int npcId = ((slot == DefenseRules.Slot.MINI) || (slot == DefenseRules.Slot.BOSS)) ? npcFor(slot, pack, tier, i) : pack.get(i % pack.size());
            final double mul = scale * ((slot == DefenseRules.Slot.MINI) ? ctx.config().getInt("DefenseMiniHpMul") : (slot == DefenseRules.Slot.BOSS) ? ctx.config().getInt("DefenseBossHpMul") : 1);
            r.coming.add(new Pending(npcId, i, mul, slot == DefenseRules.Slot.RUNNER));
            i++;
        }
        r.wavePlanned = roster.size();
        r.phase = Phase.FIGHT;
        spawnOne(r);
        if (!r.coming.isEmpty()) {
            final long delayMs = spawnDelayMs();
            r.spawnTask = ThreadPool.scheduleAtFixedRate(() -> spawnNext(r), delayMs, delayMs);
        }
        r.lastCountdown = -1;
        ctx.log().info("defense: " + r.name + " wave " + r.wave + ": " + roster.size() + " mobs, " + players + " players");
        logWaveLevels(r);
        say(r, "arena.defense.wave", r.wave, roster.size());
        screen(r, "Волна " + r.wave + " началась!", ExShowScreenMessage.MIDDLE_CENTER, 3000);
        if (boss) {
            say(r, "arena.defense.boss");
        } else if (mini) {
            say(r, "arena.defense.mini");
        }
    }

    /** One INFO line with each real player's level and Defense adena at wave start/clear, for run verification. */
    private void logWaveLevels(Run r) {
        final StringBuilder levels = new StringBuilder();
        for (Member m : r.members) {
            if (m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || (p.getInstanceId() != r.instanceId)) {
                continue;
            }
            if (levels.length() > 0) {
                levels.append(", ");
            }
            levels.append(p.getName()).append('=').append(p.getLevel()).append('(').append(p.getAdena()).append('a').append(')');
        }
        if (levels.length() == 0) {
            return;
        }
        ctx.log().info("defense: " + r.name + " wave " + r.wave + " levels: " + levels);
    }

    /**
     * Deck center from the spawn to the crystal, sampled from geodata. The bridge is about 160 wide;
     * a step off this line falls into the ravine. Unit vector points from the spawn toward the gate.
     */
    /** Six major anchor points from spawn approach across the bridge, courtyard, and hall to the final crystal. */
    private static final int[][] ANCHORS = {
        { 86276, -19588, -1912 }, // 0: spawn approach
        { 86228, -19300, -1896 }, // 1: bridge entry
        { 85420, -18294, -1792 }, // 2: outer gate / bridge exit
        { 82800, -16000, -1888 }, // 3: yard crystal (YARD_AT)
        { 81344, -15440, -1824 }, // 4: inner gate / yard ramp
        { 80150, -15440, -1800 }  // 5: hall crystal
    };
    /** Last anchor index that is still on the bridge, before the yard. */
    private static final int BRIDGE_LAST = 2;
    /** Anchor index of the yard crystal. While it stands, the wave stops here. */
    private static final int YARD_AT = 3;
    /** Persistent per-mob perpendicular spread (±72 units) so mobs advance in a natural loose pack. */
    private static final int LATERAL_SPREAD = 72;

    private final Map<Integer, Integer> lateralSpread = new ConcurrentHashMap<>();

    /** Enable native AttackableAI while preventing random walk and return-to-spawn. */
    private static void prepareMob(Npc n) {
        if ((n == null) || !n.isAttackable()) {
            return;
        }
        n.setRandomWalking(false);
        n.asAttackable().setCanReturnToSpawnPoint(false);
        n.disableCoreAI(false);
        n.setRunning();
        if (n.getSpawn() != null) {
            n.getSpawn().setXYZ(n.getX(), n.getY(), n.getZ());
        }
    }

    /** Compute an anchor point shifted perpendicular to the route by spread, validated against geodata. */
    private static Location offsetAnchor(int idx, int spread, int refZ, int instanceId) {
        final int[] a = ANCHORS[idx];
        final GeoEngine geo = GeoEngine.getInstance();
        final int az = geo.getHeight(a[0], a[1], refZ);
        if (spread == 0) {
            return new Location(a[0], a[1], az);
        }
        final int[] prev = ANCHORS[Math.max(0, idx - 1)];
        final int[] next = ANCHORS[Math.min(ANCHORS.length - 1, idx + 1)];
        final double dx = next[0] - prev[0];
        final double dy = next[1] - prev[1];
        final double len = Math.hypot(dx, dy);
        if (len < 1) {
            return new Location(a[0], a[1], az);
        }
        final int ox = a[0] + (int) ((-dy / len) * spread);
        final int oy = a[1] + (int) ((dx / len) * spread);
        final int oz = geo.getHeight(ox, oy, az);
        if (Math.abs(oz - az) > 40) {
            return new Location(a[0], a[1], az);
        }
        final Location valid = geo.getValidLocation(a[0], a[1], az, ox, oy, oz, instanceId);
        if (valid != null) {
            final long gx = valid.getX() - ox;
            final long gy = valid.getY() - oy;
            if (((gx * gx) + (gy * gy)) <= (32L * 32L)) {
                return valid;
            }
        }
        return new Location(a[0], a[1], az);
    }

    private static void engage(Attackable atk, Creature target) {
        atk.addDamageHate(target, 0, 500);
        if (!atk.isRunning()) {
            atk.setRunning();
        }
        atk.getAI().setIntentionAttack(target);
    }

    private Door blockingGate(Run r, Npc n) {
        for (boolean outer : new boolean[] { true, false }) {
            for (Door door : lineDoors(r, outer)) {
                if ((door != null) && !door.isDead() && !door.isOpen() && (dist2(n, door) <= (500L * 500L))) {
                    return door;
                }
            }
        }
        return null;
    }

    /** Light 1-second supervisor: lets native AttackableAI drive combat and smooth MOVE_TO between anchors. */
    private void steer(Run r, Npc n) {
        if ((n == null) || n.isDead() || !n.isAttackable()) {
            return;
        }
        if (n.getSpawn() != null) {
            n.getSpawn().setXYZ(n.getX(), n.getY(), n.getZ());
        }
        if (!n.isRunning()) {
            n.setRunning();
        }
        final Attackable atk = n.asAttackable();
        // Wave mobs must not aggro the hostile bot pack.
        for (Creature hated : new ArrayList<>(atk.getAggroList().keySet())) {
            if ((hated != null) && hated.isPlayer() && raiderOf.containsKey(hated.getObjectId())) {
                atk.stopHating(hated);
            }
        }
        final Npc goal = goal(r);
        final long leash = ctx.config().getInt("DefenseLeash");
        final long dropLimit = (leash + 300L) * (leash + 300L);
        if (n.getAI().getIntention() == Intention.ATTACK) {
            final WorldObject curObj = n.getAI().getAttackTarget();
            if (curObj instanceof Creature cur) {
                final boolean doorOpen = cur.isDoor() && cur.asDoor().isOpen();
                final boolean raider = cur.isPlayer() && raiderOf.containsKey(cur.getObjectId());
                final boolean valid = !raider && !cur.isDead() && cur.isSpawned() && (cur.getInstanceId() == r.instanceId) && !doorOpen;
                final boolean tooFar = (cur != goal) && !cur.isDoor() && (dist2(n, cur) > dropLimit);
                if (valid && !tooFar) {
                    return;
                }
                atk.stopHating(cur);
            }
        }
        final Door gate = blockingGate(r, n);
        if (gate != null) {
            engage(atk, gate);
            return;
        }
        final Creature near = nearestThreat(r, n);
        if ((near != null) && !r.runners.contains(n.getObjectId()) && !onBridge(n)) {
            engage(atk, near);
            return;
        }
        if ((goal != null) && !goal.isDead() && (dist2(n, goal) <= (320L * 320L))) {
            engage(atk, goal);
            return;
        }
        march(r, n);
    }

    /** Still on the spawn side of the outer gate. The yard begins at {@link #BRIDGE_LAST}. */
    private static boolean onBridge(Npc n) {
        final long dx = (long) n.getX() - ANCHORS[BRIDGE_LAST][0];
        final long dy = (long) n.getY() - ANCHORS[BRIDGE_LAST][1];
        return ((dx * (ANCHORS[0][0] - ANCHORS[BRIDGE_LAST][0])) + (dy * (ANCHORS[0][1] - ANCHORS[BRIDGE_LAST][1]))) > 0;
    }

    /** Home post for each hired guard so it returns cleanly between waves. */
    private final Map<Integer, Location> guardPost = new ConcurrentHashMap<>();

    private final java.util.Map<Integer, Integer> marched = new java.util.HashMap<>();

    private void march(Run r, Npc n) {
        final int id = n.getObjectId();
        final int cap = yardUp(r) ? YARD_AT : (ANCHORS.length - 1);
        final int prev = marched.getOrDefault(id, 1);
        int idx = prev;
        while (idx < cap) {
            final long dx = (long) ANCHORS[idx][0] - n.getX();
            final long dy = (long) ANCHORS[idx][1] - n.getY();
            if (((dx * dx) + (dy * dy)) > (130L * 130L)) {
                break;
            }
            idx++;
        }
        marched.put(id, idx);
        if ((idx != prev) || !n.isMoving() || (n.getAI().getIntention() != Intention.MOVE_TO)) {
            final Location dest = offsetAnchor(idx, lateralSpread.getOrDefault(id, 0), n.getZ(), r.instanceId);
            n.getAI().setIntentionMoveTo(dest);
        }
    }

    /** Closest living player or guard inside the leash. The wave is on its way to the crystal and peels off to fight. */
    private Creature nearestThreat(Run r, Npc n) {
        final long leash = ctx.config().getInt("DefenseLeash");
        final long limit = leash * leash;
        Creature best = null;
        long bestD = limit;
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || p.isDead() || (p.getInstanceId() != r.instanceId)) {
                continue;
            }
            final long d = dist2(n, p);
            if (d <= bestD) {
                bestD = d;
                best = p;
            }
        }
        for (Npc g : r.guards) {
            if ((g == null) || g.isDead() || !g.isSpawned()) {
                continue;
            }
            final long d = dist2(n, g);
            if (d <= bestD) {
                bestD = d;
                best = g;
            }
        }
        return best;
    }

    private static long dist2(Creature a, Creature b) {
        final long dx = (long) a.getX() - b.getX();
        final long dy = (long) a.getY() - b.getY();
        return (dx * dx) + (dy * dy);
    }

    private Door livingDoor(Run r, java.util.Set<Integer> templates, Npc n) {
        final Instance inst = InstanceManager.getInstance().getInstance(r.instanceId);
        if (inst == null) {
            return null;
        }
        Door best = null;
        long bestD = Long.MAX_VALUE;
        for (Door door : inst.getDoors()) {
            if (door.isDead() || door.isOpen() || !templates.contains(door.getId())) {
                continue;
            }
            final long dx = (long) door.getX() - n.getX();
            final long dy = (long) door.getY() - n.getY();
            final long d = (dx * dx) + (dy * dy);
            if (d < bestD) {
                bestD = d;
                best = door;
            }
        }
        return best;
    }

    private boolean lineUp(Run r, java.util.Set<Integer> templates) {
        final Instance inst = InstanceManager.getInstance().getInstance(r.instanceId);
        if (inst == null) {
            return false;
        }
        for (Door door : inst.getDoors()) {
            if (!door.isDead() && templates.contains(door.getId())) {
                return true;
            }
        }
        return false;
    }

    private int npcFor(DefenseRules.Slot slot, List<Integer> melee, int tier, int i) {
        final List<Integer> list = switch (slot) {
            case ARCHER -> band("DefenseArcher", tier);
            case MAGE -> band("DefenseMage", tier);
            case MINI -> band("DefenseMini", tier);
            case BOSS -> band("DefenseBoss", tier);
            case MELEE, RUNNER -> melee;
        };
        final List<Integer> use = list.isEmpty() ? melee : list;
        return use.get(i % use.size());
    }

    private int[] tierFrom() {
        final List<Integer> marks = ids("DefenseTierFrom");
        if (marks.isEmpty()) {
            return new int[] { 1, 2, 4, 7 };
        }
        final int[] out = new int[marks.size()];
        for (int i = 0; i < marks.size(); i++) {
            out[i] = marks.get(i);
        }
        return out;
    }

    /** Mob pool of this wave tier (DefensePack0..19, one per wave). A missing pool falls back to the next lower one, then the melee list. */
    private List<Integer> pack(int tier, List<Integer> melee) {
        final List<Integer> list = band("DefensePack", tier);
        return list.isEmpty() ? melee : list;
    }

    /** Tier list, then the next lower tier that has ids, then the unsuffixed key. */
    private List<Integer> band(String prefix, int tier) {
        for (int t = tier; t >= 0; t--) {
            final List<Integer> list = ids(prefix + t);
            if (!list.isEmpty()) {
                return list;
            }
        }
        if ("DefenseMini".equals(prefix)) {
            final List<Integer> mini = ids("DefenseMiniBoss");
            if (!mini.isEmpty()) {
                return mini;
            }
        }
        if ("DefenseMelee".equals(prefix) || "DefenseBoss".equals(prefix) || "DefensePack".equals(prefix)) {
            return ids(prefix);
        }
        return List.of();
    }

    private boolean listed(String key, int wave) {
        for (int id : ids(key)) {
            if (id == wave) {
                return true;
            }
        }
        return false;
    }

    /** Per-mob spawn cadence for the current wave (DefenseSpawnDelayMs, default half of the old 3500 ms). */
    private long spawnDelayMs() {
        if (ctx.config().has("DefenseSpawnDelayMs")) {
            return Math.max(100L, ctx.config().getInt("DefenseSpawnDelayMs"));
        }
        return WAVE_SPAWN_INTERVAL_MS;
    }

    /** DefenseExpWavePercent list as ints (empty → wavePercent falls back to 100). */
    private int[] waveExpPercents() {
        final List<Integer> list = ids("DefenseExpWavePercent");
        if (list.isEmpty()) {
            return new int[0];
        }
        final int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) {
            out[i] = list.get(i);
        }
        return out;
    }

    private List<Integer> ids(String key) {
        final List<Integer> out = new ArrayList<>();
        if (!ctx.config().has(key)) {
            return out;
        }
        for (String s : ctx.config().getList(key)) {
            try {
                out.add(Integer.parseInt(s.trim()));
            } catch (NumberFormatException e) {
                ctx.log().warn(key + ": '" + s + "' is not a number");
            }
        }
        return out;
    }

    private void say(Run r, String key, Object... args) {
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline()) {
                p.sendMessage(t(p, key, args));
            }
        }
    }

    /**
     * Stock drops inside a defense instance are replaced by {@link #pay}. Keyed by the instance, not only by the tracked
     * wave mobs: leaders such as Ol Mahum Commander spawn their stock minions (not tracked), and those dropped adena on the
     * ground.
     */
    List<org.l2jmobius.gameserver.entity.item.holders.ItemHolder> swallow(Creature victim) {
        if (victim == null) {
            return null;
        }
        if (tracked.contains(victim.getObjectId())) {
            return List.of();
        }
        final int inst = victim.getInstanceId();
        if (inst > 0) {
            for (Run r : all) {
                if (r.instanceId == inst) {
                    return List.of();
                }
            }
        }
        return null;
    }

    boolean locked(Item item) {
        return (item != null) && lockedItems.contains(item.getObjectId());
    }

    private void adopt(Member m, Player p) {
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        // Start the run without leftover lobby / previous-match buffs (BD/SWS/PP rebuff on hold).
        p.stopAllEffects();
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
        final int start = ctx.config().getInt("DefenseStartLevel");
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
        setAdena(p, ctx.config().getInt("DefenseStartAdena"));
        if (m.bot) {
            p.removeStatsOwner(BOT_WEIGHT_OWNER);
            p.addStatFunc(new FuncMul(Stat.WEIGHT_LIMIT, 0x50, BOT_WEIGHT_OWNER, 10.0, null));
            p.refreshOverloaded();
            promote(p, m.goal);
            m.botGrade = -1;
            upgradeBotGear(m, p);
            maintainBotConsumables(m, p);
        } else {
            giveStarterKit(p, saved);
            p.storeMe();
        }
        ArenaLoadout.restore(p);
        p.refreshExpertisePenalty();
        p.refreshOverloaded();
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
    }

    /** Crash-safe lobby snapshot stored in mod_arena_defense_stash before clearing inventory. */
    private void stashToDb(Player p, Saved saved) {
        final StringBuilder hennas = new StringBuilder();
        for (int i = 0; i < saved.hennas.length; i++) {
            if (i > 0) {
                hennas.append(',');
            }
            hennas.append(saved.hennas[i]);
        }
        final StringBuilder shortcuts = new StringBuilder();
        for (int[] sc : saved.shortcuts) {
            if (shortcuts.length() > 0) {
                shortcuts.append(';');
            }
            shortcuts.append(sc[0]).append(',').append(sc[1]).append(',').append(sc[2]).append(',').append(sc[3]).append(',').append(sc[4]);
        }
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
        final String tbl = ctx.db().table("defense_stash");
        try {
            ctx.db().update(
                "INSERT INTO " + tbl + " (char_id, level, class_id, base_class, exp, sp, adena, death_penalty, hennas, shortcuts, items, saved_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE level=VALUES(level), class_id=VALUES(class_id), base_class=VALUES(base_class), exp=VALUES(exp), sp=VALUES(sp), adena=VALUES(adena), death_penalty=VALUES(death_penalty), hennas=VALUES(hennas), shortcuts=VALUES(shortcuts), items=VALUES(items), saved_at=VALUES(saved_at)",
                p.getObjectId(), saved.snap.level(), saved.snap.classId(), saved.snap.baseClass(), saved.snap.exp(), saved.snap.sp(), saved.snap.adena(), saved.snap.deathPenalty(),
                hennas.toString(), shortcuts.toString(), items.toString(), System.currentTimeMillis());
        } catch (SQLException e) {
            throw new IllegalStateException("defense stash save failed for " + p.getName() + ": " + e.getMessage(), e);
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

    private void giveStarterKit(Player p, Saved saved) {
        final boolean mage = p.isMageClass();
        final int variant = Math.floorMod(p.getObjectId(), 8);
        final int[] armor = pickArmor(mage ? BOT_ROBE_SETS : BOT_HEAVY_SETS, 0, variant);
        final int weapon = pickWeapon(mage ? BOT_MAGE_WEP_SETS : BOT_SWORD_SETS, 0, variant);
        for (int id : armor) {
            give(p, saved, id, 1, true);
        }
        give(p, saved, weapon, 1, true);
        for (int id : BOT_JEWELS[0]) {
            give(p, saved, id, 1, true);
        }
        final int shots = Math.max(500, ctx.config().getInt("DefenseShotCount"));
        final int shotId = mage ? BOT_SPIRITSHOT[0] : BOT_SOULSHOT[0];
        give(p, saved, shotId, shots, false);
        give(p, saved, BOT_HP_POTION, 30, false);
        give(p, saved, BOT_MP_POTION, 30, false);
        if (!p.getAutoSoulShot().contains(shotId)) {
            p.addAutoSoulShot(shotId);
            p.sendPacket(new ExAutoSoulShot(shotId, 1));
        }
        p.rechargeShots(true, true);
    }

    /** Called on player login: if the server crashed or player disconnected during Defense, restore their lobby stash cleanly. */
    synchronized void recoverOnLogin(Player p) {
        if ((p == null) || active(p)) {
            return;
        }
        if (restoreFromStash(p)) {
            module.toLobby(p);
            p.sendMessage("Ваш инвентарь и экипировка лобби восстановлены после выхода из Обороны.");
            ctx.log().info("defense stash recovered on login for " + p.getName());
        }
    }

    private record StashRow(int level, int classId, int baseClass, long exp, int sp, long adena, int deathPenalty, String hennas, String shortcuts, String items) {
    }

    private boolean restoreFromStash(Player p) {
        final String tbl = ctx.db().table("defense_stash");
        final Optional<StashRow> found;
        try {
            found = ctx.db().queryOne(
                "SELECT level, class_id, base_class, exp, sp, adena, death_penalty, hennas, shortcuts, items FROM " + tbl + " WHERE char_id = ?",
                rs -> new StashRow(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getLong(4), rs.getInt(5), rs.getLong(6), rs.getInt(7), rs.getString(8), rs.getString(9), rs.getString(10)),
                p.getObjectId());
        } catch (SQLException e) {
            ctx.log().warn("defense stash read failed for " + p.getName() + ": " + e.getMessage());
            return false;
        }
        if (found.isEmpty()) {
            return false;
        }
        final StashRow row = found.get();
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

        final Map<Integer, Integer> objMap = new HashMap<>();
        if ((row.items() != null) && !row.items().isEmpty()) {
            for (String entry : row.items().split(";")) {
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
                    if (count <= 0) {
                        continue;
                    }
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
                } catch (RuntimeException ex) {
                    ctx.log().warn("defense stash item restore skipped (" + entry + "): " + ex.getMessage());
                }
            }
        }
        if ((row.hennas() != null) && !row.hennas().isEmpty()) {
            for (String hs : row.hennas().split(",")) {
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
        if ((row.shortcuts() != null) && !row.shortcuts().isEmpty()) {
            for (String ss : row.shortcuts().split(";")) {
                final String[] f = ss.split(",");
                if (f.length < 5) {
                    continue;
                }
                try {
                    final int slot = Integer.parseInt(f[0]);
                    final int page = Integer.parseInt(f[1]);
                    final ShortcutType type = ShortcutType.values()[Integer.parseInt(f[2])];
                    int id = Integer.parseInt(f[3]);
                    final int level = Integer.parseInt(f[4]);
                    if (type == ShortcutType.ITEM) {
                        id = objMap.getOrDefault(id, id);
                    }
                    p.registerShortcut(new Shortcut(slot, page, type, id, level));
                } catch (RuntimeException ignored) {
                }
            }
        }
        try {
            ctx.db().update("DELETE FROM " + tbl + " WHERE char_id = ?", p.getObjectId());
        } catch (SQLException e) {
            ctx.log().warn("defense stash delete failed for " + p.getName() + ": " + e.getMessage());
        }
        p.removeStatsOwner(BOT_WEIGHT_OWNER);
        p.refreshExpertisePenalty();
        p.refreshOverloaded();
        ArenaLoadout.restore(p);
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
        p.storeMe();
        return true;
    }

    private void revert(Member m, Player p) {
        final Saved saved = m.saved;
        if (p == null) {
            return;
        }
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
        for (int[] e : saved.enchants) {
            final Item it = p.getInventory().getItemByObjectId(e[0]);
            if ((it != null) && (it.getEnchantLevel() != e[1])) {
                it.setEnchantLevel(e[1]);
            }
        }
        for (int id : saved.issued) {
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
        for (DefenseShop.Offer o : DefenseShop.list(DefenseShop.Kind.SHOT)) {
            if (p.getAutoSoulShot().contains(o.itemId())) {
                p.removeAutoSoulShot(o.itemId());
                p.sendPacket(new ExAutoSoulShot(o.itemId(), 0));
            }
        }
        for (int i = 0; i < saved.crystals.length; i++) {
            final int extra = countItem(p, 1458 + i) - saved.crystals[i];
            if (extra > 0) {
                p.destroyItemByItemId(ItemProcessType.DESTROY, 1458 + i, extra, null, false);
            }
        }
        final PlayerClass runClass = p.getPlayerClass();
        p.setPlayerClass(saved.snap.classId());
        p.setBaseClass(saved.snap.baseClass());
        ArenaLoadout.relearn(p, runClass);
        p.getStat().setLevel((byte) saved.snap.level());
        p.getStat().setExp(saved.snap.exp());
        p.getStat().setSp(saved.snap.sp());
        p.checkPlayerSkills();
        setPenalty(p, saved.snap.deathPenalty());
        setAdena(p, saved.snap.adena());
        for (int slot = 0; slot < saved.paper.length; slot++) {
            lockedItems.remove(saved.paper[slot]);
            if (saved.paper[slot] == 0) {
                continue;
            }
            final Item it = p.getInventory().getItemByObjectId(saved.paper[slot]);
            if ((it != null) && it.isEquipable() && !it.isEquipped()) {
                p.useEquippableItem(it, true);
            }
        }
        for (int dye : saved.hennas) {
            if (dye == 0) {
                continue;
            }
            final Henna henna = HennaData.getInstance().getHenna(dye);
            if (henna != null) {
                p.addHenna(henna);
            }
        }
        for (int[] b : saved.shortcuts) {
            p.registerShortcut(new Shortcut(b[0], b[1], ShortcutType.values()[b[2]], b[3], b[4]));
        }
        p.removeStatsOwner(BOT_WEIGHT_OWNER);
        p.refreshOverloaded();
        ArenaLoadout.restore(p);
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
        p.storeMe();
    }

    private void pay(Npc npc) {
        Run run = null;
        for (Run r : all) {
            if (r.mobIds.contains(npc.getObjectId())) {
                run = r;
                break;
            }
        }
        if (run == null) {
            return;
        }
        final List<Player> living = new ArrayList<>();
        for (Member m : run.members) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && !p.isDead() && (p.getInstanceId() == run.instanceId)) {
                living.add(p);
            }
        }
        if (living.isEmpty()) {
            return;
        }
        final int baseRate = ctx.config().getInt("DefenseExpRate");
        final int wavePct = DefenseProgress.wavePercent(Math.max(1, run.wave), waveExpPercents());
        final int rate = DefenseProgress.effectiveRate(baseRate, wavePct);
        final long exp = DefenseProgress.reward(Math.round(npc.getTemplate().getExp()), rate, living.size());
        final long sp = DefenseProgress.reward(Math.round(npc.getTemplate().getSP()), rate, living.size());
        final List<Player> realRecipients = new ArrayList<>();
        final List<Player> fallbackReal = new ArrayList<>();
        for (Member m : run.members) {
            if (m.bot) {
                continue;
            }
            final Player rp = World.getPlayer(m.id);
            if ((rp != null) && rp.isOnline() && (rp.getInstanceId() == run.instanceId)) {
                fallbackReal.add(rp);
                if (!rp.isDead()) {
                    realRecipients.add(rp);
                }
            }
        }
        final List<Player> adenaTargets = realRecipients.isEmpty() ? fallbackReal : realRecipients;
        if (!adenaTargets.isEmpty()) {
            final int w = Math.max(1, run.wave);
            final long base = 750L + (w * 600L) + ((long) w * w * 125L);
            double mult = 1.0;
            final int npcId = npc.getId();
            final int payTier = DefenseProgress.tier(w, tierFrom());
            if ((w == ctx.config().getInt("DefenseBossWave")) && band("DefenseBoss", payTier).contains(npcId)) {
                mult = 8.0;
            } else if (npc.isRaid() || (listed("DefenseMiniWaves", w) && band("DefenseMini", payTier).contains(npcId))) {
                mult = 4.0;
            } else if (run.runners.contains(npc.getObjectId())) {
                mult = 1.35;
            }
            final double jitter = 0.85 + (ThreadLocalRandom.current().nextDouble() * 0.30);
            final long pool = Math.max(250L, Math.round(base * mult * jitter));
            final long share = Math.max(1L, pool / adenaTargets.size());
            for (Player rp : adenaTargets) {
                rp.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, share), npc, true);
                countAdena(run, rp, share);
            }
        }
        for (Player p : living) {
            final int before = p.getLevel();
            if ((exp > 0) || (sp > 0)) {
                p.addExpAndSp(exp, sp, false);
            }
            if (p.getLevel() > before) {
                ArenaLoadout.relearn(p, null);
                final Member who = member(run, p.getObjectId());
                if ((who != null) && who.bot) {
                    promote(p, who.goal);
                    upgradeBotGear(who, p);
                    maintainBotConsumables(who, p);
                }
                p.sendSkillList();
                p.sendMessage(t(p, "arena.defense.level", p.getLevel()));
            }
        }
    }

    private static long adenaOf(Npc npc) {
        long sum = 0;
        final List<DropHolder> loose = npc.getTemplate().getDropList();
        if (loose != null) {
            for (DropHolder d : loose) {
                if (d.getItemId() == Inventory.ADENA_ID) {
                    sum += (d.getMin() + (long) d.getMax()) / 2;
                }
            }
        }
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

    private static int[] dyeCounts(Player p, int[] hennas) {
        final int[] counts = new int[hennas.length];
        for (int i = 0; i < hennas.length; i++) {
            counts[i] = hennas[i] == 0 ? 0 : countItem(p, dyeItem(hennas[i]));
        }
        return counts;
    }

    private static void trimDyes(Player p, int[] hennas, int[] before) {
        for (int i = 0; i < hennas.length; i++) {
            if (hennas[i] == 0) {
                continue;
            }
            final int itemId = dyeItem(hennas[i]);
            final int extra = countItem(p, itemId) - before[i];
            if (extra > 0) {
                p.destroyItemByItemId(ItemProcessType.DESTROY, itemId, extra, null, false);
            }
        }
    }

    private static int dyeItem(int dyeId) {
        final Henna henna = HennaData.getInstance().getHenna(dyeId);
        return henna == null ? 0 : henna.getDyeItemId();
    }

    private static int countItem(Player p, int itemId) {
        if (itemId <= 0) {
            return 0;
        }
        final Item it = p.getInventory().getItemByItemId(itemId);
        return it == null ? 0 : (int) Math.min(Integer.MAX_VALUE, it.getCount());
    }

    private void spawnShops(Run r) {
        final ArenaRules.Point at = ArenaRules.parsePoint(ctx.config().getString("DefenseShop"));
        final int step = ctx.config().getInt("DefenseShopStep");
        // Merchant, master, optional buffer, commandant — step along X so all stay reachable.
        final List<Integer> ids = new ArrayList<>();
        ids.add(MERCHANT_NPC_ID);
        ids.add(MASTER_NPC_ID);
        if (r.hasBuffer) {
            ids.add(BUFFER_NPC_ID);
        }
        ids.add(DefenseCommand.COMMANDANT);
        for (int i = 0; i < ids.size(); i++) {
            final int npcId = ids.get(i);
            final Npc n = Quest.addSpawn(npcId, at.x() + (i * step), at.y(), at.z(), at.heading(), false, 0, false, r.instanceId);
            if (n == null) {
                ctx.log().warn("defense shop npc did not spawn: " + npcId);
                continue;
            }
            n.setRandomWalking(false);
            r.shops.add(n);
        }
    }

    /** Merchant (GM Shop), class master, and optional buffer. Open for the whole run, including a wave. */
    synchronized void shop(Npc npc, Player p, String command) {
        final Run r = runs.get(p.getObjectId());
        if ((r == null) || (p.getInstanceId() != r.instanceId) || (npc == null)) {
            return;
        }
        if (p.isDead()) {
            p.sendMessage(t(p, "arena.defense.shop.dead"));
            return;
        }
        if (npc.getId() == BUFFER_NPC_ID) {
            if (!r.hasBuffer) {
                return;
            }
            buffer(npc, p, r, command);
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String what = a.length > 1 ? a[1] : "main";
        try {
            switch (what) {
                case "class" -> {
                    if (a.length >= 3) {
                        changeRunClass(npc, p, Integer.parseInt(a[2]));
                    } else {
                        classPage(npc, p);
                    }
                }
                case "buff" -> {
                    // Master no longer buffs; only the optional buffer NPC. Ignore stray bypasses.
                }
                default -> page(npc, p, a);
            }
        } catch (RuntimeException e) {
            page(npc, p, new String[] { "defense", "main" });
        }
    }

    private void page(Npc npc, Player p, String[] a) {
        if (npc.getId() == MASTER_NPC_ID) {
            classPage(npc, p);
            return;
        }
        if (npc.getId() == BUFFER_NPC_ID) {
            return;
        }
        merchantMain(npc, p);
    }

    /** Optional buffer NPC: free Loadouts packs for {@code DefenseBuffSeconds} (default 1 hour). */
    private void buffer(Npc npc, Player p, Run r, String command) {
        if ((npc == null) || (npc.getId() != BUFFER_NPC_ID) || !r.hasBuffer) {
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String what = a.length > 1 ? a[1] : "main";
        if ("buff".equals(what) && (a.length >= 3)) {
            buffFromBuffer(npc, p, a[2]);
            return;
        }
        bufferPage(npc, p);
    }

    private void bufferPage(Npc npc, Player p) {
        final StringBuilder sb = html(t(p, "arena.defense.buffer"));
        sb.append(t(p, "arena.defense.buffer.help")).append("<br><br>");
        final String bp = bp(npc);
        link(sb, bp, "buff WARRIOR", t(p, "arena.defense.shop.warrior"));
        link(sb, bp, "buff DAGGER_ARCHER", t(p, "arena.defense.shop.archer"));
        link(sb, bp, "buff MAGE", t(p, "arena.defense.shop.mage"));
        send(npc, p, sb);
    }

    private void buffFromBuffer(Npc npc, Player p, String profile) {
        if (npc.getId() != BUFFER_NPC_ID) {
            return;
        }
        final Loadouts.Profile pr;
        try {
            pr = Loadouts.Profile.valueOf(profile);
        } catch (IllegalArgumentException e) {
            return;
        }
        applyBuff(npc, p, Loadouts.buffs(pr), ArenaBuffs.seconds(ctx.config().getInt("DefenseBuffSeconds")));
        p.sendMessage(t(p, "arena.defense.shop.buff"));
        bufferPage(npc, p);
    }

    /** Loadouts pack via Mobius {@code applyEffects(..., abnormalTime)}. */
    private static void applyBuff(Creature caster, Creature target, int[][] pack, int seconds) {
        if ((caster == null) || (target == null) || (pack == null)) {
            return;
        }
        for (int[] b : pack) {
            if ((b == null) || (b.length < 2)) {
                continue;
            }
            final Skill s = SkillData.getInstance().getSkill(b[0], b[1]);
            if (s != null) {
                s.applyEffects(caster, target, false, seconds);
            }
        }
    }

    /** The merchant is the standard Mobius GM shop, paid with run adena (ArenaShop.handleDefense). */
    private void merchantMain(Npc npc, Player p) {
        if (gmShop != null) {
            gmShop.handleDefense(p, ArenaShop.PAID);
        }
    }

    /** Paid GM shop: the player is alive in his run, inside its instance, with his lobby gear stashed. Any thread. */
    boolean shopOpen(Player p) {
        final Run r = (p == null) ? null : runs.get(p.getObjectId());
        if ((r == null) || (r.phase == Phase.END) || p.isDead() || (p.getInstanceId() != r.instanceId)) {
            return false;
        }
        for (Member m : new ArrayList<>(r.members)) {
            if ((m.id == p.getObjectId()) && !m.bot) {
                return m.saved != null;
            }
        }
        return false;
    }

    /** An item bought in the paid GM shop is a run item, like everything the run gives (locked, taken back at the end). */
    synchronized void markBought(Player p, Item it) {
        final Member m = member(p);
        if ((m == null) || (m.saved == null) || (it == null)) {
            return;
        }
        m.saved.issued.add(it.getObjectId());
        lockedItems.add(it.getObjectId());
    }

    private void classPage(Npc npc, Player p) {
        final StringBuilder sb = html(t(p, "arena.defense.master"));
        sb.append(t(p, "arena.defense.shop.now", DefenseShop.className(p.getPlayerClass().getId()), p.getLevel())).append("<br><br>");
        final String bp = bp(npc);
        final List<Integer> next = DefenseShop.offered(p.getPlayerClass().getId(), p.getLevel());
        if (next.isEmpty()) {
            sb.append(t(p, "arena.defense.shop.noclass")).append("<br>");
        } else {
            sb.append(t(p, "arena.defense.shop.classTitle")).append("<br>");
            for (int id : next) {
                link(sb, bp, "class " + id, DefenseShop.className(id));
            }
        }
        send(npc, p, sb);
    }

    private void changeRunClass(Npc npc, Player p, int classId) {
        if (npc.getId() != MASTER_NPC_ID) {
            return;
        }
        if (!DefenseShop.offered(p.getPlayerClass().getId(), p.getLevel()).contains(classId)) {
            p.sendMessage(t(p, "arena.defense.shop.noclass"));
            classPage(npc, p);
            return;
        }
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        final PlayerClass old = p.getPlayerClass();
        p.setPlayerClass(classId);
        p.setBaseClass(classId);
        ArenaLoadout.relearn(p, old);
        p.checkPlayerSkills();
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
        p.sendMessage(t(p, "arena.defense.shop.class", DefenseShop.className(classId)));
        classPage(npc, p);
    }

    private Member member(Player p) {
        final Run r = runs.get(p.getObjectId());
        if (r == null) {
            return null;
        }
        for (Member m : r.members) {
            if (m.id == p.getObjectId()) {
                return m;
            }
        }
        return null;
    }

    private int[] ints(String key, int n) {
        final int[] out = new int[n];
        final List<String> raw = ctx.config().getList(key);
        for (int i = 0; (i < n) && (i < raw.size()); i++) {
            if (!raw.get(i).isBlank()) {
                out[i] = Integer.parseInt(raw.get(i).trim());
            }
        }
        return out;
    }

    private static String bp(Npc npc) {
        return "bypass -h defense remote " + npc.getId() + " ";
    }

    private static StringBuilder html(String title) {
        final StringBuilder sb = new StringBuilder("<html><title>").append(title).append("</title><body>");
        sb.append("<center><font color=\"LEVEL\">").append(title).append("</font></center><br>");
        return sb;
    }

    private static void link(StringBuilder sb, String bp, String action, String label) {
        sb.append("<a action=\"").append(bp).append(action).append("\">").append(label).append("</a><br>");
    }

    private void send(Npc npc, Player p, StringBuilder sb) {
        sb.append("</body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(0);
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    private static String itemName(int id) {
        final org.l2jmobius.gameserver.entity.item.ItemTemplate template = ItemData.getInstance().getTemplate(id);
        return template == null ? String.valueOf(id) : template.getName();
    }

    private static String money(long n) {
        final String s = Long.toString(Math.max(0, n));
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if ((i > 0) && (((s.length() - i) % 3) == 0)) {
                sb.append(' ');
            }
            sb.append(s.charAt(i));
        }
        return sb.toString();
    }

    private void orderGuards(Run r, long now) {
        r.guards.removeIf(n -> {
            if ((n == null) || n.isDead() || !n.isSpawned()) {
                if (n != null) {
                    r.freeGuards.remove(n.getObjectId());
                    guardPost.remove(n.getObjectId());
                    if (n.isSpawned()) {
                        n.deleteMe();
                    }
                }
                return true;
            }
            return false;
        });
        if (r.phase != Phase.FIGHT) {
            for (Npc n : r.guards) {
                if ((n == null) || n.isDead() || !n.isSpawned()) {
                    continue;
                }
                final Location post = guardPost.get(n.getObjectId());
                if (post != null) {
                    final long dx = (long) post.getX() - n.getX();
                    final long dy = (long) post.getY() - n.getY();
                    if ((((dx * dx) + (dy * dy)) > (140L * 140L)) && !n.isMoving()) {
                        n.getAI().setIntentionMoveTo(post);
                    }
                }
            }
            return;
        }
        for (Npc n : new ArrayList<>(r.guards)) {
            try {
                if ((n == null) || n.isDead() || !n.isSpawned() || !n.isAttackable()) {
                    continue;
                }
                if (n.getSpawn() != null) {
                    n.getSpawn().setXYZ(n.getX(), n.getY(), n.getZ());
                }
                if (!n.isRunning()) {
                    n.setRunning();
                }
                final int role = DefenseCommand.roleOf(n.getId());
                if (role == DefenseCommand.HEALER) {
                    final Creature hurt = wounded(r, n);
                    final long next = r.healAt.getOrDefault(n.getObjectId(), 0L);
                    if ((hurt != null) && (now >= next)) {
                        final Skill heal = SkillData.getInstance().getSkill(1217, healLevel(DefenseCommand.tierOf(n.getId())));
                        if (heal != null) {
                            heal.applyEffects(n, hurt);
                        }
                        r.healAt.put(n.getObjectId(), now + 8000L);
                        continue;
                    }
                }
                final Attackable atk = n.asAttackable();
                if (n.getAI().getIntention() == Intention.ATTACK) {
                    final WorldObject curObj = n.getAI().getAttackTarget();
                    if ((curObj instanceof Npc curMob) && !curMob.isDead() && curMob.isSpawned() && r.mobIds.contains(curMob.getObjectId()) && (dist2(n, curMob) <= (1400L * 1400L))) {
                        if ((role == DefenseCommand.MAGE) && !n.isCastingNow() && (dist2(n, curMob) < (700L * 700L))) {
                            final Skill blaze = SkillData.getInstance().getSkill(4087, mageLevel(DefenseCommand.tierOf(n.getId())));
                            if (blaze != null) {
                                n.setTarget(curMob);
                                n.doCast(blaze);
                            }
                        }
                        continue;
                    }
                    if ((curObj instanceof Player curRaider) && raiderOf.containsKey(curRaider.getObjectId()) && !curRaider.isDead()
                        && (curRaider.getInstanceId() == r.instanceId) && (dist2(n, curRaider) <= (1400L * 1400L))) {
                        continue;
                    }
                    if (curObj instanceof Creature cur) {
                        atk.stopHating(cur);
                    }
                }
                final Player raider = nearestRaider(r, n);
                if ((raider != null) && (dist2(n, raider) <= (1400L * 1400L))) {
                    engage(atk, raider);
                    continue;
                }
                final Npc mob = nearestMob(r, n);
                if ((mob != null) && !mob.isDead() && (dist2(n, mob) <= (1400L * 1400L))) {
                    engage(atk, mob);
                    if ((role == DefenseCommand.MAGE) && !n.isCastingNow() && (dist2(n, mob) < (700L * 700L))) {
                        final Skill blaze = SkillData.getInstance().getSkill(4087, mageLevel(DefenseCommand.tierOf(n.getId())));
                        if (blaze != null) {
                            n.setTarget(mob);
                            n.doCast(blaze);
                        }
                    }
                    continue;
                }
                final Location post = guardPost.get(n.getObjectId());
                if (post != null) {
                    final long dx = (long) post.getX() - n.getX();
                    final long dy = (long) post.getY() - n.getY();
                    if ((((dx * dx) + (dy * dy)) > (150L * 150L)) && !n.isMoving()) {
                        n.getAI().setIntentionMoveTo(post);
                    }
                }
            } catch (RuntimeException e) {
                ctx.log().warn("defense guard: " + e.getMessage());
            }
        }
    }

    private static int healLevel(int tier) {
        return switch (tier) {
            case 0 -> 7;
            case 1 -> 14;
            default -> 22;
        };
    }

    private static int mageLevel(int tier) {
        return switch (tier) {
            case 0 -> 6;
            case 1 -> 7;
            default -> 10;
        };
    }

    private Npc nearestMob(Run r, Npc from) {
        Npc best = null;
        long bestD = Long.MAX_VALUE;
        for (Npc mob : r.mobs) {
            if ((mob == null) || mob.isDead() || !mob.isSpawned()) {
                continue;
            }
            final long d = dist2(from, mob);
            if (d < bestD) {
                bestD = d;
                best = mob;
            }
        }
        return best;
    }

    private Player nearestRaider(Run r, Npc from) {
        Player best = null;
        long bestD = Long.MAX_VALUE;
        for (Member m : r.raiders) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || p.isDead() || (p.getInstanceId() != r.instanceId)) {
                continue;
            }
            final long d = dist2(from, p);
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    /** Lowest HP ratio under 90 percent, players and guards, within 1500. */
    private Creature wounded(Run r, Npc healer) {
        Creature best = null;
        double worst = 0.9;
        for (Member m : r.members) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || p.isDead() || (p.getInstanceId() != r.instanceId) || (dist2(healer, p) > (1500L * 1500L))) {
                continue;
            }
            final double ratio = p.getCurrentHp() / Math.max(1, p.getMaxHp());
            if (ratio < worst) {
                worst = ratio;
                best = p;
            }
        }
        for (Npc g : r.guards) {
            if ((g == null) || g.isDead() || (g == healer) || (dist2(healer, g) > (1500L * 1500L))) {
                continue;
            }
            final double ratio = g.getCurrentHp() / Math.max(1, g.getMaxHp());
            if (ratio < worst) {
                worst = ratio;
                best = g;
            }
        }
        return best;
    }

    /** Commandant: crystal repair and hired guards only. Open for the whole run. */
    synchronized void command(Npc npc, Player p, String command) {
        final Run r = runs.get(p.getObjectId());
        if ((r == null) || (p.getInstanceId() != r.instanceId) || (npc == null) || (npc.getId() != DefenseCommand.COMMANDANT)) {
            return;
        }
        if (!DefenseCommand.open(p.isDead())) {
            p.sendMessage(t(p, "arena.defense.shop.dead"));
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String what = a.length > 1 ? a[1] : "main";
        try {
            switch (what) {
                case "crystal" -> repairCrystal(npc, p, r);
                case "hire" -> {
                    if (a.length >= 4) {
                        hire(npc, p, r, Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                    } else {
                        hirePage(npc, p, r);
                    }
                }
                default -> commandMain(npc, p, r);
            }
        } catch (RuntimeException e) {
            commandMain(npc, p, r);
        }
    }

    private void commandMain(Npc npc, Player p, Run r) {
        final StringBuilder sb = html(t(p, "arena.defense.commandant"));
        sb.append(t(p, "arena.defense.yard.greet")).append("<br><br>");
        final String bp = bp(npc);
        link(sb, bp, "crystal", t(p, "arena.defense.yard.crystal", money(ctx.config().getInt("DefenseCrystalRepair"))));
        link(sb, bp, "hire", hireLabel(p, r));
        send(npc, p, sb);
    }

    /** Hire line: "{n} of {limit}" or "{n} (no limit)" when the run has the buffer NPC. */
    private String hireLabel(Player p, Run r) {
        final int living = livingGuards(r);
        if (DefenseCommand.unlimitedGuards(r.hasBuffer)) {
            return t(p, "arena.defense.yard.hireOpen", living);
        }
        return t(p, "arena.defense.yard.hire", living, ctx.config().getInt("DefenseGuardLimit"));
    }

    private void repairCrystal(Npc npc, Player p, Run r) {
        final Npc crystal = goal(r);
        if ((crystal == null) || crystal.isDead() || (crystal.getCurrentHp() >= (crystal.getMaxHp() - 1))) {
            p.sendMessage(t(p, "arena.defense.yard.full"));
            commandMain(npc, p, r);
            return;
        }
        if (!charge(p, ctx.config().getInt("DefenseCrystalRepair"))) {
            return;
        }
        crystal.setCurrentHp(crystal.getMaxHp());
        crystal.broadcastStatusUpdate();
        p.sendMessage(t(p, "arena.defense.yard.done"));
        commandMain(npc, p, r);
    }

    private void hirePage(Npc npc, Player p, Run r) {
        final StringBuilder sb = html(t(p, "arena.defense.yard.hireTitle"));
        sb.append(hireLabel(p, r)).append("<br><br>");
        final String bp = bp(npc);
        final int[] price = ints("DefenseGuardPrice", 3);
        final String[] roles = { "arena.defense.yard.tank", "arena.defense.yard.archer", "arena.defense.yard.mage", "arena.defense.yard.healer" };
        for (int tier = 0; tier < 3; tier++) {
            sb.append(t(p, "arena.defense.yard.tier", tier + 1)).append(" - ").append(money(tier < price.length ? price[tier] : 0)).append("<br>");
            for (int role = 0; role < DefenseCommand.ROLES; role++) {
                link(sb, bp, "hire " + tier + " " + role, t(p, roles[role]));
            }
        }
        link(sb, bp, "main", t(p, "arena.defense.shop.back"));
        send(npc, p, sb);
    }

    private void hire(Npc npc, Player p, Run r, int tier, int role) {
        if ((tier < 0) || (tier > 2) || (role < 0) || (role >= DefenseCommand.ROLES)) {
            return;
        }
        final int limit = DefenseCommand.hireLimit(ctx.config().getInt("DefenseGuardLimit"), r.hasBuffer);
        if (!DefenseCommand.canHire(livingGuards(r), limit)) {
            p.sendMessage(t(p, "arena.defense.yard.limit", ctx.config().getInt("DefenseGuardLimit")));
            hirePage(npc, p, r);
            return;
        }
        final int[] price = ints("DefenseGuardPrice", 3);
        final int cost = tier < price.length ? price[tier] : 0;
        if (!charge(p, cost)) {
            return;
        }
        final ArenaRules.Point at = ArenaRules.parsePoint(ctx.config().getString("DefenseShop"));
        // Spread posts in a grid so many hires (buffer run, no cap) do not stack on one tile.
        final int slot = livingGuards(r);
        final int col = slot % 10;
        final int row = slot / 10;
        final Npc hired = spawnGuard(r, DefenseCommand.guardId(tier, role), at.x() + 40 + (col * 30), at.y() + 40 + (row * 40), at.z(), at.heading(), tier, false);
        if (hired == null) {
            p.addAdena(ItemProcessType.REWARD, cost, npc, false);
            p.sendMessage(t(p, "arena.defense.fail"));
            return;
        }
        p.sendMessage(t(p, "arena.defense.yard.done"));
        hirePage(npc, p, r);
    }

    /**
     * Once per run, when the yard crystal falls: one Shieldbearer/Archer/Mage/Healer of tier I near the hall crystal.
     * Free of the hire limit; {@link #orderGuards} still drives them.
     */
    private void spawnYardReinforcements(Run r) {
        if ((r == null) || r.yardReinforced || (r.phase == Phase.END)) {
            return;
        }
        r.yardReinforced = true;
        final ArenaRules.Point hall = ArenaRules.parsePoint(ctx.config().getString("DefenseCrystal"));
        final int tier = DefenseCommand.reinforcementTier();
        int i = 0;
        for (int role : DefenseCommand.reinforcementRoles()) {
            final int ox = hall.x() + 60 + (i * 40);
            final int oy = hall.y() + 60;
            spawnGuard(r, DefenseCommand.guardId(tier, role), ox, oy, hall.z(), hall.heading(), tier, true);
            i++;
        }
        ctx.log().info("defense: " + r.name + " yard down — spawned " + DefenseCommand.reinforcementRoles().length + " free tier-" + (tier + 1) + " guards at hall crystal");
        say(r, "arena.defense.yard.reinforce");
    }

    /** Spawns one guard, applies tier mul, registers post + list. {@code free} = outside DefenseGuardLimit. */
    private Npc spawnGuard(Run r, int npcId, int x, int y, int z, int heading, int tier, boolean free) {
        final Npc hired = Quest.addSpawn(npcId, x, y, z, heading, false, 0, false, r.instanceId);
        if ((hired == null) || !hired.isAttackable()) {
            ctx.log().warn("defense guard did not spawn: " + npcId);
            return null;
        }
        final int[] hpMul = ints("DefenseGuardHpMul", 3);
        final int[] atkMul = ints("DefenseGuardAtkMul", 3);
        final double hp = (tier < hpMul.length ? Math.max(1, hpMul[tier]) : 100) / 100.0;
        final double atk = (tier < atkMul.length ? Math.max(1, atkMul[tier]) : 100) / 100.0;
        if (Math.abs(hp - 1) > 0.01) {
            hired.addStatFunc(new FuncMul(Stat.MAX_HP, 0x50, hired, hp, null));
        }
        if (Math.abs(atk - 1) > 0.01) {
            hired.addStatFunc(new FuncMul(Stat.POWER_ATTACK, 0x50, hired, atk, null));
            hired.addStatFunc(new FuncMul(Stat.MAGIC_ATTACK, 0x50, hired, atk, null));
        }
        hired.setCurrentHp(hired.getMaxHp());
        hired.setCurrentMp(hired.getMaxMp());
        hired.setAutoAttackable(true);
        prepareMob(hired);
        guardPost.put(hired.getObjectId(), new Location(hired.getX(), hired.getY(), hired.getZ()));
        r.guards.add(hired);
        if (free) {
            r.freeGuards.add(hired.getObjectId());
        }
        return hired;
    }

    private List<Door> lineDoors(Run r, boolean outer) {
        final java.util.Set<Integer> templates = outer ? r.outer : r.inner;
        final List<Door> out = new ArrayList<>();
        final Instance inst = InstanceManager.getInstance().getInstance(r.instanceId);
        if (inst == null) {
            return out;
        }
        for (Door door : inst.getDoors()) {
            if (templates.contains(door.getId())) {
                out.add(door);
            }
        }
        return out;
    }

    /** Living hired guards only (free yard reinforcements excluded from DefenseGuardLimit). */
    private static int livingGuards(Run r) {
        int n = 0;
        for (Npc g : r.guards) {
            if ((g != null) && !g.isDead() && g.isSpawned() && DefenseCommand.countsTowardLimit(r.freeGuards.contains(g.getObjectId()))) {
                n++;
            }
        }
        return n;
    }

    /** Charges run adena. A price of 0 is free. Too little adena sends the shop message and pays nothing. */
    private boolean charge(Player p, int cost) {
        if (cost < 0) {
            return false;
        }
        if (cost == 0) {
            return true;
        }
        if (cost > p.getAdena()) {
            p.sendMessage(t(p, "arena.defense.shop.broke"));
            return false;
        }
        p.reduceAdena(ItemProcessType.FEE, cost, null, false);
        return true;
    }

    /**
     * Empty seats up to the party size, when bots are on. The wave waits until they are in. A missing bot does not cancel the run.
     * @return how many were asked for
     */
    private int fillBots(Run r, Player leader, int allies) {
        if ((allies <= 0) || !ctx.config().getBoolean("DefenseBots")) {
            return 0;
        }
        final BotSupply supply = matches.bots;
        if ((supply == null) || !ctx.config().getBoolean("BotsEnabled")) {
            leader.sendMessage(t(leader, "arena.defense.noBots"));
            return 0;
        }
        final int room = ctx.config().getInt("BotMaxInWorld") - supply.inWorld();
        final int n = Math.min(allies, Math.max(0, room));
        if (n <= 0) {
            leader.sendMessage(t(leader, "arena.defense.noBots"));
            return 0;
        }
        r.botsComing = true;
        final Set<Integer> taken = new HashSet<>();
        for (Member m : r.members) {
            if (m.bot) {
                if (m.goal > 0) {
                    taken.add(m.goal);
                }
                continue;
            }
            final Player o = World.getPlayer(m.id);
            if (o != null) {
                final int goal = DefenseShop.thirdClassGoal(o.getPlayerClass().getId());
                if (goal > 0) {
                    taken.add(goal);
                }
            }
        }
        final List<Integer> classes = BotRules.defenseBots(n, r.members.size() + n, BotRules.defensePool(ctx.config().getString("BotClasses"), Loadouts.classes()), taken, ThreadLocalRandom.current());
        final ArenaRules.Point court = ArenaRules.parsePoint(ctx.config().getString("DefenseCourt"));
        supply.spawn(classes, court.x(), court.y(), court.z(), ctx.config().getInt("BotLevel"), bot -> {
        }, list -> {
            synchronized (this) {
                r.botsComing = false;
                if (!all.contains(r) || (r.phase == Phase.END)) {
                    for (Player b : list) {
                        supply.despawn(b);
                    }
                    return;
                }
                int slot = r.members.size();
                for (Player b : list) {
                    final Member m = new Member(b, slot++, true);
                    m.goal = b.getPlayerClass().getId();
                    r.members.add(m);
                    runs.put(b.getObjectId(), r);
                    enter(r, b, m.slot, true);
                    try {
                        adopt(m, b);
                    } catch (RuntimeException e) {
                        ctx.log().warn("defense bot adopt failed: " + e.getMessage());
                        runs.remove(b.getObjectId());
                        r.members.remove(m);
                        supply.despawn(b);
                        continue;
                    }
                    supply.markDefense(b, r.instanceId, Set.of(), Set.of(), false);
                }
                makeParty(r, leader);
                ctx.log().info("defense: " + list.size() + " bots joined " + r.name);
            }
        });
        return n;
    }

    /** Players and bots of the run in one party, led by the starter. */
    private void makeParty(Run r, Player leader) {
        final List<Player> online = new ArrayList<>();
        for (Member m : r.members) {
            final Player o = World.getPlayer(m.id);
            if ((o != null) && o.isOnline()) {
                online.add(o);
            }
        }
        if ((online.size() < 2) || (leader == null) || !leader.isOnline()) {
            return;
        }
        Party party = leader.getParty();
        if (party == null) {
            party = new Party(leader, PartyDistributionType.FINDERS_KEEPERS);
            leader.setParty(party);
        }
        for (Player o : online) {
            if ((o == leader) || (o.getParty() == party)) {
                continue;
            }
            if (o.isInParty()) {
                o.leaveParty();
            }
            o.joinParty(party);
        }
    }

    /**
     * Allied bots stay on Defense marks (mobs and/or raider rivals) so party commands / gather survive when
     * only raiders remain — switching to PvP {@link BotSupply#mark} dropped orders and cleared state.
     */
    private void markBots(Run r) {
        final BotSupply supply = matches.bots;
        if (supply == null) {
            return;
        }
        markRaiders(r);
        final Set<Integer> mobs = new HashSet<>();
        for (Npc n : r.mobs) {
            if ((n != null) && n.isSpawned() && !n.isDead()) {
                mobs.add(n.getObjectId());
            }
        }
        final Set<Integer> raiderIds = new HashSet<>();
        for (Member m : r.raiders) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && !p.isDead() && (p.getInstanceId() == r.instanceId)) {
                raiderIds.add(p.getObjectId());
            }
        }
        final boolean waveFight = (r.phase == Phase.FIGHT);
        // Living targets only — empty mid-wave (pending spawns) must not clear Phase.FIGHT for songs/dances.
        final boolean fight = waveFight && (!mobs.isEmpty() || !raiderIds.isEmpty());
        for (Member m : r.members) {
            if (!m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline()) {
                if (!p.isDead()) {
                    if (DefenseShop.stepToward(p.getPlayerClass().getId(), m.goal, p.getLevel()) > 0) {
                        promote(p, m.goal);
                    }
                    upgradeBotGear(m, p);
                    maintainBotConsumables(m, p);
                }
                supply.markDefense(p, r.instanceId, mobs, raiderIds, fight && !p.isDead(), waveFight && !p.isDead());
            }
        }
    }

    /** Put the olympiad noble back, then log the bot out. Never the lobby. */
    private void releaseBot(Member m, Player p) {
        if (p != null) {
            if (p.isDead()) {
                p.doRevive();
            }
            try {
                revert(m, p);
            } catch (RuntimeException e) {
                ctx.log().warn("defense bot revert failed: " + e.getMessage());
            }
        }
        final BotSupply supply = matches.bots;
        if ((supply == null) || (p == null)) {
            return;
        }
        supply.unmark(p.getObjectId());
        supply.despawn(p);
    }

    /** A bot takes every class step its level already allows, along the line of its third class. */
    private boolean promote(Player p, int goal) {
        boolean changed = false;
        for (int i = 0; i < 4; i++) {
            final int next = DefenseShop.stepToward(p.getPlayerClass().getId(), goal, p.getLevel());
            if (next <= 0) {
                break;
            }
            if (p.hasSummon()) {
                p.getSummon().unSummon(p);
            }
            final PlayerClass old = p.getPlayerClass();
            p.setPlayerClass(next);
            p.setBaseClass(next);
            ArenaLoadout.relearn(p, old);
            p.checkPlayerSkills();
            changed = true;
        }
        if (changed) {
            p.refreshExpertisePenalty();
            p.refreshOverloaded();
            p.sendSkillList();
            p.sendPacket(new ShortcutInit(p));
            p.broadcastUserInfo();
        }
        return changed;
    }

    // Multi-variant XML-verified Interlude sets per grade [D=0, C=1, B=2, A=3, S=4][variant] so bots in one party look distinct.
    static final int[][][] BOT_HEAVY_SETS = {
        { { 58, 59, 47, 63, 2426 }, { 352, 2378, 2411, 2449, 2425 } },
        { { 356, 2414, 2462, 2438 }, { 60, 517, 64 }, { 354, 381, 2413, 2453, 2429 } },
        { { 2381, 5738, 5722, 2417 }, { 358, 2380, 5734, 5718, 2416 }, { 357, 383, 5726, 5710, 503 }, { 2376, 2379, 5730, 5714, 2415 } },
        { { 374, 5783, 5771, 2418 }, { 2383, 5786, 5774, 2419 }, { 365, 388, 5777, 5765, 512 }, { 2382, 5780, 5768, 547 } },
        { { 6373, 6374, 6375, 6376, 6378 } }
    };
    static final int[][][] BOT_LIGHT_SETS = {
        { { 395, 417, 2424 }, { 394, 416, 2446, 2422 } },
        { { 401, 2437 }, { 398, 418, 2455, 2431 }, { 400, 420, 2436 } },
        { { 2392, 5739, 5723, 2417 }, { 2391, 5735, 5719, 2416 }, { 2390, 5731, 5715, 2415 }, { 2384, 2388, 5727, 5711, 503 } },
        { { 2394, 5784, 5772, 2418 }, { 2395, 5787, 5775, 2419 }, { 2385, 2389, 5778, 5766, 512 }, { 2393, 5781, 5769, 547 } },
        { { 6379, 6380, 6381, 6382 } }
    };
    static final int[][][] BOT_ROBE_SETS = {
        { { 437, 470, 2450, 2426 }, { 436, 469, 2447, 2423 } },
        { { 442, 473, 2463 }, { 439, 471, 2454 }, { 441, 472, 2459 } },
        { { 2399, 2404, 5740, 5724, 2417 }, { 2398, 2403, 5736, 5720, 2416 }, { 2406, 5732, 5716, 2415 }, { 2397, 2402, 5728, 5712, 503 } },
        { { 2408, 5785, 5773, 2418 }, { 2409, 5788, 5776, 2419 }, { 2407, 5779, 5767, 512 }, { 2400, 2405, 5782, 5770, 547 } },
        { { 6383, 6384, 6385, 6386 } }
    };
    private static final int[][] BOT_JEWELS = {
        { 850, 850, 881, 881, 913 },
        { 857, 857, 888, 888, 919 },
        { 864, 864, 895, 895, 926 },
        { 862, 862, 893, 893, 924 },
        { 858, 858, 889, 889, 920 }
    };
    static final int[][] BOT_BOW_SETS = { { 280, 275 }, { 4822 }, { 4828, 284, 287 }, { 5611, 288, 289 }, { 7576, 7575 } };
    static final int[][] BOT_DAGGER_SETS = { { 225, 224 }, { 6358, 232 }, { 4778 }, { 5618, 235, 236 }, { 6590, 6367 } };
    static final int[][] BOT_MAGE_WEP_SETS = { { 178, 187, 188 }, { 6313, 200 }, { 7722, 148, 210 }, { 5643, 150, 151, 212, 213 }, { 6608, 6579, 6366 } };
    static final int[][] BOT_SWORD_SETS = { { 2499, 70, 129 }, { 6349, 135 }, { 4719, 79, 78, 142 }, { 5647, 80, 81, 2500 }, { 6581, 6364, 6365, 6370 } };
    /** Dual swords for BD / SWS by grade D..S (Interlude client ids). */
    static final int[][] BOT_DUAL_SETS = { { 2516 }, { 2572, 2559 }, { 2626 }, { 5706, 8938 }, { 6580 } };

    private static int[] pickArmor(int[][][] sets, int grade, int variant) {
        final int[][] g = sets[grade];
        return g[Math.floorMod(variant, g.length)];
    }

    private static int pickWeapon(int[][] sets, int grade, int variant) {
        final int[] g = sets[grade];
        return g[Math.floorMod(variant, g.length)];
    }
    private static final int[] BOT_SOULSHOT = { 1463, 1464, 1465, 1466, 1467 };
    private static final int[] BOT_SPIRITSHOT = { 3948, 3949, 3950, 3951, 3952 };
    private static final int[] BOT_ARROW = { 1341, 1342, 1343, 1344, 1345 };
    private static final int BOT_HP_POTION = 1539;
    private static final int BOT_MP_POTION = 728;

    private static int gradeForLevel(int level) {
        if (level >= 76) {
            return 4;
        }
        if (level >= 61) {
            return 3;
        }
        if (level >= 52) {
            return 2;
        }
        if (level >= 40) {
            return 1;
        }
        return 0;
    }

    private static boolean isArcherGoal(int goal) {
        return (goal == 92) || (goal == 102) || (goal == 109);
    }

    private static boolean isDaggerGoal(int goal) {
        return (goal == 93) || (goal == 101) || (goal == 108);
    }

    /** BD (107) and SWS (100) — dual swords, dances/songs. */
    private static boolean isDualGoal(int goal) {
        return (goal == BotRules.SPECTRAL_DANCER) || (goal == BotRules.SWORD_MUSE);
    }

    private static boolean isMageGoal(int goal) {
        return ((goal >= 94) && (goal <= 98)) || ((goal >= 103) && (goal <= 105)) || ((goal >= 110) && (goal <= 112)) || (goal == 115) || (goal == 116);
    }

    /** Upgrade a Defense bot's equipped armor, weapon, and jewelry whenever its level unlocks a higher grade (D..S). */
    private void upgradeBotGear(Member m, Player p) {
        if ((m == null) || !m.bot || (m.saved == null) || (p == null)) {
            return;
        }
        final int grade = gradeForLevel(p.getLevel());
        if (grade <= m.botGrade) {
            return;
        }
        // Remove previous Defense-issued equipable items so the bot stays cleanly geared at its current grade.
        for (int objId : new ArrayList<>(m.saved.issued)) {
            final Item it = p.getInventory().getItemByObjectId(objId);
            if ((it == null) || !it.isEquipable()) {
                continue;
            }
            if (it.isEquipped()) {
                p.getInventory().unEquipItemInSlot(it.getLocationSlot());
            }
            p.destroyItem(ItemProcessType.DESTROY, it, null, false);
            m.saved.issued.remove(Integer.valueOf(objId));
            lockedItems.remove(objId);
        }
        final int variant = m.slot;
        final int[] armor = pickArmor(isMageGoal(m.goal) ? BOT_ROBE_SETS : (isArcherGoal(m.goal) || isDaggerGoal(m.goal)) ? BOT_LIGHT_SETS : BOT_HEAVY_SETS, grade, variant);
        final int weapon = pickWeapon(isMageGoal(m.goal) ? BOT_MAGE_WEP_SETS : isArcherGoal(m.goal) ? BOT_BOW_SETS : isDaggerGoal(m.goal) ? BOT_DAGGER_SETS : isDualGoal(m.goal) ? BOT_DUAL_SETS : BOT_SWORD_SETS, grade, variant);
        for (int id : armor) {
            give(p, m.saved, id, 1, true);
        }
        give(p, m.saved, weapon, 1, true);
        for (int id : BOT_JEWELS[grade]) {
            give(p, m.saved, id, 1, true);
        }
        m.botGrade = grade;
        p.refreshExpertisePenalty();
        p.refreshOverloaded();
        p.broadcastUserInfo();
    }

    /** Keep Defense bots stocked with matching-grade shots, arrows (for archers), and HP/MP potions. */
    private void maintainBotConsumables(Member m, Player p) {
        if ((m == null) || !m.bot || (m.saved == null) || (p == null)) {
            return;
        }
        final int grade = Math.max(0, m.botGrade);
        // Drop shots and arrows of other grades: they weigh, and a stale auto-shot stays toggled on.
        for (int[] row : new int[][] { BOT_SOULSHOT, BOT_SPIRITSHOT, BOT_ARROW }) {
            for (int g = 0; g < row.length; g++) {
                if (g == grade) {
                    continue;
                }
                if (p.getAutoSoulShot().contains(row[g])) {
                    p.removeAutoSoulShot(row[g]);
                    p.sendPacket(new ExAutoSoulShot(row[g], 0));
                }
                final Item old = p.getInventory().getItemByItemId(row[g]);
                if (old != null) {
                    if (old.isEquipped()) {
                        p.getInventory().unEquipItemInSlot(old.getLocationSlot());
                    }
                    m.saved.issued.remove(Integer.valueOf(old.getObjectId()));
                    lockedItems.remove(old.getObjectId());
                    p.destroyItem(ItemProcessType.DESTROY, old, null, false);
                }
            }
        }
        final int shotCount = Math.max(500, ctx.config().getInt("DefenseShotCount"));
        final int shotId = isMageGoal(m.goal) ? BOT_SPIRITSHOT[grade] : BOT_SOULSHOT[grade];
        boolean changed = false;
        if (countItem(p, shotId) < 200) {
            give(p, m.saved, shotId, shotCount, false);
            changed = true;
        }
        if (!p.getAutoSoulShot().contains(shotId)) {
            p.addAutoSoulShot(shotId);
            p.sendPacket(new ExAutoSoulShot(shotId, 1));
            changed = true;
        }
        if (isArcherGoal(m.goal)) {
            final int arrowId = BOT_ARROW[grade];
            if (countItem(p, arrowId) < 200) {
                give(p, m.saved, arrowId, shotCount, false);
                changed = true;
            }
        }
        if (countItem(p, BOT_HP_POTION) < 10) {
            give(p, m.saved, BOT_HP_POTION, 20, false);
            changed = true;
        }
        if (countItem(p, BOT_MP_POTION) < 10) {
            give(p, m.saved, BOT_MP_POTION, 20, false);
            changed = true;
        }
        if (changed) {
            p.rechargeShots(true, true);
            p.refreshOverloaded();
        }
    }

    // ==================== Alt+B Community Board (Оборона) ====================

    /** NPC HTML bypasses (master / merchant / buffer / commandant) from inside the run — not Alt+B. */
    synchronized void remote(Player p, int npcId, String subCommand) {
        if ((p == null) || !p.isOnline()) {
            return;
        }
        final Run r = runs.get(p.getObjectId());
        if ((r == null) || (p.getInstanceId() != r.instanceId)) {
            return;
        }
        // Buff bypasses only work when this run spawned the buffer NPC.
        if ((npcId == BUFFER_NPC_ID) && !r.hasBuffer) {
            return;
        }
        final Npc target = findShop(r, npcId);
        if (target == null) {
            return;
        }
        if (npcId == DefenseCommand.COMMANDANT) {
            command(target, p, subCommand);
        } else {
            shop(target, p, subCommand);
        }
    }

    private static Npc findShop(Run r, int npcId) {
        if (npcId <= 0) {
            return null;
        }
        for (Npc n : r.shops) {
            if ((n != null) && (n.getId() == npcId)) {
                return n;
            }
        }
        return null;
    }

    synchronized void bbs(Player p, String command) {
        if ((p == null) || !p.isOnline()) {
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String act = a.length > 1 ? a[1] : "main";
        if ("top".equals(act)) {
            showTop(p);
            return;
        }
        final Run r = runs.get(p.getObjectId());
        if ((r == null) || (p.getInstanceId() != r.instanceId)) {
            CommunityBoardHandler.separateAndSend("<html><body><br><center><table width=610 border=0 bgcolor=\"000000\" cellpadding=10><tr><td align=center><font color=\"LEVEL\">Оборона крепости</font><br><font color=\"FFFFFF\">Вы сейчас не участвуете в Обороне.</font><br><br><a action=\"bypass _bbsdefense top\">Рекорды Обороны</a></td></tr></table></center></body></html>", p);
            return;
        }
        switch (act) {
            case "startwave" -> {
                if (((r.phase == Phase.WAIT) || (r.phase == Phase.BREAK)) && !r.botsComing) {
                    final long now = System.currentTimeMillis();
                    r.phaseEnds = now;
                    spawnWave(r, now);
                }
                showBbs(p, r);
            }
            case "leave" -> {
                leave(p);
                CommunityBoardHandler.separateAndSend("<html><body><br><center><table width=610 border=0 bgcolor=\"000000\" cellpadding=10><tr><td align=center><font color=\"LEVEL\">Оборона крепости</font><br><font color=\"FFFFFF\">Вы покинули Оборону. Экипировка лобби восстановлена.</font></td></tr></table></center></body></html>", p);
            }
            default -> showBbs(p, r);
        }
    }

    /** Alt+B during a run: statistics, next wave, leave. Shop/NPC shortcuts are not on this panel. */
    private void showBbs(Player p, Run r) {
        final boolean canStartNow = ((r.phase == Phase.WAIT) || (r.phase == Phase.BREAK)) && !r.botsComing;
        final StringBuilder sb = new StringBuilder(4096);
        sb.append("<html><body><br><center>");
        sb.append("<table width=610 border=0 cellspacing=0 cellpadding=6 bgcolor=\"000000\"><tr><td align=center><font color=\"LEVEL\">ОБОРОНА КРЕПОСТИ - СТАТИСТИКА ЗАБЕГА</font></td></tr></table>");
        sb.append("<img src=\"L2UI.SquareGray\" width=610 height=1><br>");
        sb.append("<table width=610 border=0 cellspacing=2 cellpadding=4 bgcolor=\"000000\">");
        sb.append("<tr><td width=175><font color=\"B09979\">Волна:</font></td><td><font color=\"LEVEL\">").append(r.wave).append(" / ").append(ctx.config().getInt("DefenseWaves")).append("</font></td></tr>");
        sb.append("<tr><td><font color=\"B09979\">Время в забеге:</font></td><td><font color=\"FFFFFF\">").append(duration(System.currentTimeMillis() - r.startedAt)).append("</font></td></tr>");
        sb.append("<tr><td><font color=\"B09979\">Всего убито мобов:</font></td><td><font color=\"FFFFFF\">").append(r.kills).append("</font></td></tr>");
        sb.append("<tr><td><font color=\"B09979\">Ворота:</font></td><td>").append(gateStatus(r, true)).append(" <font color=\"999999\">|</font> ").append(gateStatus(r, false)).append("</td></tr>");
        sb.append("<tr><td><font color=\"B09979\">Кристаллы:</font></td><td>").append(npcHp(r.yard)).append(" <font color=\"999999\">|</font> ").append(npcHp(r.crystal)).append("</td></tr>");
        sb.append("</table><img src=\"L2UI.SquareGray\" width=610 height=1><br>");
        scoreTable(sb, ranked(r), 610);
        sb.append("<br><table width=610 border=0 cellspacing=6 cellpadding=2 bgcolor=\"000000\">");
        if (canStartNow) {
            sb.append("<tr><td align=center><button value=\"Следующая волна\" action=\"bypass _bbsdefense startwave\" width=240 height=25 back=\"L2UI_ch3.Btn1_normalOn\" fore=\"L2UI_ch3.Btn1_normal\"></td></tr>");
        }
        sb.append("<tr><td align=center><button value=\"Выйти\" action=\"bypass _bbsdefense leave\" width=240 height=25 back=\"L2UI_ch3.Btn1_normalOn\" fore=\"L2UI_ch3.Btn1_normal\"></td></tr>");
        sb.append("</table></center></body></html>");
        CommunityBoardHandler.separateAndSend(sb.toString(), p);
    }

    private String gateStatus(Run r, boolean outer) {
        final List<Door> doors = lineDoors(r, outer);
        if (doors.isEmpty()) {
            return "<font color=\"AAAAAA\">Нет</font>";
        }
        long hp = 0;
        long max = 0;
        int closed = 0;
        for (Door d : doors) {
            if ((d != null) && !d.isDead()) {
                hp += (long) d.getCurrentHp();
                max += d.getMaxHp();
                if (!d.isOpen()) {
                    closed++;
                }
            }
        }
        if (max <= 0) {
            return "<font color=\"FF6666\">Разрушены</font>";
        }
        return (closed > 0 ? "<font color=\"66FF66\">Закрыты</font> " : "<font color=\"AAAAAA\">Открыты</font> ") + money(hp) + " / " + money(max) + " HP";
    }

    private static String npcHp(Npc n) {
        if ((n == null) || !n.isSpawned() || n.isDead()) {
            return "<font color=\"FF6666\">Разрушен</font>";
        }
        return "<font color=\"66FF66\">" + money((long) n.getCurrentHp()) + " / " + money(n.getMaxHp()) + " HP</font>";
    }

    synchronized void stopAll() {
        for (Run r : new ArrayList<>(all)) {
            end(r, "stop");
        }
    }

    private void end(Run r, String why) {
        if (!all.remove(r)) {
            return;
        }
        final boolean showSummary = "win".equals(why) || "crystal".equals(why);
        final boolean win = "win".equals(why);
        // Snapshot ranked scores BEFORE revert/clear so classes and levels reflect the run.
        final List<Score> finalRows = showSummary ? ranked(r) : List.of();
        for (Member m : r.members) {
            runs.remove(m.id, r);
        }
        final String key = switch (why) {
            case "crystal" -> "arena.defense.crystal";
            case "win" -> "arena.defense.win";
            default -> "arena.defense.end";
        };
        for (Member m : new ArrayList<>(r.members)) {
            final Player p = World.getPlayer(m.id);
            if (m.bot) {
                releaseBot(m, p);
                continue;
            }
            if ((p != null) && p.isOnline()) {
                if (p.isDead()) {
                    p.doRevive();
                }
                try {
                    revert(m, p);
                } catch (RuntimeException e) {
                    ctx.log().warn("defense revert failed: " + e.getMessage());
                }
                module.toLobby(p);
                p.sendMessage(t(p, key));
                if (win) {
                    grantWinReward(p);
                }
            }
        }
        r.members.clear();
        if (showSummary) {
            try {
                finish(r, win, finalRows);
            } catch (RuntimeException e) {
                ctx.log().warn("defense finish failed: " + e.getMessage());
            }
        }
        r.phase = Phase.END;
        cancelSpawnTask(r);
        releaseRaiders(r);
        for (Npc n : r.mobs) {
            if ((n != null) && n.isSpawned()) {
                n.deleteMe();
            }
        }
        r.mobs.clear();
        for (int id : r.mobIds) {
            tracked.remove(id);
            paid.remove(id);
            marched.remove(id);
            lateralSpread.remove(id);
        }
        r.mobIds.clear();
        r.runners.clear();
        for (Npc n : r.shops) {
            if ((n != null) && n.isSpawned()) {
                n.deleteMe();
            }
        }
        r.shops.clear();
        for (Npc n : r.guards) {
            if (n != null) {
                guardPost.remove(n.getObjectId());
                r.freeGuards.remove(n.getObjectId());
                if (n.isSpawned()) {
                    n.deleteMe();
                }
            }
        }
        r.guards.clear();
        r.freeGuards.clear();
        if (r.crystal != null) {
            crystals.remove(r.crystal.getObjectId());
        }
        if (r.yard != null) {
            crystals.remove(r.yard.getObjectId());
        }
        final Instance inst = InstanceManager.getInstance().getInstance(r.instanceId);
        if (inst != null) {
            for (Door door : inst.getDoors()) {
                gates.remove(door.getObjectId());
                if (door.getClanHall() != null) {
                    door.getClanHall().getDoors().remove(door);
                }
            }
        }
        InstanceManager.getInstance().destroyInstance(r.instanceId);
        ctx.log().info("defense end: " + r.name + " (" + why + ")");
    }

    // ---------- statistics ----------

    /** kills, damage, deaths, adena of one participant of a run. Thread-safe: damage comes from combat threads. */
    static final class Score {
        final int id;
        final String name;
        final boolean bot;
        final java.util.concurrent.atomic.AtomicLong kills = new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicLong damage = new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicLong deaths = new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicLong adena = new java.util.concurrent.atomic.AtomicLong();
        volatile String cls = "";
        volatile int level;

        Score(int id, String name, boolean bot) {
            this.id = id;
            this.name = name;
            this.bot = bot;
        }
    }

    private Score score(Run r, int id) {
        Score s = r.scores.get(id);
        if (s == null) {
            final Member m = member(r, id);
            if (m == null) {
                return null;
            }
            s = r.scores.computeIfAbsent(id, k -> new Score(m.id, m.name, m.bot));
        }
        return s;
    }

    private static Player owner(Creature c) {
        if (c == null) {
            return null;
        }
        if (c.isPlayer()) {
            return c.asPlayer();
        }
        if (c.isSummon()) {
            return c.asSummon().getOwner();
        }
        return null;
    }

    /** Global ON_CREATURE_DAMAGE_DEALT: damage of players, bots and their summons on wave mobs. Not synchronized: combat threads. */
    void onDamageDealt(org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDamageDealt e) {
        if ((e == null) || (e.getTarget() == null) || !tracked.contains(e.getTarget().getObjectId())) {
            return;
        }
        final Player p = owner(e.getAttacker());
        if (p == null) {
            return;
        }
        final Run r = runs.get(p.getObjectId());
        if (r == null) {
            return;
        }
        final Score s = score(r, p.getObjectId());
        if (s != null) {
            s.damage.addAndGet((long) Math.max(0, e.getDamage()));
        }
    }

    private void countKill(Creature killer) {
        final Player p = owner(killer);
        if (p == null) {
            return;
        }
        final Run r = runs.get(p.getObjectId());
        if (r == null) {
            return;
        }
        r.kills++;
        final Score s = score(r, p.getObjectId());
        if (s != null) {
            s.kills.incrementAndGet();
        }
    }

    private void countAdena(Run r, Player p, long amount) {
        final Score s = score(r, p.getObjectId());
        if (s != null) {
            s.adena.addAndGet(amount);
        }
    }

    private List<Score> ranked(Run r) {
        for (Member m : r.members) {
            final Score s = score(r, m.id);
            final Player p = World.getPlayer(m.id);
            if ((s != null) && (p != null)) {
                s.cls = DefenseShop.className(p.getPlayerClass().getId());
                s.level = p.getLevel();
            }
        }
        final List<Score> out = new ArrayList<>(r.scores.values());
        out.sort((a, b) -> (b.damage.get() != a.damage.get()) ? Long.compare(b.damage.get(), a.damage.get()) : Long.compare(b.kills.get(), a.kills.get()));
        return out;
    }

    private static String duration(long ms) {
        final long s = Math.max(0, ms / 1000);
        return (s / 60) + ":" + ((s % 60) < 10 ? "0" : "") + (s % 60);
    }

    private static void scoreTable(StringBuilder sb, List<Score> rows, int width) {
        sb.append("<table width=").append(width).append(" border=0 cellspacing=1 cellpadding=3 bgcolor=\"000000\">");
        sb.append("<tr><td width=30><font color=\"B09979\">#</font></td><td width=150><font color=\"B09979\">Имя</font></td><td width=150><font color=\"B09979\">Класс</font></td><td width=40><font color=\"B09979\">Ур.</font></td><td width=60><font color=\"B09979\">Убийств</font></td><td width=90><font color=\"B09979\">Урон</font></td><td width=50><font color=\"B09979\">Смертей</font></td><td width=90><font color=\"B09979\">Адена</font></td></tr>");
        int i = 1;
        for (Score s : rows) {
            final String c = s.bot ? "999999" : "FFFFFF";
            sb.append("<tr><td><font color=\"LEVEL\">").append(i++).append("</font></td>");
            sb.append("<td><font color=\"").append(s.bot ? "999999" : "99FF99").append("\">").append(s.name).append(s.bot ? " (бот)" : "").append("</font></td>");
            sb.append("<td><font color=\"").append(c).append("\">").append(s.cls).append("</font></td>");
            sb.append("<td><font color=\"").append(c).append("\">").append(s.level).append("</font></td>");
            sb.append("<td><font color=\"").append(c).append("\">").append(s.kills.get()).append("</font></td>");
            sb.append("<td><font color=\"").append(c).append("\">").append(money(s.damage.get())).append("</font></td>");
            sb.append("<td><font color=\"").append(c).append("\">").append(s.deaths.get()).append("</font></td>");
            sb.append("<td><font color=\"").append(c).append("\">").append(money(s.adena.get())).append("</font></td></tr>");
        }
        sb.append("</table>");
    }

    private record TopRow(String name, int runs, int wins, int best, long kills, long damage, long deaths) {
    }

    private record RunRow(String leader, String result, int wave, int duration, int players, int bots) {
    }

    void showTop(Player p) {
        final StringBuilder sb = new StringBuilder(4096);
        sb.append("<html><body><br><center>");
        sb.append("<table width=610 border=0 cellspacing=0 cellpadding=6 bgcolor=\"000000\"><tr><td align=center><font color=\"LEVEL\">ОБОРОНА КРЕПОСТИ - РЕКОРДЫ</font></td></tr></table>");
        sb.append("<img src=\"L2UI.SquareGray\" width=610 height=1><br>");
        List<TopRow> top = List.of();
        List<RunRow> best = List.of();
        try {
            top = ctx.db().query("SELECT char_name, runs, wins, best_wave, kills, damage, deaths FROM " + ctx.db().table("defense_player") + " ORDER BY best_wave DESC, wins DESC, damage DESC LIMIT 10",
                rs -> new TopRow(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getLong(5), rs.getLong(6), rs.getLong(7)));
            best = ctx.db().query("SELECT leader_name, result, wave, duration_s, players, bots FROM " + ctx.db().table("defense_run") + " ORDER BY wave DESC, (result = 'win') DESC, duration_s ASC LIMIT 5",
                rs -> new RunRow(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6)));
        } catch (SQLException e) {
            ctx.log().warn("defense top read failed: " + e.getMessage());
        }
        sb.append("<font color=\"B09979\">Лучшие защитники</font><br1>");
        sb.append("<table width=610 border=0 cellspacing=1 cellpadding=3 bgcolor=\"000000\">");
        sb.append("<tr><td width=30><font color=\"B09979\">#</font></td><td width=160><font color=\"B09979\">Имя</font></td><td width=70><font color=\"B09979\">Лучшая волна</font></td><td width=60><font color=\"B09979\">Побед</font></td><td width=60><font color=\"B09979\">Забегов</font></td><td width=70><font color=\"B09979\">Убийств</font></td><td width=100><font color=\"B09979\">Урон</font></td><td width=60><font color=\"B09979\">Смертей</font></td></tr>");
        int i = 1;
        for (TopRow t : top) {
            sb.append("<tr><td><font color=\"LEVEL\">").append(i++).append("</font></td><td><font color=\"99FF99\">").append(t.name()).append("</font></td><td><font color=\"LEVEL\">").append(t.best()).append("</font></td><td><font color=\"FFFFFF\">").append(t.wins()).append("</font></td><td><font color=\"FFFFFF\">").append(t.runs()).append("</font></td><td><font color=\"FFFFFF\">").append(t.kills()).append("</font></td><td><font color=\"FFFFFF\">").append(money(t.damage())).append("</font></td><td><font color=\"FFFFFF\">").append(t.deaths()).append("</font></td></tr>");
        }
        if (top.isEmpty()) {
            sb.append("<tr><td colspan=8 align=center><font color=\"999999\">Пока нет завершённых забегов.</font></td></tr>");
        }
        sb.append("</table><br><font color=\"B09979\">Лучшие забеги</font><br1>");
        sb.append("<table width=610 border=0 cellspacing=1 cellpadding=3 bgcolor=\"000000\">");
        sb.append("<tr><td width=30><font color=\"B09979\">#</font></td><td width=170><font color=\"B09979\">Лидер</font></td><td width=100><font color=\"B09979\">Итог</font></td><td width=80><font color=\"B09979\">Волна</font></td><td width=100><font color=\"B09979\">Время</font></td><td width=130><font color=\"B09979\">Состав</font></td></tr>");
        i = 1;
        for (RunRow b : best) {
            final boolean win = "win".equals(b.result());
            sb.append("<tr><td><font color=\"LEVEL\">").append(i++).append("</font></td><td><font color=\"99FF99\">").append(b.leader()).append("</font></td><td><font color=\"").append(win ? "66FF66" : "FF6666").append("\">").append(win ? "Победа" : "Поражение").append("</font></td><td><font color=\"LEVEL\">").append(b.wave()).append("</font></td><td><font color=\"FFFFFF\">").append(duration(b.duration() * 1000L)).append("</font></td><td><font color=\"FFFFFF\">").append(b.players()).append(" игр. + ").append(b.bots()).append(" бот.</font></td></tr>");
        }
        sb.append("</table><br>");
        sb.append("<button value=\"Назад\" action=\"bypass _bbsdefense main\" width=180 height=24 back=\"L2UI_ch3.Btn1_normalOn\" fore=\"L2UI_ch3.Btn1_normal\">");
        sb.append("</center></body></html>");
        CommunityBoardHandler.separateAndSend(sb.toString(), p);
    }

    /** Permanent reward granted AFTER lobby inventory is restored from stash (never wiped or locked). */
    private void grantWinReward(Player p) {
        final int itemId = ctx.config().getInt("DefenseWinRewardItem");
        final int count = ctx.config().getInt("DefenseWinRewardCount");
        final int adena = ctx.config().getInt("DefenseWinRewardAdena");
        final StringBuilder got = new StringBuilder();
        if ((itemId > 0) && (count > 0)) {
            p.addItem(ItemProcessType.REWARD, itemId, count, null, true);
            got.append(count).append(" x ").append(itemName(itemId));
        }
        if (adena > 0) {
            p.addAdena(ItemProcessType.REWARD, adena, null, true);
            if (got.length() > 0) {
                got.append(" + ");
            }
            got.append(money(adena)).append(" Adena");
        }
        if (got.length() > 0) {
            p.sendMessage("Награда за победу в Обороне: " + got);
        }
    }

    private String winRewardLine() {
        final int itemId = ctx.config().getInt("DefenseWinRewardItem");
        final int count = ctx.config().getInt("DefenseWinRewardCount");
        final int adena = ctx.config().getInt("DefenseWinRewardAdena");
        final StringBuilder got = new StringBuilder();
        if ((itemId > 0) && (count > 0)) {
            got.append(count).append(" x ").append(itemName(itemId));
        }
        if (adena > 0) {
            if (got.length() > 0) {
                got.append(" + ");
            }
            got.append(money(adena)).append(" Adena");
        }
        return got.toString();
    }

    /** Win or loss: store the run and the totals of the real players, then show them the result window. */
    private void finish(Run r, boolean win, List<Score> rows) {
        final long now = System.currentTimeMillis();
        final int dur = (int) Math.max(0, (now - r.startedAt) / 1000);
        int players = 0;
        int bots = 0;
        final StringBuilder members = new StringBuilder();
        for (Score s : rows) {
            if (s.bot) {
                bots++;
            } else {
                players++;
            }
            if (members.length() > 0) {
                members.append(';');
            }
            members.append(s.id).append(',').append(s.name.replace(',', ' ').replace(';', ' ')).append(',').append(s.bot ? 1 : 0).append(',').append(s.kills.get()).append(',').append(s.damage.get()).append(',').append(s.deaths.get());
        }
        final Score lead = r.scores.get(r.leaderId);
        try {
            ctx.db().update("INSERT INTO " + ctx.db().table("defense_run") + " (leader_id, leader_name, result, wave, duration_s, kills, players, bots, members, ended_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                r.leaderId, (lead != null) ? lead.name : r.name, win ? "win" : "loss", r.wave, dur, r.kills, players, bots, members.toString(), now);
            for (Score s : rows) {
                if (s.bot) {
                    continue;
                }
                ctx.db().update("INSERT INTO " + ctx.db().table("defense_player") + " (char_id, char_name, runs, wins, best_wave, kills, damage, deaths, updated_at) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE char_name = VALUES(char_name), runs = runs + 1, wins = wins + VALUES(wins), best_wave = GREATEST(best_wave, VALUES(best_wave)), kills = kills + VALUES(kills), damage = damage + VALUES(damage), deaths = deaths + VALUES(deaths), updated_at = VALUES(updated_at)",
                    s.id, s.name, win ? 1 : 0, r.wave, s.kills.get(), s.damage.get(), s.deaths.get(), now);
            }
        } catch (SQLException e) {
            ctx.log().warn("defense stats save failed: " + e.getMessage());
        }
        final StringBuilder sb = new StringBuilder(4096);
        sb.append("<html><title>Итоги Обороны</title><body><center>");
        sb.append("<font color=\"").append(win ? "66FF66" : "FF6666").append("\">").append(win ? "ПОБЕДА" : "ПОРАЖЕНИЕ").append("</font><br>");
        sb.append("<font color=\"B09979\">Волна:</font> <font color=\"LEVEL\">").append(r.wave).append(" / ").append(ctx.config().getInt("DefenseWaves")).append("</font><br1>");
        sb.append("<font color=\"B09979\">Время:</font> <font color=\"FFFFFF\">").append(duration(now - r.startedAt)).append("</font><br1>");
        sb.append("<font color=\"B09979\">Убито мобов:</font> <font color=\"FFFFFF\">").append(r.kills).append("</font><br>");
        if (win) {
            final String rew = winRewardLine();
            if (!rew.isEmpty()) {
                sb.append("<font color=\"B09979\">Награда:</font> <font color=\"LEVEL\">").append(rew).append("</font><br>");
            }
        }
        sb.append("<img src=\"L2UI.SquareGray\" width=270 height=1><br>");
        sb.append("<table width=270 border=0 cellspacing=1 cellpadding=2 bgcolor=\"000000\">");
        sb.append("<tr><td width=95><font color=\"B09979\">Имя</font></td><td width=40><font color=\"B09979\">Уб.</font></td><td width=80><font color=\"B09979\">Урон</font></td><td width=45><font color=\"B09979\">См.</font></td></tr>");
        for (Score s : rows) {
            sb.append("<tr><td><font color=\"").append(s.bot ? "999999" : "99FF99").append("\">").append(s.name).append("</font><br1><font color=\"777777\">").append(s.cls).append("</font></td><td><font color=\"FFFFFF\">").append(s.kills.get()).append("</font></td><td><font color=\"FFFFFF\">").append(money(s.damage.get())).append("</font></td><td><font color=\"FFFFFF\">").append(s.deaths.get()).append("</font></td></tr>");
        }
        sb.append("</table><br><a action=\"bypass _bbsdefense top\">Рекорды Обороны (Alt+B)</a></center></body></html>");
        final String html = sb.toString();
        for (Score s : rows) {
            if (s.bot) {
                continue;
            }
            final Player p = World.getPlayer(s.id);
            if ((p != null) && p.isOnline()) {
                final NpcHtmlMessage msg = new NpcHtmlMessage(0);
                msg.setHtml(html);
                p.sendPacket(msg);
            }
        }
    }

}
