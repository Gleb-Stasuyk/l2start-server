package org.l2start.modules.arena;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.HennaData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.enums.creature.Team;
import org.l2jmobius.gameserver.entity.actor.enums.player.ShortcutType;
import org.l2jmobius.gameserver.entity.actor.holders.player.Shortcut;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.groups.PartyDistributionType;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.entity.item.Henna;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.mechanics.options.Augmentation;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.stats.Stat;
import org.l2jmobius.gameserver.mechanics.stats.functions.FuncMul;
import org.l2jmobius.gameserver.mechanics.stats.functions.FuncSet;
import org.l2jmobius.gameserver.network.serverpackets.EtcStatusUpdate;
import org.l2jmobius.gameserver.network.serverpackets.ExAutoSoulShot;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.network.serverpackets.ShortcutInit;
import org.l2jmobius.gameserver.util.StatSet;
import org.l2start.platform.api.ModuleContext;

/**
 * Seven Seals ("Семь печатей") five-chapter story campaign for solo or party play (with optional allied bots).
 *
 * Isolation & persistence:
 * - Entering Campaign Hub (Giran) or launching a chapter snapshots the player's Arena lobby state into
 *   {@code mod_arena_campaign_stash} and loads their persistent campaign character from
 *   {@code mod_arena_campaign_progress} (starting at level 20 D-grade on chapter 1).
 * - Between chapters in Giran Hub, players keep their campaign level/gear/adena, talk to the Keeper of the Seals
 *   (NPC 95130), change profession via Class Master, and buy gear via the paid GM Shop.
 * - Exiting Campaign mode saves progress to {@code mod_arena_campaign_progress} and restores the Arena lobby
 *   character from {@code mod_arena_campaign_stash}.
 * - Friends joining a later chapter automatically receive catch-up level, grade gear, and starter adena.
 */
final class ArenaCampaign {
    static final int KEEPER_NPC_ID = CampaignRules.KEEPER_NPC_ID;
    static final int PRISONER_NPC_ID = CampaignRules.PRISONER_NPC_ID;

    private static final int[] SOULSHOTS = { 1463, 1464, 1465, 1466, 1467 };
    private static final int[] SPIRITSHOTS = { 3948, 3949, 3950, 3951, 3952 };
    private static final int[] ARROWS = { 1341, 1342, 1343, 1344, 1345 };
    private static final int[][] JEWELS = {
        { 850, 850, 881, 881, 913 },
        { 857, 857, 888, 888, 919 },
        { 864, 864, 895, 895, 926 },
        { 862, 862, 893, 893, 924 },
        { 858, 858, 889, 889, 920 }
    };
    private static final int HP_POTION = 1539;
    private static final int MP_POTION = 728;
    private static final Object BARRIER_OWNER = new Object();
    private static final Object FURY_OWNER = new Object();
    private static final Object BOT_WEIGHT_OWNER = new Object();

    private final ModuleContext ctx;
    private final ArenaModule module;
    ArenaMatches matches;
    ArenaWaves waves;
    ArenaFfa ffa;
    ArenaDefense defense;
    ArenaDominion dominion;
    ArenaShop gmShop;

    /** Players currently wearing their campaign character in Giran Hub (instance 0) or inside a chapter run. */
    private final Set<Integer> inCampaign = ConcurrentHashMap.newKeySet();
    /** Active chapter run per player/allied-bot objectId. */
    private final Map<Integer, Run> runs = new ConcurrentHashMap<>();
    /** Enemy bot objectId -> active chapter run (Chapter 4 garrison / Chapter 5 Phase 3 champions). */
    private final Map<Integer, Run> enemyBotOf = new ConcurrentHashMap<>();
    /** All currently active chapter runs. */
    private final Set<Run> allRuns = ConcurrentHashMap.newKeySet();
    /** Item objectIds belonging to active campaign characters (cannot be traded/dropped into Arena lobby). */
    private final Set<Integer> lockedItems = ConcurrentHashMap.newKeySet();

    enum Phase {
        ACTIVE,
        END
    }

    static final class Member {
        final int id;
        final String name;
        final boolean bot;
        int goal;
        int botGrade = -1;
        long reviveAt;

        Member(Player p, boolean bot) {
            this.id = p.getObjectId();
            this.name = p.getName();
            this.bot = bot;
        }
    }

    final class Run {
        final int leaderId;
        final String leaderName;
        final CampaignRules.Chapter chapter;
        final int instanceId;
        final boolean withBots;
        final long startedAt = System.currentTimeMillis();
        final List<Member> members = new ArrayList<>();
        final List<Npc> mobs = new ArrayList<>();
        final Set<Integer> mobIds = ConcurrentHashMap.newKeySet();
        final List<Member> enemyBots = new ArrayList<>();
        final Set<Integer> enemyBotIds = ConcurrentHashMap.newKeySet();
        final List<Npc> objectives = new ArrayList<>(); // prisoners (Ch1), altars (Ch2), pillars (Ch5)
        final Set<Integer> freedPrisoners = ConcurrentHashMap.newKeySet();
        final Set<Integer> outerDoorIds = ConcurrentHashMap.newKeySet();
        final Set<Integer> innerDoorIds = ConcurrentHashMap.newKeySet();

        Phase phase = Phase.ACTIVE;
        int stage = 1;
        int kills;
        long adenaEarned;
        boolean botsComing;
        boolean enemyBotsComing;

        // Chapter 2: Catacombs periodic undead raise
        int altarsDestroyed;
        long nextRaiseAt;

        // Chapter 3: Caravan escort
        Npc cart;
        int waypointIdx;
        boolean ambushActive;
        int ambushesCleared;
        long nextCartMoveAt;

        // Chapter 4: Assault gates
        boolean outerBreached;
        boolean innerBreached;

        // Chapter 5: Multi-phase final boss
        Npc boss;
        int bossPhase = 1;
        boolean bossShielded;
        int pillarsDestroyed;

        Run(Player leader, CampaignRules.Chapter chapter, int instanceId, boolean withBots) {
            this.leaderId = leader.getObjectId();
            this.leaderName = leader.getName();
            this.chapter = chapter;
            this.instanceId = instanceId;
            this.withBots = withBots;
        }

        boolean hasOnlinePlayer() {
            for (Member m : members) {
                if (m.bot) {
                    continue;
                }
                final Player p = World.getPlayer(m.id);
                if ((p != null) && p.isOnline() && (p.getInstanceId() == instanceId)) {
                    return true;
                }
            }
            return false;
        }

        int groupSize() {
            return Math.max(1, members.size());
        }

        int avgLevel() {
            int sum = 0;
            int cnt = 0;
            for (Member m : members) {
                if (m.bot) {
                    continue;
                }
                final Player p = World.getPlayer(m.id);
                if ((p != null) && p.isOnline()) {
                    sum += p.getLevel();
                    cnt++;
                }
            }
            return cnt == 0 ? chapter.baseLevel : (sum / cnt);
        }
    }

    record ProgressRow(
        int chapter,
        int chaptersCleared,
        int level,
        int classId,
        int baseClass,
        long exp,
        int sp,
        long adena,
        String hennas,
        String shortcuts,
        String items,
        int completions
    ) {
    }

    private record StashRow(
        int level,
        int classId,
        int baseClass,
        long exp,
        int sp,
        long adena,
        int deathPenalty,
        String hennas,
        String shortcuts,
        String items
    ) {
    }

    ArenaCampaign(ModuleContext ctx, ArenaModule module) {
        this.ctx = ctx;
        this.module = module;
    }

    /** True when the player is wearing their campaign character (in Giran Hub OR inside a chapter instance). */
    boolean active(Player p) {
        if (p == null) {
            return false;
        }
        final int oid = p.getObjectId();
        return inCampaign.contains(oid) || runs.containsKey(oid) || enemyBotOf.containsKey(oid);
    }

    /** True only while inside a chapter instance (not Giran Hub). */
    boolean inInstance(Player p) {
        return (p != null) && (runs.containsKey(p.getObjectId()) || enemyBotOf.containsKey(p.getObjectId()));
    }

    /** Paid GM Shop is open while in Campaign Hub (Giran, instance 0, alive). */
    boolean shopOpen(Player p) {
        return (p != null) && !p.isDead() && inCampaign.contains(p.getObjectId()) && !runs.containsKey(p.getObjectId()) && (p.getInstanceId() == 0);
    }

    int running() {
        return allRuns.size();
    }

    /** Allow Chapter 3 ambush mobs to attack the Artifact Caravan NPC. */
    boolean allowFight(Creature target, Creature attacker) {
        if ((target == null) || (attacker == null) || (target.getInstanceId() == 0)) {
            return false;
        }
        for (Run r : allRuns) {
            if ((r.instanceId == target.getInstanceId()) && (r.cart != null) && (r.cart.getObjectId() == target.getObjectId()) && r.mobIds.contains(attacker.getObjectId())) {
                return true;
            }
        }
        return false;
    }

    /** Prevent players and allied bots from damaging the Artifact Caravan or each other. */
    boolean protectCart(Creature target, Creature attacker) {
        if ((target == null) || (attacker == null)) {
            return false;
        }
        final int tid = target.getObjectId();
        final int aid = attacker.getObjectId();
        if (runs.containsKey(aid)) {
            final Run r = runs.get(aid);
            if ((r != null) && (r.cart != null) && (r.cart.getObjectId() == tid)) {
                return true;
            }
            if ((r != null) && (runs.get(tid) == r)) {
                return true;
            }
        }
        return false;
    }

    boolean locked(Item item) {
        return (item != null) && lockedItems.contains(item.getObjectId());
    }

    synchronized void markBought(Player p, Item it) {
        if ((p != null) && (it != null) && inCampaign.contains(p.getObjectId())) {
            lockedItems.add(it.getObjectId());
        }
    }

    private boolean otherModeBusy(Player p) {
        return ((matches != null) && matches.inMatch(p))
            || ((waves != null) && waves.active(p))
            || ((ffa != null) && ffa.involved(p))
            || ((defense != null) && defense.active(p))
            || ((dominion != null) && (dominion.active(p) || dominion.queued(p)));
    }

    private String t(Player p, String key, Object... args) {
        return ctx.i18n().get(p, key, args);
    }

    // -------------------------------------------------------------------------
    // Story NPC (95130) & Giran Campaign Hub
    // -------------------------------------------------------------------------

    synchronized void show(Npc npc, Player p) {
        if ((npc == null) || (p == null)) {
            return;
        }
        final ProgressRow prog = loadProgress(p.getObjectId()).orElse(null);
        final int unlocked = (prog == null) ? 1 : Math.max(1, Math.min(CampaignRules.CHAPTER_COUNT, prog.chapter()));
        final int cleared = (prog == null) ? 0 : prog.chaptersCleared();
        final boolean hub = inCampaign.contains(p.getObjectId()) && !runs.containsKey(p.getObjectId());
        final CampaignRules.Chapter cur = CampaignRules.Chapter.of(unlocked);

        final StringBuilder sb = new StringBuilder(2048);
        sb.append("<html><title>").append(t(p, "arena.campaign.title")).append("</title><body><center>");
        sb.append("<font color=\"LEVEL\">Кампания «Семь печатей»</font><br>");
        sb.append("<img src=\"L2UI.SquareWhite\" width=270 height=1><br>");
        sb.append("Культисты срывают древние печати Адена. Отряд должен пройти пять глав, чтобы удержать Седьмую Печать.<br1>");
        sb.append("Прогресс сохраняется после каждой главы: уровень, экипировка и адена переносятся дальше.<br><br>");

        sb.append("<font color=\"99CCFF\">Твой прогресс:</font> пройдено глав ").append(cleared).append("/5");
        if ((prog != null) && (prog.completions() > 0)) {
            sb.append(" (полных прохождений: ").append(prog.completions()).append(")");
        }
        sb.append("<br>");
        if (cur != null) {
            sb.append("<font color=\"LEVEL\">Текущая глава ").append(cur.number).append(": ")
                .append(t(p, "arena.campaign." + cur.key + ".name")).append("</font><br1>");
            sb.append(t(p, "arena.campaign." + cur.key + ".brief")).append("<br><br>");
        }

        final String bp = "npc_" + npc.getObjectId() + "_campaign ";
        if (hub) {
            sb.append("<font color=\"00FF00\">Ты в лагере кампании (Гиран).</font> Уровень: ").append(p.getLevel())
                .append(", адена: ").append(p.getAdena()).append("<br><br>");
            sb.append("<table width=260>");
            sb.append("<tr><td align=center>").append(btn("Глава " + unlocked + " (с ботами)", bp + "start " + unlocked + " bots")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Глава " + unlocked + " (без ботов)", bp + "start " + unlocked + " solo")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Смена профессии", bp + "class")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Магазин кампании (GM Shop)", bp + "shop")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Выбор главы / Перепрохождение", bp + "chapters")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Выйти в лобби арены", bp + "exithub")).append("</td></tr>");
            sb.append("</table>");
        } else {
            sb.append("<table width=260>");
            sb.append("<tr><td align=center>").append(btn("Войти в лагерь кампании (Гиран)", bp + "enterhub")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Начать главу " + unlocked + " (с ботами)", bp + "start " + unlocked + " bots")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Начать главу " + unlocked + " (без ботов)", bp + "start " + unlocked + " solo")).append("</td></tr>");
            sb.append("<tr><td align=center>").append(btn("Выбор главы", bp + "chapters")).append("</td></tr>");
            sb.append("</table>");
        }
        sb.append("</center></body></html>");
        p.sendPacket(new NpcHtmlMessage(npc.getObjectId(), sb.toString()));
    }

    synchronized void showChapters(Npc npc, Player p) {
        if ((npc == null) || (p == null)) {
            return;
        }
        final ProgressRow prog = loadProgress(p.getObjectId()).orElse(null);
        final int unlocked = (prog == null) ? 1 : Math.max(1, Math.min(CampaignRules.CHAPTER_COUNT, prog.chapter()));
        final String bp = "npc_" + npc.getObjectId() + "_campaign ";

        final StringBuilder sb = new StringBuilder(2048);
        sb.append("<html><title>Главы кампании</title><body><center>");
        sb.append("<font color=\"LEVEL\">Выбор главы — Семь печатей</font><br>");
        sb.append("<img src=\"L2UI.SquareWhite\" width=270 height=1><br>");
        for (CampaignRules.Chapter c : CampaignRules.Chapter.values()) {
            final boolean open = c.number <= unlocked;
            sb.append("<font color=\"").append(open ? "LEVEL" : "808080").append("\">Глава ")
                .append(c.number).append(". ").append(t(p, "arena.campaign." + c.key + ".name"))
                .append(" (ур. ").append(c.baseLevel).append("+)</font><br1>");
            if (open) {
                sb.append("<table width=250><tr>");
                sb.append("<td align=center>").append(btnSmall("С ботами", bp + "start " + c.number + " bots")).append("</td>");
                sb.append("<td align=center>").append(btnSmall("Без ботов", bp + "start " + c.number + " solo")).append("</td>");
                sb.append("</tr></table><br>");
            } else {
                sb.append("<font color=\"808080\">Заблокировано</font><br>");
            }
        }
        if (prog != null) {
            sb.append("<br>").append(btn("Сбросить кампанию к главе 1", bp + "reset"));
        }
        sb.append("<br>").append(btn("Назад", bp + "show"));
        sb.append("</center></body></html>");
        p.sendPacket(new NpcHtmlMessage(npc.getObjectId(), sb.toString()));
    }

    synchronized void handleNpcCommand(Npc npc, Player p, String command) {
        if ((npc == null) || (p == null)) {
            return;
        }
        final String[] a = command.trim().split("\s+");
        final String what = (a.length > 1) ? a[1].toLowerCase() : "show";
        switch (what) {
            case "enterhub" -> {
                enterHub(p);
                show(npc, p);
            }
            case "exithub" -> {
                exitHub(p);
                show(npc, p);
            }
            case "shop" -> openShop(p);
            case "class" -> {
                if (a.length >= 3) {
                    try {
                        changeClass(npc, p, Integer.parseInt(a[2]));
                    } catch (NumberFormatException ignored) {
                        classPage(npc, p);
                    }
                } else {
                    classPage(npc, p);
                }
            }
            case "chapters" -> showChapters(npc, p);
            case "reset" -> {
                resetProgress(p);
                show(npc, p);
            }
            case "start" -> {
                int ch = 1;
                boolean withBots = true;
                if (a.length >= 3) {
                    try {
                        ch = Integer.parseInt(a[2]);
                    } catch (NumberFormatException ignored) {
                        ch = 1;
                    }
                }
                if (a.length >= 4) {
                    withBots = !a[3].equalsIgnoreCase("solo");
                }
                startChapter(p, ch, withBots);
            }
            case "leave" -> leave(p);
            default -> show(npc, p);
        }
    }

    synchronized void enterHub(Player p) {
        if ((p == null) || inCampaign.contains(p.getObjectId())) {
            return;
        }
        if (!ctx.config().getBoolean("CampaignEnabled")) {
            p.sendMessage(t(p, "arena.campaign.off"));
            return;
        }
        if (otherModeBusy(p)) {
            p.sendMessage(t(p, "arena.campaign.busy", p.getName()));
            return;
        }
        if (!ArenaLoadout.inLobby(p) || (p.getInstanceId() != 0)) {
            p.sendMessage(t(p, "arena.campaign.notLobby", p.getName()));
            return;
        }
        if (p.isSubClassActive()) {
            p.sendMessage(t(p, "arena.campaign.subclass", p.getName()));
            return;
        }
        if (!adoptIntoCampaign(p, CampaignRules.Chapter.BANDIT_LAIR, false)) {
            p.sendMessage(t(p, "arena.campaign.fail"));
            return;
        }
        final ProgressRow prog = loadProgress(p.getObjectId()).orElse(null);
        final int ch = (prog == null) ? 1 : Math.min(CampaignRules.CHAPTER_COUNT, prog.chapter());
        p.sendMessage(t(p, "arena.campaign.hub.enter", ch, p.getLevel()));
    }

    synchronized void exitHub(Player p) {
        if ((p == null) || !inCampaign.contains(p.getObjectId())) {
            return;
        }
        if (runs.containsKey(p.getObjectId())) {
            leave(p);
            return;
        }
        saveProgress(p, null, false);
        restoreLobbyFromStash(p);
        inCampaign.remove(p.getObjectId());
        p.sendMessage(t(p, "arena.campaign.hub.leave"));
    }

    private void openShop(Player p) {
        if (!shopOpen(p)) {
            p.sendMessage("Магазин кампании доступен в лагере кампании в Гиране.");
            return;
        }
        if (gmShop != null) {
            gmShop.handleDefense(p, ArenaShop.PAID);
        }
    }

    private void classPage(Npc npc, Player p) {
        if (!shopOpen(p)) {
            p.sendMessage("Смена профессии доступна в лагере кампании в Гиране.");
            return;
        }
        final String bp = (npc != null) ? ("npc_" + npc.getObjectId() + "_campaign ") : "_bbscampaign ";
        final StringBuilder sb = new StringBuilder(1024);
        sb.append("<html><title>Смена профессии</title><body><center>");
        sb.append("<font color=\"LEVEL\">Смена профессии — Кампания</font><br>");
        sb.append("Текущий класс: <font color=\"LEVEL\">").append(DefenseShop.className(p.getPlayerClass().getId()))
            .append("</font> (ур. ").append(p.getLevel()).append(")<br><br>");
        final List<Integer> next = DefenseShop.offered(p.getPlayerClass().getId(), p.getLevel());
        if (next.isEmpty()) {
            sb.append("На твоём уровне сейчас нет доступной смены профессии (нужен 20, 40 или 76 уровень).<br>");
        } else {
            sb.append("Выбери следующую профессию:<br>");
            for (int id : next) {
                sb.append(btn(DefenseShop.className(id), bp + "class " + id)).append("<br>");
            }
        }
        sb.append("<br>").append(btn("Назад", bp + (npc != null ? "show" : "main")));
        sb.append("</center></body></html>");
        if (npc != null) {
            p.sendPacket(new NpcHtmlMessage(npc.getObjectId(), sb.toString()));
        } else {
            CommunityBoardHandler.separateAndSend(sb.toString(), p);
        }
    }

    private void changeClass(Npc npc, Player p, int classId) {
        if (!shopOpen(p)) {
            return;
        }
        if (!DefenseShop.offered(p.getPlayerClass().getId(), p.getLevel()).contains(classId)) {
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
        p.broadcastUserInfo();
        saveProgress(p, null, false);
        p.sendMessage("Профессия изменена: " + DefenseShop.className(classId) + ".");
        classPage(npc, p);
    }

    private void resetProgress(Player p) {
        if (runs.containsKey(p.getObjectId())) {
            return;
        }
        final boolean wasHub = inCampaign.contains(p.getObjectId());
        if (wasHub) {
            restoreLobbyFromStash(p);
            inCampaign.remove(p.getObjectId());
        }
        try {
            ctx.db().update("DELETE FROM " + ctx.db().table("campaign_progress") + " WHERE char_id = ?", p.getObjectId());
        } catch (SQLException e) {
            ctx.log().warn("campaign reset failed for " + p.getName() + ": " + e.getMessage());
        }
        p.sendMessage("Прогресс кампании «Семь печатей» сброшен к главе 1.");
    }

    // -------------------------------------------------------------------------
    // Chapter launch & party / bot setup
    // -------------------------------------------------------------------------

    synchronized void startChapter(Player leader, int chapterNumber, boolean withBots) {
        if (leader == null) {
            return;
        }
        final boolean enabled = ctx.config().getBoolean("CampaignEnabled");
        final Party party = leader.getParty();
        final boolean isLeader = (party == null) || party.isLeader(leader);
        final List<Player> team = new ArrayList<>();
        if (party != null) {
            for (Player m : party.getMembers()) {
                if ((m != null) && m.isOnline()) {
                    team.add(m);
                }
            }
        } else {
            team.add(leader);
        }
        final ProgressRow leaderProg = loadProgress(leader.getObjectId()).orElse(null);
        final int unlocked = (leaderProg == null) ? 1 : Math.max(1, leaderProg.chapter());
        final List<CampaignRules.Candidate> cands = new ArrayList<>(team.size());
        for (Player m : team) {
            final boolean inLoc = (m.getInstanceId() == 0) && ArenaLoadout.inLobby(m);
            final boolean busy = otherModeBusy(m) || runs.containsKey(m.getObjectId());
            cands.add(new CampaignRules.Candidate(m.getName(), inLoc, busy, m.isSubClassActive()));
        }
        final CampaignRules.Verdict v = CampaignRules.canStart(enabled, chapterNumber, isLeader, unlocked, cands);
        if (v != CampaignRules.Verdict.OK) {
            reportVerdict(leader, v, unlocked, team);
            return;
        }
        final CampaignRules.Chapter chapter = CampaignRules.Chapter.of(chapterNumber);
        if (chapter == null) {
            return;
        }

        // Prepare every real player in the party (stash Arena lobby if not already in Hub, load progress, apply catch-up if behind).
        final List<Player> adopted = new ArrayList<>();
        for (Player m : team) {
            if (!adoptIntoCampaign(m, chapter, true)) {
                leader.sendMessage(t(leader, "arena.campaign.fail"));
                return;
            }
            adopted.add(m);
        }

        // Create dynamic instance for the chapter.
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(0);
        instance.setEjectTime(0);
        instance.setAllowSummon(true);
        instance.setPvP(true);
        final Run run = new Run(leader, chapter, instance.getId(), withBots);

        try {
            setupChapterDoors(instance, run, team.size());
        } catch (RuntimeException e) {
            InstanceManager.getInstance().destroyInstance(instance.getId());
            ctx.log().warn("campaign door setup failed: " + e.getMessage());
            leader.sendMessage(t(leader, "arena.campaign.fail"));
            return;
        }

        allRuns.add(run);
        for (Player m : adopted) {
            final Member mem = new Member(m, false);
            run.members.add(mem);
            runs.put(m.getObjectId(), run);
            m.stopAllEffects();
            m.setTeam(Team.BLUE);
            m.setCurrentHpMp(m.getMaxHp(), m.getMaxMp());
            m.setCurrentCp(m.getMaxCp());
            final int ox = ThreadLocalRandom.current().nextInt(-60, 61);
            final int oy = ThreadLocalRandom.current().nextInt(-60, 61);
            m.teleToLocation(chapter.start.x() + ox, chapter.start.y() + oy, chapter.start.z(), 0, run.instanceId);
            m.sendMessage(t(m, "arena.campaign.start", chapter.number, t(m, "arena.campaign." + chapter.key + ".name"), t(m, "arena.campaign." + chapter.key + ".brief")));
        }
        makeParty(run, leader);

        // Fill empty seats with allied bots (non-summoners, support core first) if requested.
        final int targetSize = CampaignRules.clampPartySize(ctx.config().getInt("CampaignPartySize"));
        final int botSlots = withBots ? Math.max(0, targetSize - adopted.size()) : 0;
        if (botSlots > 0) {
            fillAlliedBots(run, leader, botSlots);
        }

        // Initialize the chapter's initial stage & spawns.
        startChapterContent(run);
        screen(run, "Глава " + chapter.number + ": " + t(leader, "arena.campaign." + chapter.key + ".name"), 2, 5000);
        ctx.log().info("campaign ch" + chapter.number + " started by " + leader.getName() + " (" + adopted.size() + " players, bots=" + botSlots + ") inst=" + run.instanceId);
    }

    private void reportVerdict(Player leader, CampaignRules.Verdict v, int unlocked, List<Player> team) {
        switch (v) {
            case OFF -> leader.sendMessage(t(leader, "arena.campaign.off"));
            case NOT_LEADER -> leader.sendMessage(t(leader, "arena.campaign.notLeader"));
            case LOCKED -> leader.sendMessage(t(leader, "arena.campaign.locked", unlocked));
            case TOO_MANY -> leader.sendMessage(t(leader, "arena.campaign.tooMany"));
            case BUSY -> {
                for (Player m : team) {
                    if (otherModeBusy(m) || runs.containsKey(m.getObjectId())) {
                        leader.sendMessage(t(leader, "arena.campaign.busy", m.getName()));
                        return;
                    }
                }
            }
            case NOT_LOBBY -> {
                for (Player m : team) {
                    if ((m.getInstanceId() != 0) || !ArenaLoadout.inLobby(m)) {
                        leader.sendMessage(t(leader, "arena.campaign.notLobby", m.getName()));
                        return;
                    }
                }
            }
            case SUBCLASS -> {
                for (Player m : team) {
                    if (m.isSubClassActive()) {
                        leader.sendMessage(t(leader, "arena.campaign.subclass", m.getName()));
                        return;
                    }
                }
            }
            default -> leader.sendMessage(t(leader, "arena.campaign.fail"));
        }
    }

    private void setupChapterDoors(Instance instance, Run run, int approxGroup) {
        if (run.chapter == CampaignRules.Chapter.BANDIT_LAIR) {
            addDoors(instance, CampaignRules.BANDIT_OUTER_DOORS);
            addDoors(instance, CampaignRules.BANDIT_INNER_DOORS);
            instance.spawnDoors();
            for (Door d : instance.getDoors()) {
                d.openMe();
                d.setIsAttackableDoor(false);
                d.setInvul(true);
            }
        } else if (run.chapter == CampaignRules.Chapter.CARAVAN) {
            addAndOpenDoors(instance, CampaignRules.COLISEUM_DOORS);
        } else if (run.chapter == CampaignRules.Chapter.ASSAULT) {
            addDoors(instance, CampaignRules.BANDIT_OUTER_DOORS);
            addDoors(instance, CampaignRules.BANDIT_INNER_DOORS);
            instance.spawnDoors();
            final int outerHp = CampaignRules.gateHp(approxGroup, false);
            final int innerHp = CampaignRules.gateHp(approxGroup, true);
            for (Door d : instance.getDoors()) {
                final boolean isInner = contains(CampaignRules.BANDIT_INNER_DOORS, d.getId());
                if (isInner) {
                    run.innerDoorIds.add(d.getObjectId());
                } else {
                    run.outerDoorIds.add(d.getObjectId());
                }
                d.closeMe();
                d.setIsAttackableDoor(true);
                d.setTargetable(true);
                d.setInvul(false);
                d.removeStatsOwner(d);
                d.addStatFunc(new FuncSet(Stat.MAX_HP, 0x80, d, isInner ? innerHp : outerHp, null));
                d.setCurrentHp(d.getMaxHp());
            }
        }
    }

    private void addDoors(Instance instance, int[] ids) {
        for (int id : ids) {
            if (DoorData.getInstance().getDoorTemplate(id) != null) {
                final StatSet set = new StatSet();
                set.set("DoorId", id);
                instance.addDoor(set);
            }
        }
    }

    private void addAndOpenDoors(Instance instance, int[] ids) {
        addDoors(instance, ids);
        instance.spawnDoors();
        for (Door d : instance.getDoors()) {
            d.openMe();
            d.setIsAttackableDoor(false);
            d.setInvul(true);
        }
    }

    private static boolean contains(int[] arr, int val) {
        for (int v : arr) {
            if (v == val) {
                return true;
            }
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Allied & Enemy Bots + Party formation (root-cause fix for support buff/heal)
    // -------------------------------------------------------------------------

    private void fillAlliedBots(Run run, Player leader, int slots) {
        if (!ctx.config().getBoolean("CampaignBots") || (matches == null) || (matches.bots == null) || !ctx.config().getBoolean("BotsEnabled")) {
            leader.sendMessage(t(leader, "arena.campaign.noBots"));
            return;
        }
        final BotSupply supply = matches.bots;
        final int room = ctx.config().getInt("BotMaxInWorld") - supply.inWorld();
        final int n = Math.min(slots, Math.max(0, room));
        if (n <= 0) {
            leader.sendMessage(t(leader, "arena.campaign.noBots"));
            return;
        }
        run.botsComing = true;
        final List<Integer> pool = BotRules.defensePool(ctx.config().getString("BotClasses"), Loadouts.classes());
        final List<Integer> classes = CampaignRules.alliedBots(n, pool, ThreadLocalRandom.current());
        final int lv = Math.max(run.chapter.baseLevel, run.avgLevel());
        final CampaignRules.Pos st = run.chapter.start;
        supply.spawn(classes, st.x(), st.y(), st.z(), Math.max(lv, 76), bot -> {
        }, list -> {
            synchronized (this) {
                run.botsComing = false;
                if (!allRuns.contains(run) || (run.phase == Phase.END)) {
                    for (Player b : list) {
                        supply.despawn(b);
                    }
                    return;
                }
                for (Player b : list) {
                    final Member m = new Member(b, true);
                    m.goal = b.getPlayerClass().getId();
                    run.members.add(m);
                    runs.put(b.getObjectId(), run);
                    prepareBotForLevel(m, b, lv);
                    b.setTeam(Team.BLUE);
                    b.teleToLocation(st.x() + ThreadLocalRandom.current().nextInt(-70, 71), st.y() + ThreadLocalRandom.current().nextInt(-70, 71), st.z(), 0, run.instanceId);
                    finishBotTeleport(b);
                    supply.markPve(b, run.instanceId, Set.of(), true);
                }
                makeParty(run, leader);
                markAlliedBots(run);
                ctx.log().info("campaign ch" + run.chapter.number + ": " + list.size() + " allied bots joined " + run.leaderName);
            }
        });
    }

    private void spawnEnemyBots(Run run, List<Integer> classes, CampaignRules.Pos at, int level) {
        if (!ctx.config().getBoolean("CampaignBots") || (matches == null) || (matches.bots == null) || !ctx.config().getBoolean("BotsEnabled") || classes.isEmpty()) {
            return;
        }
        final BotSupply supply = matches.bots;
        final int room = ctx.config().getInt("BotMaxInWorld") - supply.inWorld();
        final int n = Math.min(classes.size(), Math.max(0, room));
        if (n <= 0) {
            return;
        }
        run.enemyBotsComing = true;
        final List<Integer> pick = classes.subList(0, n);
        supply.spawn(pick, at.x(), at.y(), at.z(), Math.max(level, 76), bot -> {
        }, list -> {
            synchronized (this) {
                run.enemyBotsComing = false;
                if (!allRuns.contains(run) || (run.phase == Phase.END)) {
                    for (Player b : list) {
                        supply.despawn(b);
                    }
                    return;
                }
                final Set<Integer> targets = allyObjectIds(run);
                for (Player b : list) {
                    final Member m = new Member(b, true);
                    m.goal = b.getPlayerClass().getId();
                    run.enemyBots.add(m);
                    run.enemyBotIds.add(b.getObjectId());
                    enemyBotOf.put(b.getObjectId(), run);
                    prepareBotForLevel(m, b, level);
                    b.setTeam(Team.RED);
                    b.setTitle("Культист");
                    b.teleToLocation(at.x() + ThreadLocalRandom.current().nextInt(-80, 81), at.y() + ThreadLocalRandom.current().nextInt(-80, 81), at.z(), 0, run.instanceId);
                    finishBotTeleport(b);
                    b.broadcastUserInfo();
                    supply.mark(b, run.instanceId, targets, true);
                }
                markAlliedBots(run);
            }
        });
    }

    private void prepareBotForLevel(Member m, Player b, int level) {
        final int lv = Math.max(20, Math.min(80, level));
        b.stopAllEffects();
        if (b.hasSummon()) {
            b.getSummon().unSummon(b);
        }
        clearInventory(b);
        b.getStat().setLevel((byte) lv);
        b.getStat().setExp(ExperienceData.getInstance().getExpForLevel(lv));
        b.getStat().setSp(0);
        b.removeStatsOwner(BOT_WEIGHT_OWNER);
        b.addStatFunc(new FuncMul(Stat.WEIGHT_LIMIT, 0x50, BOT_WEIGHT_OWNER, 10.0, null));
        final int grade = CampaignRules.gradeForLevel(lv);
        m.botGrade = grade;
        equipGradeKit(b, grade, m.goal, false);
        ArenaLoadout.relearn(b, null);
        b.refreshExpertisePenalty();
        b.refreshOverloaded();
        b.setCurrentHpMp(b.getMaxHp(), b.getMaxMp());
        b.setCurrentCp(b.getMaxCp());
        b.broadcastUserInfo();
    }

    /** Ensures every live player and allied bot of the run is in ONE party so BasicBrain buffs & heals everyone. */
    private void makeParty(Run run, Player preferredLeader) {
        final List<Player> online = new ArrayList<>();
        Player leader = (preferredLeader != null && preferredLeader.isOnline()) ? preferredLeader : null;
        for (Member m : run.members) {
            final Player o = World.getPlayer(m.id);
            if ((o != null) && o.isOnline()) {
                online.add(o);
                if ((leader == null) && !m.bot) {
                    leader = o;
                }
            }
        }
        if ((online.size() < 2) || (leader == null)) {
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

    private Set<Integer> allyObjectIds(Run run) {
        final Set<Integer> ids = new HashSet<>();
        for (Member m : run.members) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && !p.isDead() && (p.getInstanceId() == run.instanceId)) {
                ids.add(p.getObjectId());
            }
        }
        return ids;
    }

    /** Chapter 4: a living target behind a gate that is still closed cannot be reached by allied bots in front of it. */
    private static boolean behindClosedGate(Run run, Creature c) {
        return (run.chapter == CampaignRules.Chapter.ASSAULT) && CampaignRules.behindClosedGate(run.outerBreached, run.innerBreached, c.getX(), c.getY());
    }

    /** Chapter 4: closed, unbroken gates of the current line (outer first, then inner) for allied bots to breach. */
    private void addClosedGates(Run run, Set<Integer> out) {
        if ((run.chapter != CampaignRules.Chapter.ASSAULT) || (run.outerBreached && run.innerBreached)) {
            return;
        }
        final Instance inst = InstanceManager.getInstance().getInstance(run.instanceId);
        if (inst == null) {
            return;
        }
        final Set<Integer> line = run.outerBreached ? run.innerDoorIds : run.outerDoorIds;
        for (Door d : inst.getDoors()) {
            if (line.contains(d.getObjectId()) && d.isSpawned() && !d.isDead() && !d.isOpen() && d.isAttackableDoor()) {
                out.add(d.getObjectId());
            }
        }
    }

    private void markAlliedBots(Run run) {
        if ((matches == null) || (matches.bots == null)) {
            return;
        }
        final BotSupply supply = matches.bots;
        final Set<Integer> pveTargets = new HashSet<>();
        for (Npc n : run.mobs) {
            if ((n != null) && n.isSpawned() && !n.isDead() && !behindClosedGate(run, n)) {
                pveTargets.add(n.getObjectId());
            }
        }
        for (Npc obj : run.objectives) {
            if ((obj != null) && obj.isSpawned() && !obj.isDead() && obj.isAttackable() && !behindClosedGate(run, obj)) {
                pveTargets.add(obj.getObjectId());
            }
        }
        if ((run.boss != null) && run.boss.isSpawned() && !run.boss.isDead() && !behindClosedGate(run, run.boss)) {
            pveTargets.add(run.boss.getObjectId());
        }
        addClosedGates(run, pveTargets);
        final Set<Integer> pvpTargets = new HashSet<>();
        for (Member em : run.enemyBots) {
            final Player ep = World.getPlayer(em.id);
            if ((ep != null) && ep.isOnline() && !ep.isDead() && (ep.getInstanceId() == run.instanceId)) {
                pvpTargets.add(ep.getObjectId());
            }
        }
        final Set<Integer> allies = allyObjectIds(run);
        for (Member em : run.enemyBots) {
            final Player ep = World.getPlayer(em.id);
            if ((ep != null) && ep.isOnline() && !ep.isDead()) {
                supply.mark(ep, run.instanceId, allies, !allies.isEmpty());
            }
        }
        for (Member m : run.members) {
            if (!m.bot) {
                continue;
            }
            final Player b = World.getPlayer(m.id);
            if ((b == null) || !b.isOnline() || b.isDead()) {
                continue;
            }
            if (!pvpTargets.isEmpty() && pveTargets.isEmpty()) {
                supply.mark(b, run.instanceId, pvpTargets, true);
            } else {
                supply.markPve(b, run.instanceId, pveTargets, true);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Chapter content & mechanics (all 5 chapters)
    // -------------------------------------------------------------------------

    private void startChapterContent(Run run) {
        switch (run.chapter) {
            case BANDIT_LAIR -> initChapter1(run);
            case CATACOMBS -> initChapter2(run);
            case CARAVAN -> initChapter3(run);
            case ASSAULT -> initChapter4(run);
            case LAST_SEAL -> initChapter5(run);
        }
        markAlliedBots(run);
    }

    /** Chapter 1: Bandit Lair — clear courtyard, free 3 prisoners, kill Bandit Leader. */
    private void initChapter1(Run run) {
        final int pack = CampaignRules.mobCount(4, run.groupSize());
        spawnPack(run, CampaignRules.BANDIT_MOB_ID, CampaignRules.CH1_OUTER_PACK, pack, 180);
        spawnPack(run, CampaignRules.BANDIT_MOB_ID, CampaignRules.CH1_YARD_PACK, pack, 220);
        for (CampaignRules.Pos p : CampaignRules.CH1_PRISONERS) {
            final Npc prisoner = Quest.addSpawn(CampaignRules.PRISONER_NPC_ID, p.x(), p.y(), p.z(), 0, false, 0, false, run.instanceId);
            if (prisoner != null) {
                run.objectives.add(prisoner);
            }
            spawnPack(run, CampaignRules.BANDIT_MOB_ID, p, CampaignRules.mobCount(2, run.groupSize()), 120);
        }
    }

    /** Chapter 1 prisoner click handler (OnNpcFirstTalk on 95131). */
    synchronized void talkPrisoner(Npc prisoner, Player p) {
        if ((prisoner == null) || (p == null)) {
            return;
        }
        final Run run = runs.get(p.getObjectId());
        if ((run == null) || (run.chapter != CampaignRules.Chapter.BANDIT_LAIR) || (prisoner.getInstanceId() != run.instanceId)) {
            return;
        }
        if (run.freedPrisoners.contains(prisoner.getObjectId())) {
            return;
        }
        // Check if any bandit guards are still alive within 420 units of this prisoner.
        for (Npc mob : run.mobs) {
            if ((mob != null) && mob.isSpawned() && !mob.isDead() && (mob.calculateDistance2D(prisoner) <= 420)) {
                p.sendMessage(t(p, "arena.campaign.ch1.prisoner.guards"));
                return;
            }
        }
        run.freedPrisoners.add(prisoner.getObjectId());
        prisoner.deleteMe();
        final int freed = run.freedPrisoners.size();
        broadcast(run, t(p, "arena.campaign.ch1.prisoner.freed", freed));
        if ((freed >= CampaignRules.CH1_PRISONERS.length) && (run.boss == null)) {
            run.stage = 3;
            run.boss = spawnScaledMob(run, CampaignRules.BANDIT_BOSS_ID, CampaignRules.CH1_BOSS, true);
            spawnPack(run, CampaignRules.BANDIT_MOB_ID, CampaignRules.CH1_BOSS, CampaignRules.mobCount(3, run.groupSize()), 160);
            screen(run, t(p, "arena.campaign.ch1.boss"), 2, 4500);
            markAlliedBots(run);
        }
    }

    /** Chapter 2: Catacombs — destroy 3 Dark Seal Altars while necromancers raise undead, then kill Arch-Necromancer. */
    private void initChapter2(Run run) {
        for (CampaignRules.Pos pos : CampaignRules.CH2_ALTARS) {
            final Npc altar = spawnScaledMob(run, CampaignRules.ALTAR_NPC_ID, pos, true);
            if (altar != null) {
                run.objectives.add(altar);
            }
            spawnPack(run, CampaignRules.NECRO_MOB_ID, pos, CampaignRules.mobCount(2, run.groupSize()), 140);
            spawnPack(run, CampaignRules.UNDEAD_MOB_ID, pos, CampaignRules.mobCount(2, run.groupSize()), 160);
        }
        run.nextRaiseAt = System.currentTimeMillis() + 18_000L;
    }

    /** Chapter 3: Caravan — escort Artifact Caravan across Aden Coliseum valley through 4 ambushes. */
    private void initChapter3(Run run) {
        final CampaignRules.Pos st = CampaignRules.Chapter.CARAVAN.start;
        final Npc cart = Quest.addSpawn(CampaignRules.CARAVAN_NPC_ID, st.x() + 120, st.y(), st.z(), 0, false, 0, false, run.instanceId);
        if (cart != null) {
            final double mul = CampaignRules.hpMultiplier(run.groupSize(), true) * (ctx.config().getInt("CampaignBossHpMul") / 100.0);
            cart.addStatFunc(new FuncMul(Stat.MAX_HP, 0x50, cart, Math.max(0.8, mul), null));
            if (cart.isAttackable()) {
                cart.asAttackable().setCanReturnToSpawnPoint(false);
            }
            cart.setSpawn(null);
            cart.setRandomWalking(false);
            cart.setRunning();
            cart.setCurrentHpMp(cart.getMaxHp(), cart.getMaxMp());
            run.cart = cart;
        }
        run.waypointIdx = 0;
        run.ambushActive = false;
        run.nextCartMoveAt = System.currentTimeMillis() + 3000L;
    }

    /** Chapter 4: Assault — breach closed outer & inner gates of Bandit Stronghold held by enemy bots + Cultist Commander. */
    private void initChapter4(Run run) {
        final int lv = CampaignRules.mobLevel(run.chapter, run.avgLevel(), false);
        spawnPack(run, CampaignRules.FORT_GUARD_MOB_ID, CampaignRules.CH4_OUTER_GARRISON, CampaignRules.mobCount(4, run.groupSize()), 180);
        spawnEnemyBots(run, CampaignRules.enemyBots(run.chapter, 1, run.groupSize()), CampaignRules.CH4_OUTER_GARRISON, lv);
    }

    /** Chapter 5: Last Seal — multi-phase Herald of the Seventh Seal in Four Sepulchers Room 1. */
    private void initChapter5(Run run) {
        run.boss = spawnScaledMob(run, CampaignRules.FINAL_BOSS_ID, CampaignRules.CH5_BOSS, true);
        run.bossPhase = 1;
        spawnPack(run, CampaignRules.SEAL_ACOLYTE_MOB_ID, CampaignRules.CH5_BOSS, CampaignRules.mobCount(3, run.groupSize()), 180);
    }

    private void spawnPack(Run run, int npcId, CampaignRules.Pos center, int count, int spread) {
        for (int i = 0; i < count; i++) {
            final int ox = ThreadLocalRandom.current().nextInt(-spread, spread + 1);
            final int oy = ThreadLocalRandom.current().nextInt(-spread, spread + 1);
            spawnScaledMob(run, npcId, new CampaignRules.Pos(center.x() + ox, center.y() + oy, center.z()), false);
        }
    }

    private Npc spawnScaledMob(Run run, int npcId, CampaignRules.Pos pos, boolean isBoss) {
        final Npc npc = Quest.addSpawn(npcId, pos.x(), pos.y(), pos.z(), 0, false, 0, false, run.instanceId);
        if (npc == null) {
            return null;
        }
        final double hpCfg = (isBoss ? ctx.config().getInt("CampaignBossHpMul") : ctx.config().getInt("CampaignMobHpMul")) / 100.0;
        final double mul = Math.max(0.25, CampaignRules.hpMultiplier(run.groupSize(), isBoss) * hpCfg);
        npc.addStatFunc(new FuncMul(Stat.MAX_HP, 0x50, npc, mul, null));
        npc.setCurrentHpMp(npc.getMaxHp(), npc.getMaxMp());
        run.mobs.add(npc);
        run.mobIds.add(npc.getObjectId());
        return npc;
    }

    // -------------------------------------------------------------------------
    // Periodic tick (1 Hz)
    // -------------------------------------------------------------------------

    synchronized void tick() {
        if (allRuns.isEmpty()) {
            return;
        }
        final long now = System.currentTimeMillis();
        for (Run run : new ArrayList<>(allRuns)) {
            if (run.phase == Phase.END) {
                continue;
            }
            if (!run.hasOnlinePlayer()) {
                endRun(run, false, null);
                continue;
            }
            // Keep party intact so support bots continue buffing/healing.
            final Player leader = World.getPlayer(run.leaderId);
            makeParty(run, leader);

            // Revive dead members after CampaignReviveSeconds; check full-party wipe.
            tickRevives(run, now);
            if (run.phase == Phase.END) {
                continue;
            }

            // Keep players & bots inside chapter bounds.
            tickBounds(run);

            // Chapter-specific mechanics.
            switch (run.chapter) {
                case CATACOMBS -> tickChapter2(run, now);
                case CARAVAN -> tickChapter3(run, now);
                case ASSAULT -> tickChapter4(run);
                case LAST_SEAL -> tickChapter5(run);
                default -> { }
            }

            // Refresh bot combat targets.
            markAlliedBots(run);
        }
    }

    private void tickRevives(Run run, long now) {
        int onlineReal = 0;
        int aliveReal = 0;
        for (Member m : run.members) {
            if (m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && (p.getInstanceId() == run.instanceId)) {
                onlineReal++;
                if (!p.isDead()) {
                    aliveReal++;
                }
            }
        }
        if (CampaignRules.isFullPartyWipe(onlineReal, aliveReal)) {
            endRun(run, false, "arena.campaign.fail.wipe");
            return;
        }
        final long delayMs = Math.max(3, ctx.config().getInt("CampaignReviveSeconds")) * 1000L;
        for (Member m : run.members) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || !p.isDead()) {
                m.reviveAt = 0;
                continue;
            }
            if (m.reviveAt == 0) {
                m.reviveAt = now + delayMs;
            } else if (now >= m.reviveAt) {
                m.reviveAt = 0;
                p.doRevive();
                p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
                p.setCurrentCp(p.getMaxCp());
                final CampaignRules.Pos st = run.chapter.start;
                p.teleToLocation(st.x(), st.y(), st.z(), 0, run.instanceId);
                if (m.bot) {
                    finishBotTeleport(p);
                } else {
                    p.sendMessage(t(p, "arena.campaign.up"));
                }
            }
        }
    }

    private void tickBounds(Run run) {
        final CampaignRules.Box b = run.chapter.bounds;
        final CampaignRules.Pos st = run.chapter.start;
        for (Member m : run.members) {
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline() || (p.getInstanceId() != run.instanceId)) {
                continue;
            }
            if (!b.contains(p.getX(), p.getY(), p.getZ())) {
                p.teleToLocation(st.x(), st.y(), st.z(), 0, run.instanceId);
                if (m.bot) {
                    finishBotTeleport(p);
                }
            }
        }
    }

    /** Chapter 2: standing altars periodically raise undead (capped at 14 living mobs). */
    private void tickChapter2(Run run, long now) {
        if ((run.altarsDestroyed >= CampaignRules.CH2_ALTARS.length) || (now < run.nextRaiseAt)) {
            return;
        }
        run.nextRaiseAt = now + 18_000L;
        int living = 0;
        for (Npc m : run.mobs) {
            if ((m != null) && m.isSpawned() && !m.isDead()) {
                living++;
            }
        }
        if (living >= 14) {
            return;
        }
        for (Npc altar : run.objectives) {
            if ((altar != null) && altar.isSpawned() && !altar.isDead()) {
                spawnScaledMob(run, CampaignRules.UNDEAD_MOB_ID, new CampaignRules.Pos(altar.getX() + 70, altar.getY(), altar.getZ()), false);
                if (++living >= 14) {
                    break;
                }
            }
        }
    }

    /** Chapter 3: advance Artifact Caravan between 4 ambush checkpoints; repel ambushes to win. */
    private void tickChapter3(Run run, long now) {
        if ((run.cart == null) || !run.cart.isSpawned() || run.cart.isDead()) {
            endRun(run, false, "arena.campaign.fail.cart");
            return;
        }
        if (run.ambushActive) {
            // Pull ambush mobs onto cart or players if idle.
            int living = 0;
            for (Npc m : run.mobs) {
                if ((m != null) && m.isSpawned() && !m.isDead()) {
                    living++;
                    if (m.isAttackable() && (m.getTarget() == null)) {
                        ((Attackable) m).addDamageHate(run.cart, 0, 500);
                        m.getAI().setIntentionAttack(run.cart);
                    }
                }
            }
            if (living == 0) {
                run.ambushActive = false;
                run.ambushesCleared++;
                run.waypointIdx++;
                run.nextCartMoveAt = now + 1500L;
                final Player lp = World.getPlayer(run.leaderId);
                if (lp != null) {
                    broadcast(run, t(lp, "arena.campaign.ch3.clear"));
                }
            }
            return;
        }
        if (run.waypointIdx >= CampaignRules.CH3_WAYPOINTS.length) {
            completeChapter(run);
            return;
        }
        final CampaignRules.Pos wp = CampaignRules.CH3_WAYPOINTS[run.waypointIdx];
        final double dist = run.cart.calculateDistance2D(wp.x(), wp.y(), wp.z());
        if (dist > 140) {
            if (now >= run.nextCartMoveAt) {
                run.cart.getAI().setIntentionMoveTo(new Location(wp.x(), wp.y(), wp.z()));
                run.nextCartMoveAt = now + 2000L;
            }
            return;
        }
        // Reached waypoint: waypoints 0..3 trigger ambushes 1..4; waypoint 4 is East Gate finish!
        if (run.waypointIdx < 4) {
            run.ambushActive = true;
            final int ambushNum = run.waypointIdx + 1;
            final int count = CampaignRules.mobCount(4 + (ambushNum / 2), run.groupSize());
            spawnPack(run, CampaignRules.AMBUSH_MOB_ID, wp, count, 260);
            if (ambushNum == 4) {
                run.boss = spawnScaledMob(run, CampaignRules.AMBUSH_BOSS_ID, wp, true);
            }
            final Player lp = World.getPlayer(run.leaderId);
            if (lp != null) {
                screen(run, t(lp, "arena.campaign.ch3.ambush", ambushNum), 2, 4000);
            }
        } else {
            completeChapter(run);
        }
    }

    /** Chapter 4: monitor outer and inner breakable gates; spawn courtyard and sanctum garrisons on breach. */
    private void tickChapter4(Run run) {
        final Instance inst = InstanceManager.getInstance().getInstance(run.instanceId);
        if (inst == null) {
            return;
        }
        if (!run.outerBreached) {
            for (Door d : inst.getDoors()) {
                if (run.outerDoorIds.contains(d.getObjectId()) && (d.isDead() || d.isOpen())) {
                    run.outerBreached = true;
                    run.stage = 2;
                    for (Door od : inst.getDoors()) {
                        if (run.outerDoorIds.contains(od.getObjectId()) && !od.isOpen()) {
                            od.openMe();
                        }
                    }
                    final int lv = CampaignRules.mobLevel(run.chapter, run.avgLevel(), false);
                    spawnPack(run, CampaignRules.FORT_GUARD_MOB_ID, CampaignRules.CH4_YARD_GARRISON, CampaignRules.mobCount(5, run.groupSize()), 200);
                    spawnEnemyBots(run, CampaignRules.enemyBots(run.chapter, 2, run.groupSize()), CampaignRules.CH4_YARD_GARRISON, lv);
                    final Player lp = World.getPlayer(run.leaderId);
                    if (lp != null) {
                        screen(run, t(lp, "arena.campaign.ch4.outer"), 2, 4500);
                    }
                    break;
                }
            }
        }
        if (!run.innerBreached) {
            for (Door d : inst.getDoors()) {
                if (run.innerDoorIds.contains(d.getObjectId()) && (d.isDead() || d.isOpen())) {
                    run.innerBreached = true;
                    run.stage = 3;
                    for (Door id : inst.getDoors()) {
                        if (run.innerDoorIds.contains(id.getObjectId()) && !id.isOpen()) {
                            id.openMe();
                        }
                    }
                    final int lv = CampaignRules.mobLevel(run.chapter, run.avgLevel(), true);
                    run.boss = spawnScaledMob(run, CampaignRules.CULT_COMMANDER_BOSS_ID, CampaignRules.CH4_SANCTUM, true);
                    spawnPack(run, CampaignRules.FORT_GUARD_MOB_ID, CampaignRules.CH4_SANCTUM, CampaignRules.mobCount(3, run.groupSize()), 160);
                    spawnEnemyBots(run, CampaignRules.enemyBots(run.chapter, 3, run.groupSize()), CampaignRules.CH4_SANCTUM, lv);
                    final Player lp = World.getPlayer(run.leaderId);
                    if (lp != null) {
                        screen(run, t(lp, "arena.campaign.ch4.inner"), 2, 4500);
                    }
                    break;
                }
            }
        }
    }

    /** Chapter 5: multi-phase final boss transitions at 75%, 50%, 25% HP. */
    private void tickChapter5(Run run) {
        if ((run.boss == null) || !run.boss.isSpawned() || run.boss.isDead()) {
            return;
        }
        final int hpPct = (int) Math.round((run.boss.getCurrentHp() * 100.0) / Math.max(1.0, run.boss.getMaxHp()));
        final int targetPhase = CampaignRules.bossPhase(hpPct);
        final Player lp = World.getPlayer(run.leaderId);
        if ((targetPhase >= 2) && (run.bossPhase < 2)) {
            run.bossPhase = 2;
            run.bossShielded = true;
            run.boss.addStatFunc(new FuncMul(Stat.POWER_DEFENCE, 0x60, BARRIER_OWNER, 8.0, null));
            run.boss.addStatFunc(new FuncMul(Stat.MAGIC_DEFENCE, 0x60, BARRIER_OWNER, 8.0, null));
            for (CampaignRules.Pos pos : CampaignRules.CH5_PILLARS) {
                final Npc pillar = spawnScaledMob(run, CampaignRules.SEAL_PILLAR_NPC_ID, pos, false);
                if (pillar != null) {
                    run.objectives.add(pillar);
                }
            }
            spawnPack(run, CampaignRules.SEAL_ACOLYTE_MOB_ID, CampaignRules.CH5_BOSS, CampaignRules.mobCount(3, run.groupSize()), 200);
            if (lp != null) {
                screen(run, t(lp, "arena.campaign.ch5.phase2"), 2, 5000);
            }
        } else if ((targetPhase >= 3) && (run.bossPhase < 3)) {
            run.bossPhase = 3;
            final int lv = CampaignRules.mobLevel(run.chapter, run.avgLevel(), true);
            spawnEnemyBots(run, CampaignRules.enemyBots(run.chapter, 3, run.groupSize()), CampaignRules.CH5_CHAMPIONS[0], lv);
            spawnPack(run, CampaignRules.SEAL_ACOLYTE_MOB_ID, CampaignRules.CH5_CHAMPIONS[1], CampaignRules.mobCount(2, run.groupSize()), 160);
            if (lp != null) {
                screen(run, t(lp, "arena.campaign.ch5.phase3"), 2, 5000);
            }
        } else if ((targetPhase >= 4) && (run.bossPhase < 4)) {
            run.bossPhase = 4;
            run.boss.addStatFunc(new FuncMul(Stat.POWER_ATTACK, 0x60, FURY_OWNER, 1.35, null));
            run.boss.addStatFunc(new FuncMul(Stat.MAGIC_ATTACK, 0x60, FURY_OWNER, 1.35, null));
            run.boss.addStatFunc(new FuncMul(Stat.POWER_ATTACK_SPEED, 0x60, FURY_OWNER, 1.25, null));
            spawnPack(run, CampaignRules.SEAL_ACOLYTE_MOB_ID, CampaignRules.CH5_BOSS, CampaignRules.mobCount(3, run.groupSize()), 220);
            if (lp != null) {
                screen(run, t(lp, "arena.campaign.ch5.phase4"), 2, 5000);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Events: kills, deaths, login recovery, logout, teleport
    // -------------------------------------------------------------------------

    synchronized void onWorldDeath(OnCreatureDeath e) {
        if ((e == null) || (e.getTarget() == null) || !e.getTarget().isNpc()) {
            return;
        }
        final Npc npc = e.getTarget().asNpc();
        final int oid = npc.getObjectId();
        Run run = null;
        for (Run r : allRuns) {
            if ((r.instanceId == npc.getInstanceId()) && (r.mobIds.contains(oid) || ((r.cart != null) && (r.cart.getObjectId() == oid)))) {
                run = r;
                break;
            }
        }
        if ((run == null) || (run.phase == Phase.END)) {
            return;
        }
        if ((run.cart != null) && (run.cart.getObjectId() == oid)) {
            endRun(run, false, "arena.campaign.fail.cart");
            return;
        }
        run.mobs.remove(npc);
        run.mobIds.remove(oid);
        run.kills++;
        rewardKill(run, npc);

        final int npcId = npc.getId();
        final Player lp = World.getPlayer(run.leaderId);

        // Chapter 1 victory: Bandit Leader defeated.
        if ((run.chapter == CampaignRules.Chapter.BANDIT_LAIR) && (npcId == CampaignRules.BANDIT_BOSS_ID)) {
            completeChapter(run);
            return;
        }
        // Chapter 2: Dark Seal Altar destroyed / Arch-Necromancer defeated.
        if (run.chapter == CampaignRules.Chapter.CATACOMBS) {
            if (npcId == CampaignRules.ALTAR_NPC_ID) {
                run.altarsDestroyed++;
                if (lp != null) {
                    broadcast(run, t(lp, "arena.campaign.ch2.altar", run.altarsDestroyed));
                }
                if ((run.altarsDestroyed >= CampaignRules.CH2_ALTARS.length) && (run.boss == null)) {
                    run.stage = 2;
                    run.boss = spawnScaledMob(run, CampaignRules.ARCH_NECRO_BOSS_ID, CampaignRules.CH2_BOSS, true);
                    spawnPack(run, CampaignRules.NECRO_MOB_ID, CampaignRules.CH2_BOSS, CampaignRules.mobCount(2, run.groupSize()), 150);
                    if (lp != null) {
                        screen(run, t(lp, "arena.campaign.ch2.boss"), 2, 4500);
                    }
                }
            } else if (npcId == CampaignRules.ARCH_NECRO_BOSS_ID) {
                completeChapter(run);
                return;
            }
        }
        // Chapter 4 victory: Cultist Commander defeated.
        if ((run.chapter == CampaignRules.Chapter.ASSAULT) && (npcId == CampaignRules.CULT_COMMANDER_BOSS_ID)) {
            completeChapter(run);
            return;
        }
        // Chapter 5: Seal Pillars break boss barrier; Herald defeated completes campaign!
        if (run.chapter == CampaignRules.Chapter.LAST_SEAL) {
            if (npcId == CampaignRules.SEAL_PILLAR_NPC_ID) {
                run.pillarsDestroyed++;
                if (run.bossShielded && (run.pillarsDestroyed >= CampaignRules.CH5_PILLARS.length) && (run.boss != null)) {
                    run.bossShielded = false;
                    run.boss.removeStatsOwner(BARRIER_OWNER);
                    if (lp != null) {
                        screen(run, t(lp, "arena.campaign.ch5.shieldDown"), 2, 4500);
                    }
                }
            } else if (npcId == CampaignRules.FINAL_BOSS_ID) {
                completeChapter(run);
            }
        }
    }

    private void rewardKill(Run run, Npc npc) {
        final List<Player> living = new ArrayList<>();
        final List<Player> reals = new ArrayList<>();
        for (Member m : run.members) {
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline() && (p.getInstanceId() == run.instanceId)) {
                if (!p.isDead()) {
                    living.add(p);
                }
                if (!m.bot) {
                    reals.add(p);
                }
            }
        }
        if (living.isEmpty()) {
            return;
        }
        final int expRate = Math.max(1, ctx.config().getInt("CampaignExpRate"));
        final boolean isBoss = (run.boss != null) && (run.boss.getObjectId() == npc.getObjectId());
        final long tplExp = Math.round(npc.getTemplate().getExp());
        final long tplSp = Math.round(npc.getTemplate().getSP());
        final long baseExp = (tplExp > 0) ? tplExp : CampaignRules.mobBaseExp(run.chapter, isBoss);
        final long baseSp = (tplSp > 0) ? tplSp : CampaignRules.mobBaseSp(run.chapter, isBoss);
        final long exp = (baseExp * expRate) / living.size();
        final long sp = (baseSp * expRate) / living.size();

        final int adenaRate = Math.max(1, ctx.config().getInt("CampaignAdenaRate"));
        final long adenaPool = ((1500L + (run.chapter.number * 2200L)) * adenaRate) / 100L;
        if (!reals.isEmpty() && (adenaPool > 0)) {
            final long share = Math.max(1L, adenaPool / reals.size());
            for (Player rp : reals) {
                rp.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, share), npc, true);
                run.adenaEarned += share;
            }
        }
        for (Player p : living) {
            final int before = p.getLevel();
            p.addExpAndSp(exp, sp, false);
            if (p.getLevel() > before) {
                ArenaLoadout.relearn(p, null);
                p.sendSkillList();
                final Member mem = memberOf(run, p.getObjectId());
                if ((mem != null) && mem.bot) {
                    final int newGrade = CampaignRules.gradeForLevel(p.getLevel());
                    if (newGrade > mem.botGrade) {
                        mem.botGrade = newGrade;
                        equipGradeKit(p, newGrade, mem.goal, false);
                    }
                } else {
                    p.sendMessage(t(p, "arena.campaign.level", p.getLevel()));
                }
            }
        }
    }

    synchronized void onDeath(Player p) {
        if (p == null) {
            return;
        }
        final Run enemyRun = enemyBotOf.remove(p.getObjectId());
        if (enemyRun != null) {
            enemyRun.enemyBotIds.remove(p.getObjectId());
            if ((matches != null) && (matches.bots != null)) {
                matches.bots.despawn(p);
            }
            return;
        }
        final Run run = runs.get(p.getObjectId());
        if ((run == null) || (run.phase == Phase.END)) {
            return;
        }
        final Member m = memberOf(run, p.getObjectId());
        if (m == null) {
            return;
        }
        final int delaySec = Math.max(3, ctx.config().getInt("CampaignReviveSeconds"));
        m.reviveAt = System.currentTimeMillis() + (delaySec * 1000L);
        if (!m.bot) {
            p.sendMessage(t(p, "arena.campaign.dead", delaySec));
        }
    }

    synchronized boolean leave(Player p) {
        if (p == null) {
            return false;
        }
        final Run run = runs.remove(p.getObjectId());
        if (run == null) {
            if (inCampaign.contains(p.getObjectId())) {
                exitHub(p);
                return true;
            }
            return false;
        }
        run.members.removeIf(m -> m.id == p.getObjectId());
        if (p.isDead()) {
            p.doRevive();
        }
        p.setTeam(Team.NONE);
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
        p.setCurrentCp(p.getMaxCp());
        saveProgress(p, null, false);
        module.toLobby(p);
        broadcast(run, t(p, "arena.campaign.left", p.getName()));
        if (!run.hasOnlinePlayer()) {
            endRun(run, false, null);
        }
        return true;
    }

    synchronized void onLogout(Player p) {
        if (p == null) {
            return;
        }
        final int oid = p.getObjectId();
        final Run run = runs.remove(oid);
        if (run != null) {
            run.members.removeIf(m -> m.id == oid);
            if (p.isDead()) {
                p.doRevive();
            }
            p.setTeam(Team.NONE);
            saveProgress(p, null, false);
            restoreLobbyFromStash(p);
            inCampaign.remove(oid);
            broadcast(run, t(p, "arena.campaign.left", p.getName()));
            if (!run.hasOnlinePlayer()) {
                endRun(run, false, null);
            }
        } else if (inCampaign.contains(oid)) {
            p.setTeam(Team.NONE);
            saveProgress(p, null, false);
            restoreLobbyFromStash(p);
            inCampaign.remove(oid);
        }
    }

    /** Crash-safe recovery on login: if a stash row exists, restore Arena lobby character cleanly. */
    synchronized void recoverOnLogin(Player p) {
        if ((p == null) || active(p)) {
            return;
        }
        if (restoreLobbyFromStash(p)) {
            module.toLobby(p);
            p.sendMessage("Твой персонаж лобби арены восстановлен после выхода из кампании «Семь печатей».");
            ctx.log().info("campaign stash recovered on login for " + p.getName());
        }
    }

    synchronized void stopAll() {
        for (Run run : new ArrayList<>(allRuns)) {
            endRun(run, false, null);
        }
        for (int oid : new ArrayList<>(inCampaign)) {
            final Player p = World.getPlayer(oid);
            if ((p != null) && p.isOnline()) {
                saveProgress(p, null, false);
                restoreLobbyFromStash(p);
            }
            inCampaign.remove(oid);
        }
    }

    private void completeChapter(Run run) {
        if (run.phase == Phase.END) {
            return;
        }
        final int adenaRate = Math.max(1, ctx.config().getInt("CampaignAdenaRate"));
        final long reward = CampaignRules.completionReward(run.chapter, adenaRate);
        final boolean isFinal = run.chapter == CampaignRules.Chapter.LAST_SEAL;
        for (Member m : run.members) {
            if (m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p == null) || !p.isOnline()) {
                continue;
            }
            if (p.isDead()) {
                p.doRevive();
            }
            p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
            p.setCurrentCp(p.getMaxCp());
            if (reward > 0) {
                p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, reward), null, true);
            }
            saveProgress(p, run.chapter, true);
            if (isFinal) {
                p.sendMessage(t(p, "arena.campaign.complete", reward));
            } else {
                p.sendMessage(t(p, "arena.campaign.win", run.chapter.number, t(p, "arena.campaign." + run.chapter.key + ".name"), reward));
            }
        }
        endRun(run, true, null);
    }

    private void endRun(Run run, boolean won, String failMsgKey) {
        if (run.phase == Phase.END) {
            return;
        }
        run.phase = Phase.END;
        allRuns.remove(run);

        final BotSupply supply = (matches != null) ? matches.bots : null;
        for (Member em : run.enemyBots) {
            enemyBotOf.remove(em.id);
            final Player ep = World.getPlayer(em.id);
            if (ep != null) {
                ep.setTeam(Team.NONE);
                if (supply != null) {
                    supply.despawn(ep);
                }
            }
        }
        run.enemyBots.clear();
        run.enemyBotIds.clear();

        for (Member m : new ArrayList<>(run.members)) {
            runs.remove(m.id);
            final Player p = World.getPlayer(m.id);
            if (m.bot) {
                if (p != null) {
                    p.setTeam(Team.NONE);
                    if (supply != null) {
                        supply.despawn(p);
                    }
                }
                continue;
            }
            if ((p != null) && p.isOnline()) {
                if (p.isDead()) {
                    p.doRevive();
                }
                p.setTeam(Team.NONE);
                p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
                p.setCurrentCp(p.getMaxCp());
                if (!won && (failMsgKey != null)) {
                    p.sendMessage(t(p, failMsgKey));
                }
                // Return player to Giran in Campaign Hub mode so they can change profession, shop, and start next chapter!
                module.toLobby(p);
            }
        }
        run.members.clear();

        for (Npc n : run.mobs) {
            if ((n != null) && n.isSpawned()) {
                n.deleteMe();
            }
        }
        for (Npc o : run.objectives) {
            if ((o != null) && o.isSpawned()) {
                o.deleteMe();
            }
        }
        if ((run.cart != null) && run.cart.isSpawned()) {
            run.cart.deleteMe();
        }
        InstanceManager.getInstance().destroyInstance(run.instanceId);
    }

    // -------------------------------------------------------------------------
    // Alt+B Campaign HUD (_bbscampaign)
    // -------------------------------------------------------------------------

    synchronized void bbs(Player p, String command) {
        if (p == null) {
            return;
        }
        final String[] a = command.trim().split("\s+");
        final String what = (a.length > 1) ? a[1].toLowerCase() : "main";
        switch (what) {
            case "shop" -> openShop(p);
            case "class" -> {
                if (a.length >= 3) {
                    try {
                        changeClass(null, p, Integer.parseInt(a[2]));
                    } catch (NumberFormatException ignored) {
                        classPage(null, p);
                    }
                } else {
                    classPage(null, p);
                }
            }
            case "leave" -> leave(p);
            case "exithub" -> exitHub(p);
            default -> renderBbs(p);
        }
    }

    private void renderBbs(Player p) {
        final Run run = runs.get(p.getObjectId());
        final StringBuilder sb = new StringBuilder(2048);
        sb.append("<html><body><center><br>");
        sb.append("<font color=\"LEVEL\">Кампания «Семь печатей»</font><br>");
        sb.append("<img src=\"L2UI.SquareWhite\" width=560 height=1><br>");
        if (run != null) {
            sb.append("<font color=\"LEVEL\">Глава ").append(run.chapter.number).append(": ")
                .append(t(p, "arena.campaign." + run.chapter.key + ".name")).append("</font><br>");
            sb.append("Цель: ").append(objectiveSummary(run)).append("<br>");
            sb.append("Убито врагов: ").append(run.kills).append(" | Заработано адены: ").append(run.adenaEarned).append("<br><br>");
            sb.append("<table width=500><tr><td width=180><font color=\"99CCFF\">Отряд</font></td><td width=70>Ур.</td><td width=120>HP</td><td width=130>Статус</td></tr>");
            for (Member m : run.members) {
                final Player mp = World.getPlayer(m.id);
                if (mp == null) {
                    continue;
                }
                final int hpPct = (int) Math.round((mp.getCurrentHp() * 100.0) / Math.max(1.0, mp.getMaxHp()));
                sb.append("<tr><td>").append(m.name).append(m.bot ? " (бот)" : "").append("</td><td>")
                    .append(mp.getLevel()).append("</td><td>").append(hpPct).append("%</td><td>")
                    .append(mp.isDead() ? "<font color=\"FF5555\">Пал</font>" : "<font color=\"00FF00\">В бою</font>")
                    .append("</td></tr>");
            }
            sb.append("</table><br>");
            sb.append(btn("Покинуть главу (в Гиран)", "_bbscampaign leave"));
        } else if (inCampaign.contains(p.getObjectId())) {
            final ProgressRow prog = loadProgress(p.getObjectId()).orElse(null);
            final int ch = (prog == null) ? 1 : Math.min(CampaignRules.CHAPTER_COUNT, prog.chapter());
            sb.append("<font color=\"00FF00\">Лагерь кампании (Гиран)</font><br>");
            sb.append("Текущая глава: ").append(ch).append("/5 | Уровень: ").append(p.getLevel())
                .append(" | Адена: ").append(p.getAdena()).append("<br><br>");
            sb.append("<table width=420><tr>");
            sb.append("<td align=center>").append(btn("Смена профессии", "_bbscampaign class")).append("</td>");
            sb.append("<td align=center>").append(btn("GM Shop (за адену)", "_bbscampaign shop")).append("</td>");
            sb.append("<td align=center>").append(btn("Выйти в лобби арены", "_bbscampaign exithub")).append("</td>");
            sb.append("</tr></table>");
        } else {
            sb.append("Поговори с Хранителем Печатей на площади Гирана, чтобы начать кампанию «Семь печатей».");
        }
        sb.append("</center></body></html>");
        CommunityBoardHandler.separateAndSend(sb.toString(), p);
    }

    private String objectiveSummary(Run run) {
        return switch (run.chapter) {
            case BANDIT_LAIR -> (run.boss != null)
                ? "Убейте Главаря разбойников в цитадели"
                : ("Освобождено пленников: " + run.freedPrisoners.size() + "/3");
            case CATACOMBS -> (run.boss != null)
                ? "Сразите Архинекроманта в северном зале"
                : ("Разрушено алтарей: " + run.altarsDestroyed + "/3");
            case CARAVAN -> {
                final int hpPct = (run.cart != null) ? (int) Math.round((run.cart.getCurrentHp() * 100.0) / Math.max(1.0, run.cart.getMaxHp())) : 0;
                yield "Повозка HP: " + hpPct + "% | Отбито засад: " + run.ambushesCleared + "/4";
            }
            case ASSAULT -> {
                if (!run.outerBreached) {
                    yield "Пробейте внешние ворота и гарнизон";
                }
                if (!run.innerBreached) {
                    yield "Пробейте внутренние ворота крепости";
                }
                yield "Убейте Командира культа в цитадели";
            }
            case LAST_SEAL -> {
                final int hpPct = (run.boss != null) ? (int) Math.round((run.boss.getCurrentHp() * 100.0) / Math.max(1.0, run.boss.getMaxHp())) : 0;
                yield "Вестник Седьмой Печати: " + hpPct + "% HP (Фаза " + run.bossPhase + "/4" + (run.bossShielded ? ", БАРЬЕР — бейте Столпы!" : "") + ")";
            }
        };
    }

    // -------------------------------------------------------------------------
    // Isolation: Lobby Stash + Persistent Campaign Progress + Friend Catch-up
    // -------------------------------------------------------------------------

    private boolean adoptIntoCampaign(Player p, CampaignRules.Chapter targetChapter, boolean applyCatchUp) {
        final int oid = p.getObjectId();
        final boolean alreadyInHub = inCampaign.contains(oid);
        if (!alreadyInHub) {
            if (!stashLobbyToDb(p)) {
                return false;
            }
            inCampaign.add(oid);
        }
        final Optional<ProgressRow> existing = loadProgress(oid);
        if (!alreadyInHub) {
            if (existing.isPresent()) {
                applyProgressToPlayer(p, existing.get());
            } else {
                initFreshCampaignCharacter(p, targetChapter);
            }
        }
        // Friend joining a later chapter gets catch-up level, gear grade, and starter adena!
        if (applyCatchUp && CampaignRules.catchUpNeeded(existing.isPresent(), p.getLevel(), targetChapter)) {
            applyCatchUp(p, targetChapter);
        }
        return true;
    }

    private void initFreshCampaignCharacter(Player p, CampaignRules.Chapter chapter) {
        clearInventory(p);
        p.stopAllEffects();
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        final int root = p.getPlayerClass().getRootClass().getId();
        final PlayerClass old = p.getPlayerClass();
        final int lv = chapter.baseLevel;
        p.getStat().setLevel((byte) lv);
        p.getStat().setExp(ExperienceData.getInstance().getExpForLevel(lv));
        p.getStat().setSp(0);
        p.setPlayerClass(root);
        p.setBaseClass(root);
        ArenaLoadout.relearn(p, old);
        p.checkPlayerSkills();
        equipGradeKit(p, chapter.grade, p.getPlayerClass().getId(), true);
        p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, chapter.catchUpAdena), null, true);
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
        p.setCurrentCp(p.getMaxCp());
        p.sendSkillList();
        p.broadcastUserInfo();
        saveProgress(p, null, false);
    }

    private void applyCatchUp(Player p, CampaignRules.Chapter chapter) {
        final int targetLv = chapter.baseLevel;
        if (p.getLevel() < targetLv) {
            p.getStat().setLevel((byte) targetLv);
            p.getStat().setExp(ExperienceData.getInstance().getExpForLevel(targetLv));
            ArenaLoadout.relearn(p, null);
        }
        if (equippedWeaponGrade(p) < chapter.grade) {
            equipGradeKit(p, chapter.grade, p.getPlayerClass().getId(), true);
        }
        if (p.getAdena() < chapter.catchUpAdena) {
            p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, chapter.catchUpAdena - p.getAdena()), null, true);
        }
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
        p.setCurrentCp(p.getMaxCp());
        p.sendSkillList();
        p.broadcastUserInfo();
        p.sendMessage(t(p, "arena.campaign.catchup", targetLv, chapter.number));
        saveProgress(p, null, false);
    }

    private static int equippedWeaponGrade(Player p) {
        final Item wep = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
        if ((wep == null) || (wep.getTemplate() == null)) {
            return -1;
        }
        return switch (wep.getTemplate().getCrystalType()) {
            case D -> 0;
            case C -> 1;
            case B -> 2;
            case A -> 3;
            case S -> 4;
            default -> -1;
        };
    }

    private void equipGradeKit(Player p, int grade, int classId, boolean lockItems) {
        final int g = Math.max(0, Math.min(4, grade));
        final CampaignRules.WeaponStyle style = CampaignRules.weaponStyle(classId, p.isMageClass());
        final int variant = Math.floorMod(p.getObjectId(), 8);
        final int[][][] armorTable = switch (style) {
            case MAGE -> ArenaDefense.BOT_ROBE_SETS;
            case BOW, DAGGER -> ArenaDefense.BOT_LIGHT_SETS;
            default -> ArenaDefense.BOT_HEAVY_SETS;
        };
        final int[][] wepTable = switch (style) {
            case MAGE -> ArenaDefense.BOT_MAGE_WEP_SETS;
            case DUAL -> ArenaDefense.BOT_DUAL_SETS;
            case BOW -> ArenaDefense.BOT_BOW_SETS;
            case DAGGER -> ArenaDefense.BOT_DAGGER_SETS;
            case SWORD -> ArenaDefense.BOT_SWORD_SETS;
        };
        final int[] armor = armorTable[g][Math.floorMod(variant, armorTable[g].length)];
        final int weapon = wepTable[g][Math.floorMod(variant, wepTable[g].length)];

        for (int id : armor) {
            giveAndEquip(p, id, 1, true, lockItems);
        }
        giveAndEquip(p, weapon, 1, true, lockItems);
        if (style == CampaignRules.WeaponStyle.BOW) {
            giveAndEquip(p, ARROWS[g], 1500, false, lockItems);
        }
        for (int id : JEWELS[g]) {
            giveAndEquip(p, id, 1, true, lockItems);
        }
        final int shotId = (style == CampaignRules.WeaponStyle.MAGE) ? SPIRITSHOTS[g] : SOULSHOTS[g];
        giveAndEquip(p, shotId, 2000, false, lockItems);
        giveAndEquip(p, HP_POTION, 40, false, lockItems);
        giveAndEquip(p, MP_POTION, 40, false, lockItems);
        if (!p.getAutoSoulShot().contains(shotId)) {
            p.addAutoSoulShot(shotId);
            p.sendPacket(new ExAutoSoulShot(shotId, 1));
        }
        p.rechargeShots(true, true);
    }

    private static void finishBotTeleport(Player bot) {
        if ((bot != null) && bot.isTeleporting()) {
            bot.onTeleported();
        }
    }

    private void giveAndEquip(Player p, int itemId, int count, boolean equip, boolean lock) {
        final Item it = p.addItem(ItemProcessType.REWARD, itemId, count, p, false);
        if (it == null) {
            return;
        }
        if (lock) {
            lockedItems.add(it.getObjectId());
        }
        if (equip && it.isEquipable() && !it.isEquipped()) {
            p.useEquippableItem(it, true);
        }
    }

    private boolean stashLobbyToDb(Player p) {
        final String hennas = serializeHennas(p);
        final String shortcuts = serializeShortcuts(p);
        final String items = serializeItems(p);
        final String tbl = ctx.db().table("campaign_stash");
        try {
            ctx.db().update(
                "INSERT INTO " + tbl + " (char_id, level, class_id, base_class, exp, sp, adena, death_penalty, hennas, shortcuts, items, saved_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE level=VALUES(level), class_id=VALUES(class_id), base_class=VALUES(base_class), exp=VALUES(exp), sp=VALUES(sp), adena=VALUES(adena), death_penalty=VALUES(death_penalty), hennas=VALUES(hennas), shortcuts=VALUES(shortcuts), items=VALUES(items), saved_at=VALUES(saved_at)",
                p.getObjectId(), p.getLevel(), p.getPlayerClass().getId(), p.getBaseClass(), p.getExp(), p.getSp(), p.getAdena(), p.getDeathPenaltyBuffLevel(),
                hennas, shortcuts, items, System.currentTimeMillis());
            return true;
        } catch (SQLException e) {
            ctx.log().warn("campaign stash save failed for " + p.getName() + ": " + e.getMessage());
            return false;
        }
    }

    private boolean restoreLobbyFromStash(Player p) {
        final String tbl = ctx.db().table("campaign_stash");
        final Optional<StashRow> found;
        try {
            found = ctx.db().queryOne(
                "SELECT level, class_id, base_class, exp, sp, adena, death_penalty, hennas, shortcuts, items FROM " + tbl + " WHERE char_id = ?",
                rs -> new StashRow(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getLong(4), rs.getInt(5), rs.getLong(6), rs.getInt(7), rs.getString(8), rs.getString(9), rs.getString(10)),
                p.getObjectId());
        } catch (SQLException e) {
            ctx.log().warn("campaign stash query failed for " + p.getName() + ": " + e.getMessage());
            return false;
        }
        if (found.isEmpty()) {
            return false;
        }
        final StashRow row = found.get();
        restoreState(p, row.level(), row.classId(), row.baseClass(), row.exp(), row.sp(), row.adena(), row.deathPenalty(), row.hennas(), row.shortcuts(), row.items(), false);
        try {
            ctx.db().update("DELETE FROM " + tbl + " WHERE char_id = ?", p.getObjectId());
        } catch (SQLException e) {
            ctx.log().warn("campaign stash delete failed for " + p.getName() + ": " + e.getMessage());
        }
        return true;
    }

    private Optional<ProgressRow> loadProgress(int charId) {
        final String tbl = ctx.db().table("campaign_progress");
        try {
            return ctx.db().queryOne(
                "SELECT chapter, chapters_cleared, level, class_id, base_class, exp, sp, adena, hennas, shortcuts, items, completions FROM " + tbl + " WHERE char_id = ?",
                rs -> new ProgressRow(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getLong(6), rs.getInt(7), rs.getLong(8), rs.getString(9), rs.getString(10), rs.getString(11), rs.getInt(12)),
                charId);
        } catch (SQLException e) {
            ctx.log().warn("campaign progress load failed: " + e.getMessage());
            return Optional.empty();
        }
    }

    private void saveProgress(Player p, CampaignRules.Chapter clearedChapter, boolean completedRun) {
        final Optional<ProgressRow> prev = loadProgress(p.getObjectId());
        int chapter = prev.map(ProgressRow::chapter).orElse(1);
        int cleared = prev.map(ProgressRow::chaptersCleared).orElse(0);
        int completions = prev.map(ProgressRow::completions).orElse(0);
        if (completedRun && (clearedChapter != null)) {
            chapter = Math.max(chapter, clearedChapter.nextUnlocked());
            cleared = Math.max(cleared, clearedChapter.number);
            if (clearedChapter == CampaignRules.Chapter.LAST_SEAL) {
                completions++;
            }
        }
        final String tbl = ctx.db().table("campaign_progress");
        try {
            ctx.db().update(
                "INSERT INTO " + tbl + " (char_id, chapter, chapters_cleared, level, class_id, base_class, exp, sp, adena, hennas, shortcuts, items, completions, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE chapter=VALUES(chapter), chapters_cleared=VALUES(chapters_cleared), level=VALUES(level), class_id=VALUES(class_id), base_class=VALUES(base_class), exp=VALUES(exp), sp=VALUES(sp), adena=VALUES(adena), hennas=VALUES(hennas), shortcuts=VALUES(shortcuts), items=VALUES(items), completions=VALUES(completions), updated_at=VALUES(updated_at)",
                p.getObjectId(), chapter, cleared, p.getLevel(), p.getPlayerClass().getId(), p.getBaseClass(), p.getExp(), p.getSp(), p.getAdena(),
                serializeHennas(p), serializeShortcuts(p), serializeItems(p), completions, System.currentTimeMillis());
        } catch (SQLException e) {
            ctx.log().warn("campaign progress save failed for " + p.getName() + ": " + e.getMessage());
        }
    }

    private void applyProgressToPlayer(Player p, ProgressRow row) {
        restoreState(p, row.level(), row.classId(), row.baseClass(), row.exp(), row.sp(), row.adena(), 0, row.hennas(), row.shortcuts(), row.items(), true);
    }

    private void restoreState(Player p, int level, int classId, int baseClass, long exp, int sp, long adena, int deathPenalty, String hennas, String shortcuts, String items, boolean lockItems) {
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        p.stopAllEffects();
        clearInventory(p);
        final PlayerClass prevClass = p.getPlayerClass();
        p.setPlayerClass(classId);
        p.setBaseClass(baseClass);
        ArenaLoadout.relearn(p, prevClass);
        p.getStat().setLevel((byte) Math.max(1, Math.min(80, level)));
        p.getStat().setExp(exp);
        p.getStat().setSp(sp);
        p.setDeathPenaltyBuffLevel(deathPenalty);
        if (adena > 0) {
            p.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, adena), null, false);
        }
        final Map<Integer, Integer> objMap = new HashMap<>();
        if ((items != null) && !items.isEmpty()) {
            for (String entry : items.split(";")) {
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
                    final Item created = p.addItem(ItemProcessType.REWARD, itemId, count, p, false);
                    if (created != null) {
                        if (lockItems) {
                            lockedItems.add(created.getObjectId());
                        }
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
        if ((hennas != null) && !hennas.isEmpty()) {
            for (String hs : hennas.split(",")) {
                try {
                    final int dye = Integer.parseInt(hs.trim());
                    if (dye != 0) {
                        final Henna h = HennaData.getInstance().getHenna(dye);
                        if (h != null) {
                            p.addHenna(h);
                        }
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
        if ((shortcuts != null) && !shortcuts.isEmpty()) {
            for (String ss : shortcuts.split(";")) {
                final String[] f = ss.split(",");
                if (f.length < 5) {
                    continue;
                }
                try {
                    final int slot = Integer.parseInt(f[0]);
                    final int page = Integer.parseInt(f[1]);
                    final ShortcutType type = ShortcutType.values()[Integer.parseInt(f[2])];
                    int id = Integer.parseInt(f[3]);
                    final int lv = Integer.parseInt(f[4]);
                    if (type == ShortcutType.ITEM) {
                        id = objMap.getOrDefault(id, id);
                    }
                    p.registerShortcut(new Shortcut(slot, page, type, id, lv));
                } catch (RuntimeException ignored) {
                }
            }
        }
        p.sendPacket(new ShortcutInit(p));
        p.sendPacket(new EtcStatusUpdate(p));
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
        p.setCurrentCp(p.getMaxCp());
        p.sendSkillList();
        p.broadcastUserInfo();
        p.storeMe();
    }

    private void clearInventory(Player p) {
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
                lockedItems.remove(it.getObjectId());
                p.destroyItem(ItemProcessType.DESTROY, it, null, false);
            }
        }
    }

    private static String serializeHennas(Player p) {
        final StringBuilder sb = new StringBuilder();
        for (int slot = 1; slot <= 3; slot++) {
            if (slot > 1) {
                sb.append(',');
            }
            final Henna h = p.getHenna(slot);
            sb.append(h == null ? 0 : h.getDyeId());
        }
        return sb.toString();
    }

    private static String serializeShortcuts(Player p) {
        final StringBuilder sb = new StringBuilder();
        for (Shortcut sc : p.getAllShortcuts()) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(sc.getSlot()).append(',').append(sc.getPage()).append(',').append(sc.getType().ordinal()).append(',').append(sc.getId()).append(',').append(sc.getLevel());
        }
        return sb.toString();
    }

    private static String serializeItems(Player p) {
        final Set<Integer> eq = new HashSet<>();
        for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++) {
            final Item it = p.getInventory().getPaperdollItem(slot);
            if (it != null) {
                eq.add(it.getObjectId());
            }
        }
        final StringBuilder sb = new StringBuilder();
        for (Item it : new ArrayList<>(p.getInventory().getItems())) {
            if ((it == null) || (it.getId() == Inventory.ADENA_ID)) {
                continue;
            }
            final int aug = (it.isAugmented() && (it.getAugmentation() != null)) ? it.getAugmentation().getAugmentationId() : 0;
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(it.getObjectId()).append(',').append(it.getId()).append(',').append(it.getCount()).append(',').append(it.getEnchantLevel()).append(',').append(eq.contains(it.getObjectId()) ? 1 : 0).append(',').append(aug);
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static Member memberOf(Run run, int objectId) {
        for (Member m : run.members) {
            if (m.id == objectId) {
                return m;
            }
        }
        return null;
    }

    private void broadcast(Run run, String msg) {
        for (Member m : run.members) {
            if (m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline()) {
                p.sendMessage(msg);
            }
        }
    }

    private void screen(Run run, String text, int pos, int durationMs) {
        final ExShowScreenMessage pkt = new ExShowScreenMessage(text, pos, durationMs);
        for (Member m : run.members) {
            if (m.bot) {
                continue;
            }
            final Player p = World.getPlayer(m.id);
            if ((p != null) && p.isOnline()) {
                p.sendPacket(pkt);
            }
        }
    }

    private static String btn(String label, String action) {
        return "<button value=\"" + label + "\" action=\"bypass -h " + action + "\" width=210 height=24 back=\"L2UI_ch3.bigbutton2_down\" fore=\"L2UI_ch3.bigbutton2\">";
    }

    private static String btnSmall(String label, String action) {
        return "<button value=\"" + label + "\" action=\"bypass -h " + action + "\" width=110 height=22 back=\"L2UI_ch3.bigbutton_down\" fore=\"L2UI_ch3.bigbutton\">";
    }
}
