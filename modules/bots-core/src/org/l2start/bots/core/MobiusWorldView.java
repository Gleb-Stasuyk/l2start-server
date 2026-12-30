package org.l2start.bots.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.type.WeaponType;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.AbnormalType;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;
import org.l2start.bots.api.BotEvent;
import org.l2start.bots.api.DropView;
import org.l2start.bots.api.Geo;
import org.l2start.bots.api.NpcView;
import org.l2start.bots.api.PlayerView;
import org.l2start.bots.api.Pos;
import org.l2start.bots.api.SelfView;
import org.l2start.bots.api.SkillView;
import org.l2start.bots.api.WorldView;

/** The {@link WorldView} of one tick, read from the stock objects. Lists are built on first use. */
final class MobiusWorldView implements WorldView {
    static final int MAX_OBJECTS = 64;
    /**
     * Stock {@code OlympiadGame.portPlayersToArena} puts the two contestants at stadium x +900 and x -900: 1800 apart,
     * farther than the default {@code ViewRadius} (1500). With the plain radius the rival is never in
     * {@link #players()}, the brain reports "olympiad: no rival" and both bots stand until the 6-minute draw.
     */
    static final int OLYMPIAD_SPREAD = 1800;
    /** Player radius inside an olympiad match: the whole stadium (spread + drift), still within neighbour regions. */
    static final int OLYMPIAD_VIEW = 2200;

    /** Radius for {@link #players()}: at least the whole stadium while in an olympiad match. */
    static int playersRadius(int radius, boolean inOlympiadMatch) {
        return inOlympiadMatch ? Math.max(radius, OLYMPIAD_VIEW) : radius;
    }

    private final Player p;
    private final BotRegistry registry;
    private final int radius;
    private final List<BotEvent> events;
    private final SelfView self;
    private List<NpcView> npcs;
    private List<PlayerView> players;
    private List<DropView> drops;

    MobiusWorldView(Player p, BotRegistry registry, int radius, List<BotEvent> events) {
        this.p = p;
        this.registry = registry;
        this.radius = radius;
        this.events = events;
        self = buildSelf();
    }

    static Pos pos(WorldObject o) {
        return new Pos(o.getX(), o.getY(), o.getZ());
    }

    private SelfView buildSelf() {
        final List<SkillView> skills = new ArrayList<>();
        for (Skill s : p.getSkills().values()) {
            if (!s.isActive()) {
                continue;
            }
            SkillView.Kind kind = SkillView.Kind.OTHER;
            int left = 0;
            if (s.getTargetType() == TargetType.ONE) {
                if (s.hasEffectType(EffectType.MAGICAL_ATTACK)) {
                    kind = SkillView.Kind.NUKE;
                } else if (s.hasEffectType(EffectType.PHYSICAL_ATTACK)) {
                    kind = SkillView.Kind.STRIKE;
                }
            }
            if ((kind == SkillView.Kind.OTHER) && corpse(s)) {
                kind = SkillView.Kind.CORPSE; // Sweeper; also the necromancer's summons from a body
            } else if ((kind == SkillView.Kind.OTHER) && (s.hasEffectType(EffectType.SUMMON) || s.hasEffectType(EffectType.SUMMON_PET))) {
                kind = SkillView.Kind.SUMMON;
            }
            if ((kind == SkillView.Kind.OTHER) && !s.isDebuff()) {
                if (s.isToggle()) {
                    kind = SkillView.Kind.TOGGLE;
                    left = p.getEffectList().isAffectedBySkill(s.getId()) ? -1 : 0;
                } else if (selfBuff(s)) {
                    kind = SkillView.Kind.BUFF;
                    final BuffInfo on = s.getAbnormalType() == AbnormalType.NONE ? p.getEffectList().getBuffInfoBySkillId(s.getId()) : p.getEffectList().getBuffInfoByAbnormalType(s.getAbnormalType());
                    left = on == null ? 0 : Math.max(1, on.getTime());
                }
            }
            skills.add(new SkillView(s.getId(), s.getLevel(), kind, s.getMpConsume(), s.getCastRange(), !p.isSkillDisabled(s), left, Math.max(0, s.getItemConsumeId()),
                Math.max(0, s.getItemConsumeCount())));
        }
        skills.sort(Comparator.comparingInt(SkillView::id));
        final int level = p.getLevel();
        double expPct = 0;
        try {
            final long from = ExperienceData.getInstance().getExpForLevel(level);
            final long to = ExperienceData.getInstance().getExpForLevel(level + 1);
            expPct = to > from ? ((p.getExp() - from) * 100.0) / (to - from) : 0;
        } catch (RuntimeException ignored) {
            // max level
        }
        final WorldObject t = p.getTarget();
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId()); // stage E6: a PvP arena match looks like an olympiad game
        final boolean pvpArena = (arena != null) && !arena.pve();
        final Summon pet = p.getSummon();
        final boolean petUp = (pet != null) && pet.isSpawned() && !pet.isDead();
        final WorldObject petTarget = petUp ? pet.getTarget() : null;
        return new SelfView(p.getObjectId(), p.getName(), p.getPlayerClass().getId(), p.isMageClass(), level, expPct, p.getSp(), p.getCurrentHp(), p.getMaxHp(),
            p.getCurrentMp(), p.getMaxMp(), pos(p), p.isDead(), p.isSitting(), p.isMoving(), p.isInCombat(), p.isAttackingNow(), p.isCastingNow(), t == null ? 0 : t.getObjectId(),
            p.isInsideZone(ZoneId.PEACE) || p.isInsideZone(ZoneId.TOWN), p.isTeleporting(), String.valueOf(p.getAI().getIntention()), p.getActiveWeaponInstance() != null, List.copyOf(skills),
            p.getCurrentCp(), p.getMaxCp(), p.getPhysicalAttackRange(), (p.getActiveWeaponItem() != null) && (p.getActiveWeaponItem().getItemType() == WeaponType.BOW),
            p.getCharges(), petUp ? pet.getObjectId() : 0, petUp && (pet.getMaxHp() > 0) ? (pet.getCurrentHp() * 100) / pet.getMaxHp() : 0, petTarget == null ? 0 : petTarget.getObjectId(),
            p.getClanId(), p.isClanLeader(), pvpArena || p.isInOlympiadMode(), pvpArena ? arena.gameId() : p.getOlympiadGameId(),
            pvpArena ? arena.started() : p.isOlympiadStart());
    }

    @Override
    public SelfView self() {
        return self;
    }

    @Override
    public boolean arenaPve() {
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
        return (arena != null) && arena.pve();
    }

    @Override
    public boolean arenaGo() {
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
        return (arena != null) && arena.pve() && arena.started();
    }

    @Override
    public boolean arenaWaveFight() {
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
        return (arena != null) && arena.defense() && arena.waveFight();
    }

    @Override
    public java.util.Set<Integer> arenaMobs() {
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
        return ((arena != null) && arena.pve()) ? arena.enemies() : java.util.Set.of();
    }

    @Override
    public java.util.Set<Integer> arenaRivals() {
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
        return ((arena != null) && arena.pve()) ? arena.rivals() : java.util.Set.of();
    }

    @Override
    public boolean arenaDefense() {
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
        return (arena != null) && arena.defense();
    }

    @Override
    public int arenaGameId() {
        final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
        return arena == null ? 0 : arena.gameId();
    }

    @Override
    public org.l2start.bots.arena.ArenaFight.BuffGather arenaBuffGather() {
        final int gid = arenaGameId();
        return gid <= 0 ? null : new ArenaFightBoard().buffGather(gid);
    }

    @Override
    public boolean tryArenaBuffGather(int atObjectId, long warnUntil, long holdUntil) {
        final int gid = arenaGameId();
        return (gid > 0) && new ArenaFightBoard().tryBuffGather(gid, atObjectId, warnUntil, holdUntil);
    }

    @Override
    public void refreshArenaBuffGather(int atObjectId, long holdUntil) {
        final int gid = arenaGameId();
        if (gid > 0) {
            new ArenaFightBoard().refreshBuffGather(gid, atObjectId, holdUntil);
        }
    }

    @Override
    public void endArenaBuffGather(int atObjectId) {
        final int gid = arenaGameId();
        if (gid > 0) {
            new ArenaFightBoard().endBuffGather(gid, atObjectId);
        }
    }

    NpcView view(Npc n) {
        boolean engaged = false;
        int targetId = 0;
        final WorldObject t = n.getTarget();
        final Summon own = p.getSummon(); // the bot's own summon fights for the bot: not "someone else"
        if (t != null) {
            targetId = t.getObjectId();
            engaged = (t != p) && (t != own) && t.isPlayable() && !ours(t);
        }
        if (!engaged && (n instanceof Attackable a)) {
            for (Creature c : a.getAggroList().keySet()) {
                if ((c != p) && (c != own) && c.isPlayable() && !ours(c)) {
                    engaged = true;
                    break;
                }
            }
        }
        final Pos at = pos(n);
        return new NpcView(n.getObjectId(), n.getId(), n.getName(), n.getLevel(), at, at.distance(self.pos()), n.getMaxHp() <= 0 ? 0 : (n.getCurrentHp() * 100) / n.getMaxHp(), n.isDead(),
            n.isMonster(), n.isAggressive(), n.isAutoAttackable(p), targetId, engaged, n.getPhysicalAttackRange(), n.isAttackingNow(), aggroRange(n),
            n.getHeading(), n.isUndead(), (n instanceof Attackable a) && a.isSpoiled(), n.isChampion());
    }

    @Override
    public List<NpcView> npcs() {
        if (npcs == null) {
            final List<NpcView> l = new ArrayList<>();
            for (Npc n : World.getVisibleObjectsInRange(p, Npc.class, radius)) {
                l.add(view(n));
            }
            l.sort(Comparator.comparingDouble(NpcView::distance));
            npcs = l.size() > MAX_OBJECTS ? List.copyOf(l.subList(0, MAX_OBJECTS)) : l;
        }
        return npcs;
    }

    @Override
    public List<PlayerView> players() {
        if (players == null) {
            final List<PlayerView> l = new ArrayList<>();
            final ArenaFightBoard.Entry arena = ArenaFightBoard.get(p.getObjectId());
            final boolean pvpArena = (arena != null) && !arena.pve();
            for (Player o : World.getVisibleObjectsInRange(p, Player.class, playersRadius(radius, self.inOlympiadMatch()))) {
                final boolean rival = pvpArena && arena.enemies().contains(o.getObjectId()) && !o.isDead();
                final Pos at = pos(o);
                final WorldObject t = o.getTarget();
                final boolean theirPeace = o.isInsideZone(ZoneId.PEACE) || o.isInsideZone(ZoneId.TOWN);
                l.add(new PlayerView(o.getObjectId(), o.getName(), o.getLevel(), o.getPlayerClass().getId(), at, at.distance(self.pos()), o.getKarma(), o.getPvpFlag() != 0, o.isInCombat(),
                    t == null ? 0 : t.getObjectId(), registry.isBot(o), o.isInStoreMode(), o.getLastFolkNPC() != null, !theirPeace, o.getClanId(),
                    o.getMaxHp() <= 0 ? 0 : (o.getCurrentHp() * 100) / o.getMaxHp(), o.getHeading(), pvpArena ? rival : o.isInOlympiadMode(), pvpArena ? (rival ? arena.gameId() : -1) : o.getOlympiadGameId()));
            }
            l.sort(Comparator.comparingDouble(PlayerView::distance));
            players = l.size() > MAX_OBJECTS ? List.copyOf(l.subList(0, MAX_OBJECTS)) : l;
        }
        return players;
    }

    private List<org.l2start.bots.api.PartyMember> party;

    @Override
    public List<org.l2start.bots.api.PartyMember> party() {
        if (party == null) {
            final List<org.l2start.bots.api.PartyMember> l = new ArrayList<>();
            final org.l2jmobius.gameserver.entity.groups.Party pt = p.getParty();
            if (pt != null) {
                for (Player o : pt.getMembers()) {
                    if ((o == null) || (o == p) || !o.isOnline()) {
                        continue;
                    }
                    final Pos at = pos(o);
                    final WorldObject t = o.getTarget();
                    l.add(new org.l2start.bots.api.PartyMember(o.getObjectId(), o.getName(), o.getPlayerClass().getId(), o.getLevel(), at, at.distance(self.pos()),
                        o.getMaxHp() <= 0 ? 0 : (o.getCurrentHp() * 100) / o.getMaxHp(), o.getMaxMp() <= 0 ? 0 : (o.getCurrentMp() * 100) / o.getMaxMp(), o.isDead(),
                        t == null ? 0 : t.getObjectId(), pt.isLeader(o), registry.isBot(o), o.isSitting()));
                }
            }
            party = l;
        }
        return party;
    }

    @Override
    public org.l2start.bots.api.PartyMember playerAnywhere(int objectId) {
        final Player o = World.getPlayer(objectId);
        if ((o == null) || !o.isOnline()) {
            return null;
        }
        final Pos at = pos(o);
        final WorldObject t = o.getTarget();
        return new org.l2start.bots.api.PartyMember(o.getObjectId(), o.getName(), o.getPlayerClass().getId(), o.getLevel(), at, at.distance(self.pos()),
            o.getMaxHp() <= 0 ? 0 : (o.getCurrentHp() * 100) / o.getMaxHp(), o.getMaxMp() <= 0 ? 0 : (o.getCurrentMp() * 100) / o.getMaxMp(), o.isDead(),
            t == null ? 0 : t.getObjectId(), true, registry.isBot(o), o.isSitting());
    }

    @Override
    public boolean partyLeader() {
        final org.l2jmobius.gameserver.entity.groups.Party pt = p.getParty();
        return (pt == null) || pt.isLeader(p);
    }

    /** A party member of the bot (or its summon): its fights are not "someone else's". */
    private boolean ours(WorldObject t) {
        final org.l2jmobius.gameserver.entity.groups.Party pt = p.getParty();
        if ((pt == null) || !(t instanceof Creature c)) {
            return false;
        }
        final Player owner = c instanceof Player pl ? pl : c instanceof Summon s ? s.getOwner() : null;
        return (owner != null) && (owner.getParty() == pt);
    }

    @Override
    public List<DropView> drops() {
        if (drops == null) {
            final List<DropView> l = new ArrayList<>();
            for (Item it : World.getVisibleObjectsInRange(p, Item.class, radius)) {
                final Pos at = pos(it);
                final boolean mine = !it.getDropProtection().isProtected() || (it.getDropProtection().getOwner() == p);
                l.add(new DropView(it.getObjectId(), it.getId(), it.getCount(), at, at.distance(self.pos()), mine));
            }
            l.sort(Comparator.comparingDouble(DropView::distance));
            drops = l.size() > MAX_OBJECTS ? List.copyOf(l.subList(0, MAX_OBJECTS)) : l;
        }
        return drops;
    }

    @Override
    public List<BotEvent> events() {
        return events;
    }

    @Override
    public Geo geo() {
        // Use the bot's instance so door checks see open instance gates (Dominion/Defense/arena),
        // not closed world copies of the same door id (MobiusGeo.INSTANCE is world/0 only).
        final int iid = p.getInstanceId();
        return iid > 0 ? new MobiusGeo(iid) : MobiusGeo.INSTANCE;
    }

    @Override
    public long itemCount(int itemId) {
        return p.getInventory().getInventoryItemCount(itemId, -1, false);
    }

    @Override
    public NpcView npc(int objectId) {
        final WorldObject o = World.findObject(objectId);
        if (o instanceof Npc n) {
            return view(n);
        }
        // Campaign gates: a PvE-marked bot hunts a closed attackable door only when the arena module listed it among its targets.
        if ((o instanceof Door d) && arenaPve() && arenaMobs().contains(objectId)) {
            return doorView(d);
        }
        // Campaign rivals: an allied PvE bot fights an enemy player only when the campaign listed it among its rivals.
        if ((o instanceof Player rival) && (rival != p) && arenaPve() && arenaRivals().contains(objectId)) {
            return rivalView(rival);
        }
        return null;
    }

    /** An enemy campaign player as a hunt target. */
    private NpcView rivalView(Player o) {
        final Pos at = pos(o);
        final WorldObject t = o.getTarget();
        final boolean gone = o.isDead() || !o.isOnline() || (o.getInstanceId() != p.getInstanceId());
        return new NpcView(o.getObjectId(), o.getPlayerClass().getId(), o.getName(), o.getLevel(), at, at.distance(self.pos()),
            o.getMaxHp() <= 0 ? 0 : (o.getCurrentHp() * 100) / o.getMaxHp(), gone,
            false, true, !gone && o.isAutoAttackable(p), t == null ? 0 : t.getObjectId(), false, o.getPhysicalAttackRange(), o.isAttackingNow(),
            0, o.getHeading(), false, false, false);
    }

    /** A door as a hunt target: dead or open = done, so the bot moves on through the passage. */
    private NpcView doorView(Door d) {
        final Pos at = pos(d);
        final boolean done = d.isDead() || d.isOpen() || !d.isAttackableDoor();
        return new NpcView(d.getObjectId(), d.getId(), d.getName(), d.getLevel(), at, at.distance(self.pos()),
            d.getMaxHp() <= 0 ? 0 : (d.getCurrentHp() * 100) / d.getMaxHp(), done,
            false, false, !done && !d.isInvul(), 0, false, NpcView.MELEE, false, 0, d.getHeading(), false, false, false);
    }

    @Override
    public int bossKind(int objectId) {
        if (!(World.findObject(objectId) instanceof Npc n)) {
            return BOSS_NONE;
        }
        if (n instanceof org.l2jmobius.gameserver.entity.actor.instance.GrandBoss) {
            return BOSS_EPIC;
        }
        if (n.isRaidMinion()) {
            return BOSS_MINION;
        }
        return n.isRaid() ? BOSS_RAID : BOSS_NONE;
    }

    @Override
    public List<PartyPet> partyPets() {
        final List<PartyPet> out = new ArrayList<>();
        final org.l2jmobius.gameserver.entity.groups.Party pt = p.getParty();
        final List<Player> owners = pt == null ? List.of(p) : pt.getMembers();
        final Pos me = pos(p);
        for (Player o : owners) {
            final Summon s = o == null ? null : o.getSummon();
            if ((s == null) || !s.isSpawned()) {
                continue;
            }
            final Pos at = pos(s);
            out.add(new PartyPet(s.getObjectId(), o.getObjectId(), s.getName(), at, at.distance(me), s.isDead()));
        }
        return out;
    }

    @Override
    public int buffState(int objectId, int skillId) {
        if (!(World.findObject(objectId) instanceof Creature)) {
            return BUFF_UNKNOWN;
        }
        return buffInfo(objectId, skillId) == null ? BUFF_OFF : BUFF_ON;
    }

    @Override
    public int buffSecondsLeft(int objectId, int skillId) {
        final BuffInfo info = buffInfo(objectId, skillId);
        return info == null ? 0 : Math.max(0, info.getTime());
    }

    private static BuffInfo buffInfo(int objectId, int skillId) {
        if (!(World.findObject(objectId) instanceof Creature c)) {
            return null;
        }
        if (c.getEffectList().isAffectedBySkill(skillId)) {
            return c.getEffectList().getBuffInfoBySkillId(skillId);
        }
        final Skill s = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(skillId, 1);
        if ((s != null) && (s.getAbnormalType() != null) && (s.getAbnormalType() != AbnormalType.NONE)) {
            return c.getEffectList().getBuffInfoByAbnormalType(s.getAbnormalType());
        }
        return null;
    }

    /** Aggro range of an aggressive monster (NPC data; the usual 300 when the data has none), else 0. */
    static int aggroRange(Npc n) {
        if (!n.isAggressive()) {
            return 0;
        }
        final int r = n.getTemplate().getAggroRange();
        return r > 0 ? r : NpcView.AGGRO;
    }

    /** Used on a dead monster's body (Sweeper). */
    static boolean corpse(Skill s) {
        return switch (s.getTargetType()) {
            case CORPSE_MOB -> true;
            default -> false;
        };
    }

    /**
     * A lasting good effect a player can put on himself (phase 4b): continuous, 2 minutes or longer (no short panic
     * skills like Ultimate Defense or Frenzy), cast on himself, the party or a friendly target, no items consumed, no
     * dances or songs (they need a party around).
     */
    static boolean selfBuff(Skill s) {
        if (!s.isContinuous() || s.isToggle() || s.isDebuff() || s.isDance() || s.isHealingPotionSkill() || (s.getAbnormalTime() < 120) || (s.getItemConsumeCount() > 0)
            || (s.getAbnormalType() == null)) {
            return false;
        }
        return switch (s.getTargetType()) {
            case SELF, ONE, PARTY, CLAN, PARTY_CLAN, AURA_FRIENDLY, PARTY_MEMBER, CLAN_MEMBER -> s.getEffectPoint() >= 0;
            default -> false;
        };
    }
}
