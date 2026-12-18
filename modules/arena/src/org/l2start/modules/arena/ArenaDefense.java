package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import java.time.Duration;

import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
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
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.groups.PartyDistributionType;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.stats.Stat;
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
 * Stock gate templates are copied into the instance, closed, and open to NPC damage (hook P16-DOOR-NPC). Stage 2: twelve
 * waves from outside the gates. Mobs break the outer line, then the inner line, then the crystal. Early mobs turn on a
 * player who stands close; from DefenseRunnerFrom a share ignores players. A dead player stands up at the crystal
 * after DefenseReviveSeconds. Crystal at 0 HP is a loss. Clearing the last wave is a win. Stage 4: during a pause,
 * a merchant, a class master and a blacksmith stand by the crystal. What they sell is marked as a run item.
 */
final class ArenaDefense {
    static final int CRYSTAL_NPC_ID = 95104;
    static final int MERCHANT_NPC_ID = 95105;
    static final int MASTER_NPC_ID = 95106;
    static final int SMITH_NPC_ID = 95107;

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
        final Map<Integer, Long> healAt = new java.util.HashMap<>();
        int outerLevel;
        int innerLevel;
        Npc crystal;
        Phase phase = Phase.WAIT;
        int wave;
        long phaseEnds;
        boolean outerTold;
        boolean innerTold;
        boolean botsComing;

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

    static final class Member {
        final int id;
        final String name;
        final int slot;
        final boolean bot;
        /** Third class this bot grows toward. 0 for a real player. */
        int goal;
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

    ArenaDefense(ModuleContext ctx, ArenaModule module) {
        this.ctx = ctx;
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

    private boolean busy(Player p) {
        return active(p) || matches.inMatch(p) || matches.queuedAnywhere(p) || waves.active(p) || ffa.involved(p);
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
            sb.append("<a action=\"").append(bp).append("go\">").append(t(p, "arena.defense.go")).append("</a>");
        }
        sb.append("</body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    synchronized void start(Player p) {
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
        final ArenaRules.Point shopAt = ArenaRules.parsePoint(ctx.config().getString("DefenseShop"));
        if (!zone.contains(court.x(), court.y(), court.z()) || !zone.contains(crystalAt.x(), crystalAt.y(), crystalAt.z()) || !zone.contains(shopAt.x(), shopAt.y(), shopAt.z())) {
            ctx.log().warn("defense court, crystal or shops are outside the siege zone");
            p.sendMessage(t(p, "arena.defense.fail"));
            return;
        }
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(0);
        instance.setEjectTime(0);
        instance.setAllowSummon(true);
        final Npc crystal;
        try {
            seal(instance, doorIds);
            crystal = Quest.addSpawn(ctx.config().getInt("DefenseCrystalNpc"), crystalAt.x(), crystalAt.y(), crystalAt.z(), crystalAt.heading(), false, 0, false, instance.getId());
            if (crystal == null) {
                throw new IllegalStateException("crystal did not spawn");
            }
            crystal.setInvul(false);
            crystal.setAutoAttackable(true);
            crystal.setRandomWalking(false);
            setHp(crystal, ctx.config().getInt("DefenseCrystalHp"));
            crystals.add(crystal.getObjectId());
        } catch (RuntimeException e) {
            InstanceManager.getInstance().destroyInstance(instance.getId());
            ctx.log().warn("defense start failed: " + e.getMessage());
            p.sendMessage(t(p, "arena.defense.fail"));
            return;
        }
        final Run r = new Run(p, instance.getId());
        r.crystal = crystal;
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
        final int bots = fillBots(r, p, Math.max(0, seats - team.size()));
        ctx.log().info("defense start: " + p.getName() + " with " + team.size() + " player(s)" + (bots > 0 ? " + " + bots + " bots" : "") + " in instance " + r.instanceId);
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
            door.closeMe();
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

    /** Players and summons do not chip the crystal. Mobs do. */
    boolean protectCrystal(Creature target, Creature attacker) {
        if ((target == null) || (attacker == null) || !attacker.isPlayable()) {
            return false;
        }
        if (crystals.contains(target.getObjectId())) {
            return true;
        }
        return target.isNpc() && DefenseCommand.guard(target.asNpc().getId());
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
            pay(target.asNpc());
        }
        if (crystals.contains(target.getObjectId())) {
            for (Run r : new ArrayList<>(all)) {
                if ((r.crystal != null) && (r.crystal.getObjectId() == target.getObjectId())) {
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
                    if ((now >= r.phaseEnds) && !r.botsComing) {
                        spawnWave(r, now);
                    }
                }
                case FIGHT -> fight(r, now);
                case END -> {
                    // ended
                }
            }
            if ((r.crystal != null) && r.crystal.isSpawned() && !r.crystal.isDead()) {
                r.crystal.getAI().setIntentionIdle();
            }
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
            if (p.isDead() && (m.reviveAt > 0) && (now >= m.reviveAt) && !p.isTeleporting()) {
                m.reviveAt = 0;
                p.teleToLocation(crystalX(), crystalY(), crystalZ(), 0, r.instanceId);
                p.doRevive();
                p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
                p.setCurrentCp(p.getMaxCp());
                p.sendMessage(t(p, "arena.defense.up"));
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
        if (r.mobs.isEmpty()) {
            if (r.wave >= ctx.config().getInt("DefenseWaves")) {
                end(r, "win");
                return;
            }
            r.phase = Phase.BREAK;
            r.phaseEnds = now + (ctx.config().getInt("DefenseBreakSeconds") * 1000L);
            say(r, "arena.defense.break", ctx.config().getInt("DefenseBreakSeconds"));
            return;
        }
        for (Npc n : r.mobs) {
            steer(r, n, outerUp, innerUp);
        }
    }

    private void spawnWave(Run r, long now) {
        r.wave++;
        r.runners.clear();
        final int players = Math.max(1, r.members.size());
        final int count = DefenseRules.mobCount(r.wave, ctx.config().getInt("DefenseBaseMobs"), ctx.config().getInt("DefenseMobsStep"), players, ctx.config().getInt("DefensePlayersStepPercent"), ctx.config().getInt("DefenseMaxMobs"));
        final int tier = DefenseProgress.tier(r.wave, tierFrom());
        final List<Integer> melee = band("DefenseMelee", tier);
        if (melee.isEmpty()) {
            ctx.log().warn("defense: DefenseMelee is empty");
            end(r, "spawn");
            return;
        }
        final boolean mini = listed("DefenseMiniWaves", r.wave) && !ids("DefenseMiniBoss").isEmpty();
        final boolean boss = r.wave == ctx.config().getInt("DefenseBossWave");
        final List<DefenseRules.Slot> roster = DefenseRules.roster(r.wave, count, ctx.config().getInt("DefenseArcherFrom"), ctx.config().getInt("DefenseMageFrom"), ctx.config().getInt("DefenseRunnerFrom"), ctx.config().getInt("DefenseRunnerPercent"), mini, boss);
        final ArenaRules.Point at = ArenaRules.parsePoint(ctx.config().getString("DefenseSpawn"));
        final double scale = DefenseRules.playerScale(players, ctx.config().getInt("DefensePlayersStepPercent"));
        int i = 0;
        for (DefenseRules.Slot slot : roster) {
            final int npcId = npcFor(slot, melee, tier, i);
            final int col = i % 5;
            final int row = i / 5;
            final Npc n = Quest.addSpawn(npcId, at.x() + (col * 50), at.y() + (row * 50), at.z(), at.heading(), false, 0, false, r.instanceId);
            i++;
            if ((n == null) || !n.isAttackable()) {
                continue;
            }
            final double mul = scale * ((slot == DefenseRules.Slot.MINI) ? ctx.config().getInt("DefenseMiniHpMul") : (slot == DefenseRules.Slot.BOSS) ? ctx.config().getInt("DefenseBossHpMul") : 1);
            if (mul > 1.01) {
                n.addStatFunc(new FuncMul(Stat.MAX_HP, 0x50, n, mul, null));
                n.setCurrentHp(n.getMaxHp());
            }
            n.setRandomWalking(false);
            if (slot == DefenseRules.Slot.RUNNER) {
                r.runners.add(n.getObjectId());
            }
            r.mobs.add(n);
            r.mobIds.add(n.getObjectId());
            tracked.add(n.getObjectId());
        }
        r.phase = Phase.FIGHT;
        ctx.log().info("defense: " + r.name + " wave " + r.wave + ": " + r.mobs.size() + " mobs, " + players + " players");
        say(r, "arena.defense.wave", r.wave, r.mobs.size());
        if (boss) {
            say(r, "arena.defense.boss");
        } else if (mini) {
            say(r, "arena.defense.mini");
        }
    }

    private void steer(Run r, Npc n, boolean outerUp, boolean innerUp) {
        if ((n == null) || n.isDead() || !n.isAttackable()) {
            return;
        }
        final boolean runner = r.runners.contains(n.getObjectId());
        final Creature near = runner ? null : nearestThreat(r, n);
        final Creature target;
        if (DefenseRules.hitPlayer(runner, near != null)) {
            target = near;
        } else {
            final int which = DefenseRules.obstacle(outerUp, innerUp);
            target = which < 0 ? r.crystal : livingDoor(r, which == 0 ? r.outer : r.inner, n);
        }
        if ((target == null) || target.isDead() || (n.getTarget() == target)) {
            return;
        }
        n.asAttackable().addDamageHate(target, 0, 500);
        n.getAI().setIntentionAttack(target);
    }

    /** Closest living player or guard inside the leash. Runners ignore both and go for the gates. */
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
            if (door.isDead() || !templates.contains(door.getId())) {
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
        if ("DefenseMelee".equals(prefix) || "DefenseBoss".equals(prefix)) {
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

    /** Stock drops of a defense mob are replaced by {@link #pay}. */
    List<org.l2jmobius.gameserver.entity.item.holders.ItemHolder> swallow(Creature victim) {
        if ((victim != null) && tracked.contains(victim.getObjectId())) {
            return List.of();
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
        setAdena(p, ctx.config().getInt("DefenseStartAdena"));
        for (int id : DefenseProgress.kit(root)) {
            give(p, saved, id, 1, true);
        }
        final int shots = ctx.config().getInt("DefenseShotCount");
        give(p, saved, DefenseProgress.SOULSHOT_D, shots, false);
        give(p, saved, DefenseProgress.SPIRITSHOT_D, shots, false);
        if (!DefenseProgress.mage(root)) {
            give(p, saved, DefenseProgress.BONE_ARROW, shots, false);
        }
        for (int id : new int[] { DefenseProgress.SOULSHOT_D, DefenseProgress.SPIRITSHOT_D }) {
            if (!p.getAutoSoulShot().contains(id)) {
                p.addAutoSoulShot(id);
                p.sendPacket(new ExAutoSoulShot(id, 1));
            }
        }
        p.rechargeShots(true, true);
        ArenaLoadout.restore(p);
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
    }

    private void revert(Member m, Player p) {
        final Saved saved = m.saved;
        if ((saved == null) || (p == null)) {
            return;
        }
        m.saved = null;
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
        final int rate = ctx.config().getInt("DefenseExpRate");
        final long exp = DefenseProgress.reward(Math.round(npc.getTemplate().getExp()), rate, living.size());
        final long sp = DefenseProgress.reward(Math.round(npc.getTemplate().getSP()), rate, living.size());
        final long adena = DefenseProgress.reward(adenaOf(npc), ctx.config().getInt("DefenseAdenaRate"), living.size());
        for (Player p : living) {
            final int before = p.getLevel();
            if ((exp > 0) || (sp > 0)) {
                p.addExpAndSp(exp, sp, false);
            }
            if (adena > 0) {
                p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, adena), npc, false);
            }
            if (p.getLevel() > before) {
                ArenaLoadout.relearn(p, null);
                final Member who = member(run, p.getObjectId());
                if ((who != null) && who.bot) {
                    promote(p, who.goal);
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
        final int[] ids = { MERCHANT_NPC_ID, MASTER_NPC_ID, SMITH_NPC_ID, DefenseCommand.COMMANDANT };
        for (int i = 0; i < ids.length; i++) {
            final Npc n = Quest.addSpawn(ids[i], at.x() + (i * step), at.y(), at.z(), at.heading(), false, 0, false, r.instanceId);
            if (n == null) {
                ctx.log().warn("defense shop npc did not spawn: " + ids[i]);
                continue;
            }
            n.setRandomWalking(false);
            r.shops.add(n);
        }
    }

    /** Merchant, master and blacksmith. Only during the opening pause and the breaks. */
    synchronized void shop(Npc npc, Player p, String command) {
        final Run r = runs.get(p.getObjectId());
        if ((r == null) || (p.getInstanceId() != r.instanceId) || (npc == null)) {
            return;
        }
        if (p.isDead() || ((r.phase != Phase.WAIT) && (r.phase != Phase.BREAK))) {
            p.sendMessage(t(p, p.isDead() ? "arena.defense.shop.dead" : "arena.defense.shop.wait"));
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String what = a.length > 1 ? a[1] : "main";
        try {
            switch (what) {
                case "buy" -> buy(npc, p, Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                case "class" -> {
                    if (a.length >= 3) {
                        changeRunClass(npc, p, Integer.parseInt(a[2]));
                    } else {
                        classPage(npc, p);
                    }
                }
                case "buff" -> buff(npc, p, a[2]);
                default -> page(npc, p, a);
            }
        } catch (RuntimeException e) {
            page(npc, p, new String[] { "defense", "main" });
        }
    }

    private void page(Npc npc, Player p, String[] a) {
        final String what = a.length > 1 ? a[1] : "main";
        final int id = npc.getId();
        if ("main".equals(what)) {
            if (id == MASTER_NPC_ID) {
                classPage(npc, p);
            } else if (id == SMITH_NPC_ID) {
                smithMain(npc, p);
            } else {
                merchantMain(npc, p);
            }
            return;
        }
        if ((id == SMITH_NPC_ID) && !"scroll".equals(what) && !"blessed".equals(what)) {
            smithMain(npc, p);
            return;
        }
        if ((id == MASTER_NPC_ID) && !"class".equals(what) && !"buff".equals(what)) {
            classPage(npc, p);
            return;
        }
        switch (what) {
            case "armor" -> armorPage(npc, p, a);
            case "weapon" -> weaponPage(npc, p, a);
            case "jewel" -> offerPage(npc, p, t(p, "arena.defense.shop.jewel"), DefenseShop.list(DefenseShop.Kind.JEWEL), "main");
            case "shots" -> {
                final List<DefenseShop.Offer> rows = DefenseShop.list(DefenseShop.Kind.SHOT);
                rows.addAll(DefenseShop.list(DefenseShop.Kind.ARROW));
                offerPage(npc, p, t(p, "arena.defense.shop.shots"), rows, "main");
            }
            case "pots" -> offerPage(npc, p, t(p, "arena.defense.shop.potion"), DefenseShop.list(DefenseShop.Kind.POTION), "main");
            case "scroll" -> offerPage(npc, p, t(p, "arena.defense.shop.scroll"), DefenseShop.scrolls(false), "main");
            case "blessed" -> offerPage(npc, p, t(p, "arena.defense.shop.blessed"), DefenseShop.scrolls(true), "main");
            default -> merchantMain(npc, p);
        }
    }

    private void merchantMain(Npc npc, Player p) {
        final StringBuilder sb = html(t(p, "arena.defense.merchant"));
        sb.append(t(p, "arena.defense.shop.greet")).append("<br><br>");
        final String bp = bp(npc);
        link(sb, bp, "armor", t(p, "arena.defense.shop.armor"));
        link(sb, bp, "weapon", t(p, "arena.defense.shop.weapon"));
        link(sb, bp, "jewel", t(p, "arena.defense.shop.jewel"));
        link(sb, bp, "shots", t(p, "arena.defense.shop.shots"));
        link(sb, bp, "pots", t(p, "arena.defense.shop.potion"));
        send(npc, p, sb);
    }

    private void smithMain(Npc npc, Player p) {
        final StringBuilder sb = html(t(p, "arena.defense.smith"));
        sb.append(t(p, "arena.defense.shop.break")).append("<br><br>");
        final String bp = bp(npc);
        link(sb, bp, "scroll", t(p, "arena.defense.shop.scroll"));
        link(sb, bp, "blessed", t(p, "arena.defense.shop.blessed"));
        send(npc, p, sb);
    }

    private void armorPage(Npc npc, Player p, String[] a) {
        final int grade = a.length > 2 ? DefenseShop.gradeOf(a[2]) : -1;
        final String group = a.length > 3 ? a[3] : "";
        final String bp = bp(npc);
        if (grade < 0) {
            final StringBuilder sb = html(t(p, "arena.defense.shop.armor"));
            for (String g : new String[] { "D", "C", "B", "A", "S" }) {
                link(sb, bp, "armor " + g, g);
            }
            link(sb, bp, "main", t(p, "arena.defense.shop.back"));
            send(npc, p, sb);
            return;
        }
        if (!"heavy".equals(group) && !"light".equals(group) && !"robe".equals(group)) {
            final StringBuilder sb = html(DefenseShop.gradeName(grade));
            link(sb, bp, "armor " + DefenseShop.gradeName(grade) + " heavy", t(p, "arena.defense.shop.heavy"));
            link(sb, bp, "armor " + DefenseShop.gradeName(grade) + " light", t(p, "arena.defense.shop.light"));
            link(sb, bp, "armor " + DefenseShop.gradeName(grade) + " robe", t(p, "arena.defense.shop.robe"));
            link(sb, bp, "armor", t(p, "arena.defense.shop.back"));
            send(npc, p, sb);
            return;
        }
        offerPage(npc, p, DefenseShop.gradeName(grade), DefenseShop.list(DefenseShop.Kind.ARMOR, grade, group), "armor " + DefenseShop.gradeName(grade));
    }

    private void weaponPage(Npc npc, Player p, String[] a) {
        final int grade = a.length > 2 ? DefenseShop.gradeOf(a[2]) : -1;
        final String bp = bp(npc);
        if (grade < 0) {
            final StringBuilder sb = html(t(p, "arena.defense.shop.weapon"));
            for (String g : new String[] { "D", "C", "B", "A", "S" }) {
                link(sb, bp, "weapon " + g, g);
            }
            link(sb, bp, "main", t(p, "arena.defense.shop.back"));
            send(npc, p, sb);
            return;
        }
        offerPage(npc, p, DefenseShop.gradeName(grade), DefenseShop.list(DefenseShop.Kind.WEAPON, grade, ""), "weapon");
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
        sb.append("<br>").append(t(p, "arena.defense.shop.buffs")).append("<br>");
        link(sb, bp, "buff WARRIOR", t(p, "arena.defense.shop.warrior"));
        link(sb, bp, "buff DAGGER_ARCHER", t(p, "arena.defense.shop.archer"));
        link(sb, bp, "buff MAGE", t(p, "arena.defense.shop.mage"));
        send(npc, p, sb);
    }

    private void offerPage(Npc npc, Player p, String title, List<DefenseShop.Offer> offers, String back) {
        final StringBuilder sb = html(title);
        final DefenseShop.Prices prices = prices();
        final int shotPack = ctx.config().getInt("DefenseShotPack");
        final int potionPack = ctx.config().getInt("DefensePotionPack");
        final String bp = bp(npc);
        for (DefenseShop.Offer o : offers) {
            final long one = DefenseShop.price(o.itemId(), prices);
            if (one <= 0) {
                continue;
            }
            final String name = itemName(o.itemId());
            for (int count : DefenseShop.counts(o, shotPack, potionPack)) {
                sb.append("<a action=\"").append(bp).append("buy ").append(o.itemId()).append(' ').append(count).append("\">");
                sb.append(name);
                if (count > 1) {
                    sb.append(" x").append(count);
                }
                sb.append("</a> - ").append(money(one * count)).append("<br>");
            }
        }
        sb.append("<br>");
        link(sb, bp, back, t(p, "arena.defense.shop.back"));
        send(npc, p, sb);
    }

    private void buy(Npc npc, Player p, int itemId, int count) {
        final Member m = member(p);
        final DefenseShop.Offer o = DefenseShop.offer(itemId);
        if ((m == null) || (m.saved == null) || (o == null) || !sells(npc.getId(), o)) {
            return;
        }
        boolean allowed = false;
        for (int c : DefenseShop.counts(o, ctx.config().getInt("DefenseShotPack"), ctx.config().getInt("DefensePotionPack"))) {
            if (c == count) {
                allowed = true;
            }
        }
        final long unit = DefenseShop.price(itemId, prices());
        final long cost = unit * count;
        if (!allowed || (count < 1) || (unit <= 0) || (cost > p.getAdena()) || (cost > Integer.MAX_VALUE)) {
            p.sendMessage(t(p, "arena.defense.shop.broke"));
            return;
        }
        p.reduceAdena(ItemProcessType.FEE, (int) cost, npc, false);
        give(p, m.saved, itemId, count, false);
        if (DefenseShop.soulOrSpirit(o) && !p.getAutoSoulShot().contains(itemId)) {
            p.addAutoSoulShot(itemId);
            p.sendPacket(new ExAutoSoulShot(itemId, 1));
            p.rechargeShots(true, true);
        }
        p.sendItemList(false);
        p.sendMessage(t(p, "arena.defense.shop.bought", itemName(itemId)));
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

    private void buff(Npc npc, Player p, String profile) {
        if (npc.getId() != MASTER_NPC_ID) {
            return;
        }
        final Loadouts.Profile pr;
        try {
            pr = Loadouts.Profile.valueOf(profile);
        } catch (IllegalArgumentException e) {
            return;
        }
        for (int[] b : Loadouts.buffs(pr)) {
            final Skill s = SkillData.getInstance().getSkill(b[0], b[1]);
            if (s != null) {
                s.applyEffects(npc, p);
            }
        }
        p.sendMessage(t(p, "arena.defense.shop.buff"));
        classPage(npc, p);
    }

    private static boolean sells(int npcId, DefenseShop.Offer o) {
        if (npcId == SMITH_NPC_ID) {
            return o.kind() == DefenseShop.Kind.SCROLL;
        }
        if (npcId == MERCHANT_NPC_ID) {
            return o.kind() != DefenseShop.Kind.SCROLL;
        }
        return false;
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

    private DefenseShop.Prices prices() {
        return new DefenseShop.Prices(ints("DefensePriceArmor", 5), ints("DefensePriceWeapon", 5), ints("DefensePriceJewel", 5), ints("DefensePriceShot", 5), ints("DefensePricePotion", 5), ints("DefensePriceScroll", 5), ints("DefensePriceScrollArmor", 5), ctx.config().getInt("DefensePriceBlessed"));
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
        return "bypass -h npc_" + npc.getObjectId() + "_defense ";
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
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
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
                if ((n != null) && n.isSpawned()) {
                    n.deleteMe();
                }
                return true;
            }
            return false;
        });
        if (r.phase != Phase.FIGHT) {
            for (Npc n : r.guards) {
                n.getAI().setIntentionIdle();
            }
            return;
        }
        for (Npc n : new ArrayList<>(r.guards)) {
            try {
            final Npc mob = nearestMob(r, n);
            if (DefenseCommand.roleOf(n.getId()) == DefenseCommand.HEALER) {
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
            if ((mob == null) || mob.isDead()) {
                n.getAI().setIntentionIdle();
                continue;
            }
            if (n.getTarget() != mob) {
                n.asAttackable().addDamageHate(mob, 0, 500);
                n.getAI().setIntentionAttack(mob);
            }
            if ((DefenseCommand.roleOf(n.getId()) == DefenseCommand.MAGE) && !n.isCastingNow() && (dist2(n, mob) < (700L * 700L))) {
                final Skill blaze = SkillData.getInstance().getSkill(4087, mageLevel(DefenseCommand.tierOf(n.getId())));
                if (blaze != null) {
                    n.setTarget(mob);
                    n.doCast(blaze);
                }
            }
            } catch (RuntimeException e) {
                ctx.log().warn("defense guard: " + e.getMessage());
            }
        }
    }

    private static int healLevel(int tier) {
        return switch (tier) {
            case 0 -> 10;
            case 1 -> 20;
            default -> 33;
        };
    }

    private static int mageLevel(int tier) {
        return switch (tier) {
            case 0 -> 4;
            case 1 -> 8;
            default -> 12;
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

    /** Commandant: gates, crystal, a short buff, guards. Only during a pause. */
    synchronized void command(Npc npc, Player p, String command) {
        final Run r = runs.get(p.getObjectId());
        if ((r == null) || (p.getInstanceId() != r.instanceId) || (npc == null) || (npc.getId() != DefenseCommand.COMMANDANT)) {
            return;
        }
        final boolean pause = (r.phase == Phase.WAIT) || (r.phase == Phase.BREAK);
        if (!DefenseCommand.open(p.isDead(), pause)) {
            p.sendMessage(t(p, p.isDead() ? "arena.defense.shop.dead" : "arena.defense.shop.wait"));
            return;
        }
        final String[] a = command.trim().split("\\s+");
        final String what = a.length > 1 ? a[1] : "main";
        try {
            switch (what) {
                case "repair" -> repairLine(npc, p, r, "outer".equals(a[2]));
                case "rebuild" -> rebuildLine(npc, p, r, "outer".equals(a[2]));
                case "upgrade" -> upgradeLine(npc, p, r, "outer".equals(a[2]));
                case "crystal" -> repairCrystal(npc, p, r);
                case "buff" -> buffDefenders(npc, p, r);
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
        link(sb, bp, "repair outer", t(p, "arena.defense.yard.repair", t(p, "arena.defense.yard.outer"), money(ctx.config().getInt("DefenseGateRepair"))));
        link(sb, bp, "repair inner", t(p, "arena.defense.yard.repair", t(p, "arena.defense.yard.inner"), money(ctx.config().getInt("DefenseGateRepair"))));
        link(sb, bp, "rebuild outer", t(p, "arena.defense.yard.rebuild", t(p, "arena.defense.yard.outer"), money(ctx.config().getInt("DefenseGateRebuild"))));
        link(sb, bp, "rebuild inner", t(p, "arena.defense.yard.rebuild", t(p, "arena.defense.yard.inner"), money(ctx.config().getInt("DefenseGateRebuild"))));
        upgradeLink(sb, bp, p, r, true);
        upgradeLink(sb, bp, p, r, false);
        link(sb, bp, "crystal", t(p, "arena.defense.yard.crystal", money(ctx.config().getInt("DefenseCrystalRepair"))));
        link(sb, bp, "buff", t(p, "arena.defense.yard.buff", ctx.config().getInt("DefenseBuffSeconds"), money(ctx.config().getInt("DefenseBuffPrice"))));
        link(sb, bp, "hire", t(p, "arena.defense.yard.hire", livingGuards(r), ctx.config().getInt("DefenseGuardLimit")));
        sb.append("<br>").append(t(p, "arena.defense.yard.level", r.outerLevel, r.innerLevel));
        send(npc, p, sb);
    }

    private void upgradeLink(StringBuilder sb, String bp, Player p, Run r, boolean outer) {
        final int level = outer ? r.outerLevel : r.innerLevel;
        final int next = DefenseCommand.nextLevel(level);
        if (next < 0) {
            return;
        }
        final int[] price = ints("DefenseGateUpgrade", DefenseCommand.MAX_LEVEL);
        final int cost = next - 1 < price.length ? price[next - 1] : 0;
        final String line = t(p, outer ? "arena.defense.yard.outer" : "arena.defense.yard.inner");
        link(sb, bp, "upgrade " + (outer ? "outer" : "inner"), t(p, "arena.defense.yard.upgrade", line, next, money(cost)));
    }

    private void repairLine(Npc npc, Player p, Run r, boolean outer) {
        final List<Door> hurt = new ArrayList<>();
        boolean dead = false;
        for (Door door : lineDoors(r, outer)) {
            if (door.isDead()) {
                dead = true;
            } else if (door.getCurrentHp() < (door.getMaxHp() - 1)) {
                hurt.add(door);
            }
        }
        if (hurt.isEmpty()) {
            p.sendMessage(t(p, dead ? "arena.defense.yard.down" : "arena.defense.yard.full"));
            commandMain(npc, p, r);
            return;
        }
        if (!charge(p, ctx.config().getInt("DefenseGateRepair"))) {
            return;
        }
        for (Door door : hurt) {
            door.setCurrentHp(door.getMaxHp());
            door.broadcastStatusUpdate();
        }
        p.sendMessage(t(p, "arena.defense.yard.done"));
        commandMain(npc, p, r);
    }

    private void rebuildLine(Npc npc, Player p, Run r, boolean outer) {
        final List<Door> dead = new ArrayList<>();
        for (Door door : lineDoors(r, outer)) {
            if (door.isDead()) {
                dead.add(door);
            }
        }
        if (dead.isEmpty()) {
            p.sendMessage(t(p, "arena.defense.yard.full"));
            commandMain(npc, p, r);
            return;
        }
        if (!charge(p, ctx.config().getInt("DefenseGateRebuild"))) {
            return;
        }
        final int level = outer ? r.outerLevel : r.innerLevel;
        for (Door door : dead) {
            door.doRevive();
            door.setIsAttackableDoor(false);
            door.setTargetable(true);
            door.setInvul(false);
            applyGate(door, level);
            door.closeMe();
            door.broadcastStatusUpdate();
            gates.add(door.getObjectId());
        }
        p.sendMessage(t(p, "arena.defense.yard.done"));
        commandMain(npc, p, r);
    }

    private void upgradeLine(Npc npc, Player p, Run r, boolean outer) {
        final int level = outer ? r.outerLevel : r.innerLevel;
        final int next = DefenseCommand.nextLevel(level);
        if (next < 0) {
            p.sendMessage(t(p, "arena.defense.yard.max"));
            commandMain(npc, p, r);
            return;
        }
        final int[] price = ints("DefenseGateUpgrade", DefenseCommand.MAX_LEVEL);
        final int cost = next - 1 < price.length ? price[next - 1] : 0;
        if (!charge(p, cost)) {
            return;
        }
        if (outer) {
            r.outerLevel = next;
        } else {
            r.innerLevel = next;
        }
        for (Door door : lineDoors(r, outer)) {
            if (!door.isDead()) {
                applyGate(door, next);
                door.broadcastStatusUpdate();
            }
        }
        p.sendMessage(t(p, "arena.defense.yard.done"));
        commandMain(npc, p, r);
    }

    private void repairCrystal(Npc npc, Player p, Run r) {
        final Npc crystal = r.crystal;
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

    private void buffDefenders(Npc npc, Player p, Run r) {
        if (!charge(p, ctx.config().getInt("DefenseBuffPrice"))) {
            return;
        }
        final int seconds = Math.max(1, ctx.config().getInt("DefenseBuffSeconds"));
        final int[][] pack = { { 1204, 2 }, { 1040, 3 }, { 1036, 2 }, { 1068, 3 }, { 1045, 6 }, { 1086, 2 }, { 1062, 2 } };
        for (Member m : r.members) {
            final Player o = World.getPlayer(m.id);
            if ((o != null) && o.isOnline() && !o.isDead() && (o.getInstanceId() == r.instanceId)) {
                applyBuff(npc, o, pack, seconds);
            }
        }
        for (Npc g : r.guards) {
            if ((g != null) && !g.isDead() && g.isSpawned()) {
                applyBuff(npc, g, pack, seconds);
            }
        }
        p.sendMessage(t(p, "arena.defense.yard.done"));
        commandMain(npc, p, r);
    }

    private static void applyBuff(Creature caster, Creature target, int[][] pack, int seconds) {
        for (int[] b : pack) {
            final Skill s = SkillData.getInstance().getSkill(b[0], b[1]);
            if (s == null) {
                continue;
            }
            s.applyEffects(caster, target);
            final BuffInfo info = target.getEffectList().getBuffInfoBySkillId(b[0]);
            if (info != null) {
                info.setAbnormalTime(seconds);
            }
        }
    }

    private void hirePage(Npc npc, Player p, Run r) {
        final StringBuilder sb = html(t(p, "arena.defense.yard.hireTitle"));
        sb.append(t(p, "arena.defense.yard.hire", livingGuards(r), ctx.config().getInt("DefenseGuardLimit"))).append("<br><br>");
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
        if (!DefenseCommand.canHire(livingGuards(r), ctx.config().getInt("DefenseGuardLimit"))) {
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
        final int slot = r.guards.size();
        final Npc hired = Quest.addSpawn(DefenseCommand.guardId(tier, role), at.x() + 40 + (slot * 30), at.y() + 40, at.z(), at.heading(), false, 0, false, r.instanceId);
        if ((hired == null) || !hired.isAttackable()) {
            p.addAdena(ItemProcessType.REWARD, cost, npc, false);
            ctx.log().warn("defense guard did not spawn: " + DefenseCommand.guardId(tier, role));
            p.sendMessage(t(p, "arena.defense.fail"));
            return;
        }
        final int[] hpMul = ints("DefenseGuardHpMul", 3);
        final int[] atkMul = ints("DefenseGuardAtkMul", 3);
        final double hp = (tier < hpMul.length ? Math.max(100, hpMul[tier]) : 100) / 100.0;
        final double atk = (tier < atkMul.length ? Math.max(100, atkMul[tier]) : 100) / 100.0;
        if (hp > 1.01) {
            hired.addStatFunc(new FuncMul(Stat.MAX_HP, 0x50, hired, hp, null));
        }
        if (atk > 1.01) {
            hired.addStatFunc(new FuncMul(Stat.POWER_ATTACK, 0x50, hired, atk, null));
            hired.addStatFunc(new FuncMul(Stat.MAGIC_ATTACK, 0x50, hired, atk, null));
        }
        hired.setCurrentHp(hired.getMaxHp());
        hired.setCurrentMp(hired.getMaxMp());
        hired.setRandomWalking(false);
        r.guards.add(hired);
        p.sendMessage(t(p, "arena.defense.yard.done"));
        hirePage(npc, p, r);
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

    private static int livingGuards(Run r) {
        int n = 0;
        for (Npc g : r.guards) {
            if ((g != null) && !g.isDead() && g.isSpawned()) {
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
        final List<Integer> classes = BotRules.partyBots(n, r.members.size() + n, BotRules.pool(ctx.config().getString("BotClasses"), Loadouts.classes()), ThreadLocalRandom.current());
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
                    supply.markPve(b, r.instanceId, Set.of(), false);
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

    /** Bots hunt the living mobs of the wave, and stand still before it and on the break. */
    private void markBots(Run r) {
        final BotSupply supply = matches.bots;
        if (supply == null) {
            return;
        }
        final Set<Integer> mobs = new HashSet<>();
        for (Npc n : r.mobs) {
            if ((n != null) && n.isSpawned() && !n.isDead()) {
                mobs.add(n.getObjectId());
            }
        }
        final boolean go = (r.phase == Phase.FIGHT) && !mobs.isEmpty();
        for (Member m : r.members) {
            if (!m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline()) {
                supply.markPve(p, r.instanceId, mobs, go && !p.isDead());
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
    private void promote(Player p, int goal) {
        for (int i = 0; i < 4; i++) {
            final int next = DefenseShop.stepToward(p.getPlayerClass().getId(), goal, p.getLevel());
            if (next <= 0) {
                return;
            }
            if (p.hasSummon()) {
                p.getSummon().unSummon(p);
            }
            final PlayerClass old = p.getPlayerClass();
            p.setPlayerClass(next);
            p.setBaseClass(next);
            ArenaLoadout.relearn(p, old);
            p.checkPlayerSkills();
        }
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
            }
        }
        r.members.clear();
        r.phase = Phase.END;
        for (Npc n : r.mobs) {
            if ((n != null) && n.isSpawned()) {
                n.deleteMe();
            }
        }
        r.mobs.clear();
        for (int id : r.mobIds) {
            tracked.remove(id);
            paid.remove(id);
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
            if ((n != null) && n.isSpawned()) {
                n.deleteMe();
            }
        }
        r.guards.clear();
        if (r.crystal != null) {
            crystals.remove(r.crystal.getObjectId());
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
}
