package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.handler.CommunityBoardHandler;
import org.l2jmobius.gameserver.handler.IParseBoardHandler;
import org.l2jmobius.gameserver.entity.zone.ZoneType;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.handler.IVoicedCommandHandler;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureAttack;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLogout;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureSkillUse;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.mechanics.events.EventType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureTeleported;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.npc.OnNpcFirstTalk;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLogin;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2start.platform.api.GameModule;
import org.l2start.platform.api.ModuleContext;

/**
 * Arena server, stage E1 (docs/ARENA_PLAN.md): closed world around Town of Giran. Full stock world spawns are off
 * (hook P12-SPAWNS-STOCK-OFF) with an allowlist of Giran town NPCs (API 1.21), the lobby with the Arena Manager is on
 * Giran square, and a player found outside the allowed Giran peace zones (on login, after any teleport: unstuck,
 * "to village", scrolls, GM teleports of others; and by a periodic check for walking out) is sent back to the lobby.
 */
public final class ArenaModule implements GameModule {
    static final int MANAGER_NPC_ID = 95100;
    static final int DEFENSE_NPC_ID = 95109;
    static final int DOMINION_NPC_ID = ArenaDominion.HERALD_NPC_ID;
    static final int CAMPAIGN_NPC_ID = ArenaCampaign.KEEPER_NPC_ID;

    private ModuleContext ctx;
    private volatile boolean arenaMode;
    private volatile boolean gmFree;
    private volatile ArenaRules.Point lobby;
    private volatile List<String> zoneNames = List.of();
    private volatile List<ZoneType> zones = List.of();
    private volatile int fallbackRadius;
    private volatile boolean blockPotions;
    private ArenaLoadout loadout;
    private ArenaMatches matches;
    private ArenaShop shop;
    private ArenaWaves waves;
    private ArenaFfa ffa;
    private ArenaDefense defense;
    private ArenaDominion dominion;
    private ArenaCampaign campaign;
    private ArenaRating rating;

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        load();
        if (arenaMode && !ctx.config().getBoolean("StockSpawns")) {
            ctx.disableStockSpawns();
            final java.util.List<String> allow = ctx.config().getList("StockSpawnAllow");
            if ((allow != null) && !allow.isEmpty()) {
                ctx.allowStockSpawnPaths(allow);
                ctx.log().info("stock data/spawns off with allowlist " + allow + "; module lobby NPCs also load");
            } else {
                ctx.log().info("stock data/spawns off: only module spawns (lobby NPCs) are loaded");
            }
        }
        ctx.events().<OnPlayerLogin> onPlayers(EventType.ON_PLAYER_LOGIN, e -> onLogin(e.getPlayer()));
        ctx.events().<OnCreatureTeleported> onPlayers(EventType.ON_CREATURE_TELEPORTED, e -> onTeleported(e.getCreature()));
        loadout = new ArenaLoadout(ctx);
        ctx.events().<OnNpcFirstTalk> onNpc(MANAGER_NPC_ID, EventType.ON_NPC_FIRST_TALK, e -> loadout.main(e.getNpc(), e.getPlayer()));
        ctx.handlers().bypass(new ManagerBypass());
        // E2: arena items stay with their owner; no potions outside the lobby; summons per match mode (E4: allowed by default).
        ctx.lockItems(item -> arenaMode && (ArenaLoadout.ISSUED.contains(item.getId()) || ((defense != null) && defense.locked(item)) || ((dominion != null) && dominion.locked(item)) || ((campaign != null) && campaign.locked(item))));
        ctx.onItemUse(this::allowItem);
        ctx.events().<OnCreatureSkillUse> vetoPlayers(EventType.ON_CREATURE_SKILL_USE, e -> vetoSkill(e.getCaster(), e.getSkill()));
        // E3: 1x1 queue and matches
        matches = new ArenaMatches(ctx, loadout, this);
        shop = new ArenaShop(ctx, matches);
        // missions: "Волны" (solo PvE) and "Каждый сам за себя" (FFA); a player is in one mode at a time
        waves = new ArenaWaves(ctx, loadout, this);
        ffa = new ArenaFfa(ctx, loadout, this);
        defense = new ArenaDefense(ctx, this);
        dominion = new ArenaDominion(ctx, this);
        campaign = new ArenaCampaign(ctx, this);
        defense.matches = matches;
        defense.waves = waves;
        defense.ffa = ffa;
        shop.defense = defense;
        shop.dominion = dominion;
        shop.campaign = campaign;
        defense.gmShop = shop;
        dominion.matches = matches;
        dominion.waves = waves;
        dominion.ffa = ffa;
        dominion.defense = defense;
        dominion.gmShop = shop;
        dominion.campaign = campaign;
        campaign.matches = matches;
        campaign.waves = waves;
        campaign.ffa = ffa;
        campaign.defense = defense;
        campaign.dominion = dominion;
        campaign.gmShop = shop;
        defense.dominion = dominion;
        defense.campaign = campaign;
        waves.matches = matches;
        waves.ffa = ffa;
        waves.defense = defense;
        waves.dominion = dominion;
        waves.campaign = campaign;
        ffa.matches = matches;
        ffa.waves = waves;
        ffa.defense = defense;
        ffa.dominion = dominion;
        ffa.campaign = campaign;
        matches.otherMode = p -> waves.active(p) || ffa.involved(p) || defense.active(p) || dominion.active(p) || dominion.queued(p) || campaign.active(p);
        ctx.events().<OnNpcFirstTalk> onNpc(DEFENSE_NPC_ID, EventType.ON_NPC_FIRST_TALK, e -> defense.show(e.getNpc(), e.getPlayer()));
        ctx.events().<OnNpcFirstTalk> onNpc(DOMINION_NPC_ID, EventType.ON_NPC_FIRST_TALK, e -> dominion.show(e.getNpc(), e.getPlayer()));
        ctx.events().<OnNpcFirstTalk> onNpc(CAMPAIGN_NPC_ID, EventType.ON_NPC_FIRST_TALK, e -> campaign.show(e.getNpc(), e.getPlayer()));
        ctx.events().<OnNpcFirstTalk> onNpc(ArenaCampaign.PRISONER_NPC_ID, EventType.ON_NPC_FIRST_TALK, e -> campaign.talkPrisoner(e.getNpc(), e.getPlayer()));
        for (int shopId : new int[] { ArenaDefense.MERCHANT_NPC_ID, ArenaDefense.MASTER_NPC_ID }) {
            ctx.events().<OnNpcFirstTalk> onNpc(shopId, EventType.ON_NPC_FIRST_TALK, e -> {
                if ((dominion != null) && dominion.active(e.getPlayer())) {
                    dominion.shop(e.getNpc(), e.getPlayer(), "dominion");
                } else {
                    defense.shop(e.getNpc(), e.getPlayer(), "defense");
                }
            });
        }
        ctx.events().<OnNpcFirstTalk> onNpc(ArenaDefense.BUFFER_NPC_ID, EventType.ON_NPC_FIRST_TALK,
            e -> defense.shop(e.getNpc(), e.getPlayer(), "defense"));
        ctx.events().<OnNpcFirstTalk> onNpc(DefenseCommand.COMMANDANT, EventType.ON_NPC_FIRST_TALK, e -> defense.command(e.getNpc(), e.getPlayer(), "defense"));
        ctx.handlers().bypass(new DefenseBypass());
        ctx.handlers().bypass(new DominionBypass());
        ctx.handlers().bypass(new CampaignBypass());
        ctx.handlers().bypass(new ShopBypass());
        // fixes2: the standard Mobius GM shop; buying from a list it opened goes through hook P15-BUYLIST (no merchant)
        ctx.allowBuyList(new org.l2start.platform.api.BuyListFilter() {
            @Override
            public boolean allow(Player player, int listId) {
                return arenaMode && (shop != null) && shop.buyAllowed(player, listId);
            }

            @Override
            public org.l2jmobius.gameserver.mechanics.buylist.BuyListHolder list(Player player, int listId) {
                return shop.list(player, listId);
            }

            @Override
            public void bought(Player player, int listId, org.l2jmobius.gameserver.entity.item.instance.Item item) {
                shop.bought(player, item);
            }
        });
        ctx.allowNpcDoorAttack(defense::allowGate);
        ctx.allowNpcFight((target, attacker) -> defense.allowFight(target, attacker) || dominion.allowFight(target, attacker) || campaign.allowFight(target, attacker));
        // Defense: stock addLevel refills HP/MP/CP; keep current vitals mid-fight (wave restore still uses restoreTeamVitals).
        ctx.onLevelUpVitals(defense::keepVitalsOnLevelUp);
        ctx.onBotAttackable(defense::allowRaiderAttack);
        ctx.onDrops((spoil, victim, killer, roll) -> {
            final var d = defense.swallow(victim);
            if (d != null) {
                return d;
            }
            return dominion.swallow(victim);
        });
        ctx.events().<OnCreatureDeath> onGlobal(EventType.ON_CREATURE_DEATH, e -> {
            defense.onWorldDeath(e);
            dominion.onWorldDeath(e);
            campaign.onWorldDeath(e);
        });
        ctx.events().<org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureDamageDealt> onGlobal(EventType.ON_CREATURE_DAMAGE_DEALT, defense::onDamageDealt);
        // E5: Elo, anti-feed, titles, .rating
        rating = new ArenaRating(ctx);
        matches.rating = rating;
        ctx.events().<OnCreatureDamageReceived> onPlayers(EventType.ON_CREATURE_DAMAGE_RECEIVED, e -> {
            if ((e.getTarget() != null) && e.getTarget().isPlayer()) {
                matches.onDamage(e.getTarget().asPlayer(), e.getAttacker(), e.getDamage());
            }
        });
        ctx.events().<OnCreatureDeath> onPlayers(EventType.ON_CREATURE_DEATH, e -> {
            if ((e.getTarget() != null) && e.getTarget().isPlayer()) {
                matches.onDeath(e.getTarget().asPlayer());
                waves.onDeath(e.getTarget().asPlayer());
                ffa.onDeath(e.getTarget().asPlayer(), e.getAttacker());
                defense.onDeath(e.getTarget().asPlayer());
                dominion.onDeath(e.getTarget().asPlayer(), e.getAttacker());
                campaign.onDeath(e.getTarget().asPlayer());
            }
        });
        ctx.events().<OnPlayerLogout> onPlayers(EventType.ON_PLAYER_LOGOUT, e -> {
            matches.onLogout(e.getPlayer());
            waves.onLogout(e.getPlayer());
            shop.forget(e.getPlayer().getObjectId());
            ffa.onLogout(e.getPlayer());
            defense.onLogout(e.getPlayer());
            dominion.onLogout(e.getPlayer());
            campaign.onLogout(e.getPlayer());
            rating.forget(e.getPlayer().getObjectId());
        });
        // E4: no friendly fire in team matches (auto/forced attacks and offensive skills on a teammate or his summon)
        ctx.events().<OnCreatureAttack> vetoPlayers(EventType.ON_CREATURE_ATTACK, e -> (e.getAttacker() != null) && e.getAttacker().isPlayer() && matches.teammate(e.getAttacker().asPlayer(), e.getTarget()));
        // E4: no damage to the own team in a match (players and summons, attacks, skills, DoT): hook P14-DAMAGE-BLOCK
        ctx.onDamage((target, attacker) -> matches.friendly(attacker, target) || matches.botMiss(attacker) || defense.protectCrystal(target, attacker) || dominion.friendly(attacker, target) || campaign.protectCart(target, attacker));
        // E6: bot opponents from bots-core (olympiad nobles + their fight AI); none when bots-core is off
        try {
            final BotSupply supply = CoreBotSupply.start(ctx);
            matches.bots = supply;
            if (supply != null) {
                ctx.cleanup("arena bots out", supply::despawnAll);
                ctx.scheduler().schedule("arena bots leftovers", Duration.ofSeconds(3), supply::despawnAll);
            }
        } catch (NoClassDefFoundError e) {
            matches.bots = null;
        }
        ctx.log().info("bots: " + (matches.bots == null ? "off (bots-core is not running)" : (ctx.config().getBoolean("BotsEnabled") ? "on" : "off (BotsEnabled=false)"))
            + ", fill after " + ctx.config().getInt("BotFillSeconds") + "s, level " + ctx.config().getInt("BotLevel") + ", reaction " + ctx.config().getInt("BotReactionMs") + "ms, hesitate "
            + ctx.config().getInt("BotHesitatePercent") + "%/" + ctx.config().getInt("BotHesitateMs") + "ms, miss " + ctx.config().getInt("BotMissPercent") + "%, max in world " + ctx.config().getInt("BotMaxInWorld"));
        ctx.handlers().voiced(new QueueCommands());
        ctx.handlers().admin(new AdminArena());
        ctx.log().info("enabled: arenaMode=" + arenaMode + ", lobby=" + lobby + ", zones=" + zoneNames);
    }

    @Override
    public void onServerReady(ModuleContext context) {
        resolveZones();
        final Duration period = ctx.config().getDuration("CheckPeriod");
        ctx.scheduler().fixedRate("bounds", period, period, this::sweep);
        matches.resolveZone();
        ctx.scheduler().fixedRate("matches", Duration.ofSeconds(1), Duration.ofSeconds(1), matches::tick);
        ctx.scheduler().fixedRate("missions", Duration.ofSeconds(1), Duration.ofSeconds(1), () -> {
            waves.tick();
            ffa.tick();
            defense.tick();
            dominion.tick();
            campaign.tick();
        });
        // CommunityBoardHandler.getHandler() scans every registered handler by prefix, so the stock HomeBoard (still
        // registered under _bbstop, _bbsbuff, ...) kept answering _bbshome. Take HomeBoard out entirely and register one
        // wrapper that owns all of its commands plus _bbsdefense/_bbsdominion, and hands everything back outside those runs.
        final IParseBoardHandler prevHome = CommunityBoardHandler.getInstance().getHandler("_bbshome");
        final java.util.List<String> cmds = new java.util.ArrayList<>();
        if (prevHome != null) {
            for (String c : prevHome.getCommandList()) {
                if (c != null) {
                    cmds.add(c);
                }
            }
            CommunityBoardHandler.getInstance().removeHandler(prevHome);
        }
        if (!cmds.contains("_bbshome")) {
            cmds.add("_bbshome");
        }
        if (!cmds.contains("_bbstop")) {
            cmds.add("_bbstop");
        }
        cmds.add("_bbsdefense");
        cmds.add("_bbsdominion");
        cmds.add("_bbscampaign");
        final String[] cmdArray = cmds.toArray(new String[0]);
        final IParseBoardHandler defenseBbs = new IParseBoardHandler() {
            @Override
            public boolean onCommand(String command, Player player) {
                if ((command == null) || (player == null)) {
                    return false;
                }
                final String lc = command.toLowerCase();
                if (lc.startsWith("_bbsdominion")) {
                    dominion.bbs(player, command);
                    return true;
                }
                if (lc.startsWith("_bbscampaign")) {
                    campaign.bbs(player, command);
                    return true;
                }
                if (lc.startsWith("_bbsdefense")) {
                    defense.bbs(player, command);
                    return true;
                }
                if (dominion.active(player) && (lc.equals("_bbshome") || lc.startsWith("_bbstop"))) {
                    dominion.bbs(player, "_bbsdominion main");
                    return true;
                }
                if (campaign.active(player) && (lc.equals("_bbshome") || lc.startsWith("_bbstop"))) {
                    campaign.bbs(player, "_bbscampaign main");
                    return true;
                }
                if (defense.active(player) && (lc.equals("_bbshome") || lc.startsWith("_bbstop"))) {
                    defense.bbs(player, "_bbsdefense main");
                    return true;
                }
                return (prevHome != null) && prevHome.onCommand(command, player);
            }

            @Override
            public String[] getCommandList() {
                return cmdArray;
            }
        };
        CommunityBoardHandler.getInstance().registerHandler(defenseBbs);
        final IParseBoardHandler check = CommunityBoardHandler.getInstance().getHandler("_bbshome");
        ctx.log().info("defense/dominion board: Alt+B handler " + ((check == defenseBbs) ? "active" : "NOT active") + " (" + cmdArray.length + " commands, stock home " + ((prevHome != null) ? prevHome.getClass().getSimpleName() : "none") + ")");
        ctx.cleanup("arena missions stop", () -> {
            CommunityBoardHandler.getInstance().removeHandler(defenseBbs);
            if (prevHome != null) {
                CommunityBoardHandler.getInstance().registerHandler(prevHome);
            }
            waves.stopAll();
            ffa.stopAll();
            defense.stopAll();
            dominion.stopAll();
            campaign.stopAll();
        });
        ctx.log().info("waves: " + (ctx.config().getBoolean("WavesEnabled") ? "on" : "off") + ", npcs " + ctx.config().getList("WavesNpcs") + ", " + ctx.config().getInt("WavesBaseCount") + "+" + ctx.config().getInt("WavesCountStep") + "/wave (max " + ctx.config().getInt("WavesMaxMobs") + "), stats +" + ctx.config().getInt("WavesStatStepPercent") + "%/wave, " + ctx.config().getInt("WavesSeconds") + "s per wave, break " + ctx.config().getInt("WavesBreakSeconds") + "s, map " + ctx.config().getString("WavesMap")
            + "; ffa: " + (ctx.config().getBoolean("FfaEnabled") ? "on" : "off") + ", " + ctx.config().getInt("FfaMin") + ".." + ctx.config().getInt("FfaMax") + " fighters, bots after " + ctx.config().getInt("FfaFillSeconds") + "s, " + ctx.config().getInt("FfaSeconds") + "s, respawn " + ctx.config().getInt("FfaRespawnSeconds") + "s, map " + ctx.config().getString("FfaMap"));
        final Duration titles = Duration.ofSeconds(Math.max(30, ctx.config().getInt("TitleRefreshSeconds")));
        ctx.scheduler().fixedRate("rating-top", Duration.ofSeconds(5), titles, rating::refreshTop);
        ctx.log().info("rating: start=" + ctx.config().getInt("RatingStart") + ", K=" + ctx.config().getInt("RatingK") + ", window " + ctx.config().getInt("MatchWindow") + "+" + ctx.config().getInt("MatchWindowStep") + "/" + ctx.config().getInt("MatchWindowStepSeconds") + "s"
            + "; anti-feed: same IP " + ctx.config().getBoolean("AntiFeedSameIp") + ", same HWID " + ctx.config().getBoolean("AntiFeedSameHwid") + ", pair/day " + ctx.config().getInt("AntiFeedPairPerDay") + ", min " + ctx.config().getInt("AntiFeedMinSeconds") + "s, min damage " + ctx.config().getInt("AntiFeedMinDamage")
            + "; titles " + (ctx.config().getBoolean("Titles") ? "on" : "off"));
        ctx.log().info("party: sizes " + ctx.config().getInt("PartyMinSize") + ".." + ctx.config().getInt("PartyMaxSize") + (ctx.config().getBoolean("PartySoloTest") ? " + 1 (solo test)" : "") + ", summons 1x1 " + (ctx.config().getBoolean("BlockSummons1x1") ? "blocked" : "allowed") + ", party " + (ctx.config().getBoolean("BlockSummonsParty") ? "blocked" : "allowed"));
        ctx.log().info("1x1: rounds=" + ctx.config().getInt("Rounds") + ", round=" + ctx.config().getInt("RoundSeconds") + "s, countdown=" + ctx.config().getInt("CountdownSeconds") + "s, max matches=" + ctx.config().getInt("MaxMatches"));
        ctx.log().info("defense: " + (ctx.config().getBoolean("DefenseEnabled") ? "on" : "off") + ", players 1.." + ctx.config().getInt("DefenseMaxPlayers") + ", runs " + ctx.config().getInt("DefenseMaxRuns") + ", waves " + ctx.config().getInt("DefenseWaves") + ", from level " + ctx.config().getInt("DefenseStartLevel") + ", exp x" + ctx.config().getInt("DefenseExpRate") + ", shops " + ctx.config().getString("DefenseShop") + ", guards " + ctx.config().getInt("DefenseGuardLimit") + ", party " + ctx.config().getInt("DefensePartySize"));
        ctx.log().info("dominion: " + (ctx.config().getBoolean("DominionEnabled") ? "on" : "off") + ", team " + ctx.config().getInt("DominionTeamSize") + ", matches " + ctx.config().getInt("DominionMaxMatches") + ", lane waves / " + ctx.config().getInt("DominionMatchSeconds") + "s");
    }

    @Override
    public void onShutdown(ModuleContext context) {
        if (matches != null) {
            matches.stopAll();
        }
        if (defense != null) {
            defense.stopAll();
        }
        if (dominion != null) {
            dominion.stopAll();
        }
        if (campaign != null) {
            campaign.stopAll();
        }
    }

    /** Back to the lobby point, in the main world (instance 0). */
    void toLobby(Player p) {
        final ArenaRules.Point l = lobby;
        p.teleToLocation(l.x(), l.y(), l.z(), l.heading(), 0);
    }

    @Override
    public void onConfigReload(ModuleContext context) {
        load();
        resolveZones();
    }

    private void load() {
        arenaMode = ctx.config().getBoolean("ArenaMode");
        gmFree = ctx.config().getBoolean("GmFree");
        lobby = ArenaRules.parsePoint(ctx.config().getString("Lobby"));
        zoneNames = ArenaRules.zoneNames(ctx.config().getList("AllowedZones"));
        fallbackRadius = ctx.config().getInt("FallbackRadius");
        blockPotions = ctx.config().getBoolean("BlockPotions");
    }

    private void resolveZones() {
        final List<ZoneType> found = new ArrayList<>();
        final List<String> missing = new ArrayList<>();
        for (String name : zoneNames) {
            final ZoneType z = ZoneManager.getInstance().getZoneByName(name);
            if (z == null) {
                missing.add(name);
            } else {
                found.add(z);
            }
        }
        zones = List.copyOf(found);
        if (!missing.isEmpty()) {
            ctx.log().warn("zones not found: " + missing + (found.isEmpty() ? " -> allowed area = " + fallbackRadius + " around the lobby" : ""));
        }
        ctx.log().info("allowed zones: " + found.size() + " of " + zoneNames.size());
    }

    boolean inside(Player p) {
        final List<ZoneType> zs = zones;
        if (zs.isEmpty()) {
            return ArenaRules.insideFallback(lobby, fallbackRadius, p.getX(), p.getY());
        }
        for (ZoneType z : zs) {
            if (z.isInsideZone(p.getX(), p.getY(), p.getZ())) {
                return true;
            }
        }
        return false;
    }

    private void onLogin(Player p) {
        if ((p == null) || isBot(p)) {
            return; // E6: arena bots are not players (no record, rating, lobby rules)
        }
        remember(p);
        if (defense != null) {
            defense.recoverOnLogin(p);
        }
        if (dominion != null) {
            dominion.recoverOnLogin(p);
        }
        if (campaign != null) {
            campaign.recoverOnLogin(p);
        }
        check(p, "login");
        if (arenaMode && ArenaLoadout.thirdClass(p) && !p.isSubClassActive()) {
            // repairs characters that changed class before the skill fix (spellbook skills were missing)
            final int[] changed = ArenaLoadout.relearn(p, null);
            if ((changed[0] + changed[1]) > 0) {
                p.sendSkillList();
                ctx.log().info("skills: " + p.getName() + " (class " + p.getPlayerClass().getId() + ") repaired at login: removed " + changed[0] + ", learned " + changed[1]);
            }
        }
        loadout.shots(p, true);
    }

    private void onTeleported(Creature c) {
        if ((c != null) && c.isPlayer()) {
            check(c.asPlayer(), "teleport");
            if (defense != null) {
                defense.pull(c.asPlayer());
            }
            if (dominion != null) {
                dominion.pull(c.asPlayer());
            }
        }
    }

    private void sweep() {
        if (!arenaMode) {
            return;
        }
        for (Player p : World.getPlayers()) {
            if (p.isOnline() && !p.isTeleporting()) {
                check(p, "outside");
                if (((defense == null) || !defense.active(p)) && ((dominion == null) || !dominion.active(p)) && ((campaign == null) || !campaign.active(p))) {
                    loadout.shots(p, false);
                }
                if (p.hasSummon() && !matches.summonsAllowed(p) && !(p.isGM() && gmFree)) {
                    p.getSummon().unSummon(p);
                    p.sendMessage(ctx.i18n().get(p, "arena.noSummon"));
                }
            }
        }
    }

    /** A bots-core bot (stage E6 opponents): never sent to the lobby, never recorded. */
    static boolean isBot(Player p) {
        return org.l2start.platform.hooks.CoreHooks.isBot(p);
    }

    private void check(Player p, String why) {
        if (isBot(p)) {
            return; // bots stay in the pit until their match takes them, and leave right after it
        }
        if ((matches != null) && matches.inMatch(p)) {
            return; // the match engine owns its players (forfeit when they leave the match zone)
        }
        if (((waves != null) && waves.active(p)) || ((ffa != null) && ffa.inGame(p)) || ((defense != null) && defense.active(p)) || ((dominion != null) && dominion.active(p)) || ((campaign != null) && campaign.inInstance(p))) {
            return; // the missions own their players (they leave the run/game when they leave its instance)
        }
        if (ArenaRules.decide(arenaMode, p.isGM(), gmFree, inside(p) && (p.getInstanceId() == 0)) != ArenaRules.Action.RETURN_TO_LOBBY) {
            return;
        }
        ctx.log().debug("return to lobby (" + why + "): " + p.getName() + " at " + p.getX() + "," + p.getY() + "," + p.getZ());
        toLobby(p);
        p.sendMessage(ctx.i18n().get(p, "arena.returned"));
        ctx.metrics().counter("lobbyReturns." + why).inc();
        final int charId = p.getObjectId();
        ctx.scheduler().schedule("count-return", Duration.ZERO, () -> {
            try {
                ctx.db().update("UPDATE " + ctx.db().table("player") + " SET lobby_returns = lobby_returns + 1 WHERE char_id = ?", charId);
            } catch (Exception e) {
                ctx.log().warn("lobby_returns update failed: " + e.getMessage());
            }
        });
    }

    private void remember(Player p) {
        final int charId = p.getObjectId();
        final String name = p.getName();
        final long now = System.currentTimeMillis();
        ctx.scheduler().schedule("remember", Duration.ZERO, () -> {
            try {
                final int start = ctx.config().getInt("RatingStart");
                ctx.db().update("INSERT INTO " + ctx.db().table("player") + " (char_id, char_name, first_seen, last_login, rating_1x1, rating_party) VALUES (?, ?, ?, ?, ?, ?)"
                    + " ON DUPLICATE KEY UPDATE char_name = VALUES(char_name), last_login = VALUES(last_login)", charId, name, now, now, start, start);
            } catch (Exception e) {
                ctx.log().warn("player record failed: " + e.getMessage());
            }
            final Player online = World.getPlayer(charId);
            if (online != null) {
                rating.load(online); // E5: after the row exists
            }
        });
    }

    private boolean free(Player p) {
        return !arenaMode || (p.isGM() && gmFree);
    }

    /** P13-ITEM-USE: potions only in the lobby; pet collars never outside it. */
    private boolean allowItem(Player p, Item item) {
        if (free(p) || ArenaLoadout.inLobby(p)) {
            return true;
        }
        if (blockPotions && (item.isPotion() || item.isElixir())) {
            final boolean inSession = ((defense != null) && defense.active(p)) || ((dominion != null) && dominion.active(p)) || ((campaign != null) && campaign.active(p));
            if (DefenseShop.allowConsumable(false, inSession, item.isPotion(), item.isElixir())) {
                return true;
            }
            p.sendMessage(ctx.i18n().get(p, item.isElixir() && inSession ? (dominion != null && dominion.active(p) ? "arena.dominion.noElixir" : "arena.defense.noElixir") : "arena.noPotion"));
            return false;
        }
        if ((item.getEtcItem() != null) && "SummonItems".equals(item.getEtcItem().getHandlerName()) && !matches.summonsAllowed(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.noSummon"));
            return false;
        }
        return true;
    }

    /** ON_CREATURE_SKILL_USE veto: summoning per match mode, hold during countdown (summoning is allowed then), no friendly fire. */
    private boolean vetoSkill(Creature caster, org.l2jmobius.gameserver.mechanics.skill.Skill skill) {
        if ((caster == null) || !caster.isPlayer() || (skill == null)) {
            return false;
        }
        final Player p = caster.asPlayer();
        final boolean summon = skill.hasEffectType(EffectType.SUMMON, EffectType.SUMMON_PET);
        if (summon && (matches != null) && !free(p)) {
            if (!matches.summonsAllowed(p)) {
                p.sendMessage(ctx.i18n().get(p, "arena.noSummon"));
                return true;
            }
            return false; // summoning is allowed, also during the countdown
        }
        if ((ffa != null) && ffa.held(p)) {
            return true;
        }
        if ((matches != null) && matches.held(p)) {
            return true; // countdown / between rounds: hold still
        }
        if ((matches != null) && skill.hasNegativeEffect() && matches.teammate(p, p.getTarget())) {
            return true; // no friendly fire
        }
        return false;
    }

    /** npc_<id>_arena main|classes|class <id>|kits|kit <n>|buff <PROFILE>|heal */
    private final class ManagerBypass implements IBypassHandler {
        @Override
        public boolean onCommand(String command, Player player, Creature origin) {
            if ((origin == null) || !origin.isNpc() || (origin.asNpc().getId() != MANAGER_NPC_ID)) {
                return false;
            }
            final org.l2jmobius.gameserver.entity.actor.Npc npc = origin.asNpc();
            final String[] a = command.trim().split("\\s+");
            final String what = a.length > 1 ? a[1] : "main";
            try {
                switch (what) {
                    case "classes" -> loadout.classes(npc, player);
                    case "class" -> loadout.changeClass(npc, player, Integer.parseInt(a[2]));
                    case "kits" -> loadout.kits(npc, player);
                    case "kit" -> loadout.giveKit(npc, player, Integer.parseInt(a[2]));
                    case "buff" -> loadout.buffs(npc, player, a[2]);
                    case "heal" -> loadout.heal(npc, player);
                    case "queue" -> matches.join(player);
                    case "leave" -> {
                        if (!campaign.leave(player) && !dominion.leave(player) && !defense.leave(player) && !waves.leave(player) && !ffa.leave(player)) {
                            matches.leave(player);
                        }
                    }
                    case "party" -> partyMenu(npc, player);
                    case "partyjoin" -> matches.joinParty(player);
                    case "allies" -> matches.joinAllies(player, Integer.parseInt(a[2]), false);
                    case "alliesnow" -> matches.joinAllies(player, Integer.parseInt(a[2]), true);
                    case "shop" -> shop.handle(player, "arenashop");
                    case "waves" -> waves.menu(npc, player);
                    case "wavesgo" -> waves.start(player, Integer.parseInt(a[2]));
                    case "wavestop" -> waves.showTop(player, npc.getObjectId());
                    case "ffa" -> ffa.join(player);
                    case "dominion" -> dominion.show(npc, player);
                    case "rating" -> rating.show(player, npc.getObjectId());
                    default -> loadout.main(npc, player);
                }
            } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
                loadout.main(npc, player);
            }
            return true;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "arena" };
        }
    }

    /** npc_<id>_defense go|leave — the defense lobby NPC only. */
    private final class DefenseBypass implements IBypassHandler {
        @Override
        public boolean onCommand(String command, Player player, Creature origin) {
            if (defense == null) {
                return false;
            }
            if ((origin == null) && command.startsWith("defense remote ")) {
                final String[] parts = command.trim().split("\\s+", 4);
                if (parts.length >= 3) {
                    try {
                        final int npcId = Integer.parseInt(parts[2]);
                        final String sub = (parts.length >= 4) ? ("defense " + parts[3]) : "defense main";
                        defense.remote(player, npcId, sub);
                        return true;
                    } catch (NumberFormatException ignored) {
                        return false;
                    }
                }
                return false;
            }
            if ((origin == null) || !origin.isNpc()) {
                return false;
            }
            final int id = origin.asNpc().getId();
            if ((id == ArenaDefense.MERCHANT_NPC_ID) || (id == ArenaDefense.MASTER_NPC_ID) || (id == ArenaDefense.BUFFER_NPC_ID)) {
                if ((id != ArenaDefense.BUFFER_NPC_ID) && (dominion != null) && dominion.active(player)) {
                    dominion.shop(origin.asNpc(), player, command.startsWith("dominion") ? command : ("dominion " + command));
                } else {
                    defense.shop(origin.asNpc(), player, command);
                }
                return true;
            }
            if (id == DefenseCommand.COMMANDANT) {
                defense.command(origin.asNpc(), player, command);
                return true;
            }
            if (id != DEFENSE_NPC_ID) {
                return false;
            }
            final String[] a = command.trim().split("\\s+");
            final String what = a.length > 1 ? a[1] : "show";
            switch (what) {
                case "go" -> defense.start(player, parseDefenseBots(a), parseDefenseBuffer(a));
                case "leave" -> defense.leave(player);
                default -> defense.show(origin.asNpc(), player);
            }
            return true;
        }

        /** {@code go} / {@code go buffer} = with bots; {@code go solo} / {@code go solo buffer} = no bots. */
        private static boolean parseDefenseBots(String[] a) {
            for (int i = 2; i < a.length; i++) {
                if (a[i].equalsIgnoreCase("solo")) {
                    return false;
                }
            }
            return true;
        }

        /** {@code go buffer} / {@code go solo buffer} = spawn buffer; bare {@code go}/{@code go solo} = none. */
        private static boolean parseDefenseBuffer(String[] a) {
            for (int i = 2; i < a.length; i++) {
                if (a[i].equalsIgnoreCase("buffer") || a[i].equalsIgnoreCase("buff")) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "defense" };
        }
    }

    /** npc_<id>_dominion blue|red|auto|start|leave|buff — Herald Dominus and in-match master. */
    private final class DominionBypass implements IBypassHandler {
        @Override
        public boolean onCommand(String command, Player player, Creature origin) {
            if (dominion == null) {
                return false;
            }
            if ((origin != null) && origin.isNpc()) {
                final int id = origin.asNpc().getId();
                if ((id == ArenaDefense.MERCHANT_NPC_ID) || (id == ArenaDefense.MASTER_NPC_ID)) {
                    dominion.shop(origin.asNpc(), player, command);
                    return true;
                }
                if ((id != DOMINION_NPC_ID) && (id != MANAGER_NPC_ID)) {
                    return false;
                }
            } else if ((origin != null) && !origin.isNpc()) {
                return false;
            }
            final String[] a = command.trim().split("\\s+");
            final String what = a.length > 1 ? a[1] : "show";
            switch (what) {
                case "blue" -> dominion.join(player, DominionRules.Side.BLUE);
                case "red" -> dominion.join(player, DominionRules.Side.RED);
                case "auto" -> dominion.joinAuto(player);
                case "start" -> dominion.start(player);
                case "leave" -> dominion.leave(player);
                case "buff" -> {
                    if ((origin != null) && origin.isNpc()) {
                        dominion.shop(origin.asNpc(), player, command);
                    }
                }
                default -> {
                    if ((origin != null) && origin.isNpc()) {
                        dominion.show(origin.asNpc(), player);
                    }
                }
            }
            return true;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "dominion" };
        }
    }

    /** npc_<id>_campaign ... — Keeper of the Seals (Seven Seals campaign). */
    private final class CampaignBypass implements IBypassHandler {
        @Override
        public boolean onCommand(String command, Player player, Creature origin) {
            if ((campaign == null) || (origin == null) || !origin.isNpc()) {
                return false;
            }
            final int id = origin.asNpc().getId();
            if (id != CAMPAIGN_NPC_ID) {
                return false;
            }
            campaign.handleNpcCommand(origin.asNpc(), player, command);
            return true;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "campaign" };
        }
    }

    /** .1x1 = join the 1x1 queue, .leave = leave it. */
    private final class QueueCommands implements IVoicedCommandHandler {
        @Override
        public boolean onCommand(String command, Player player, String params) {
            if (command.equalsIgnoreCase("rating")) {
                rating.show(player, 0);
            } else if (command.equalsIgnoreCase("leave")) {
                if (!campaign.leave(player) && !dominion.leave(player) && !defense.leave(player) && !waves.leave(player) && !ffa.leave(player)) {
                    matches.leave(player);
                }
            } else if (command.equalsIgnoreCase("dominion")) {
                final String side = params == null ? "auto" : params.trim().toLowerCase();
                if (side.equals("blue")) {
                    dominion.join(player, DominionRules.Side.BLUE);
                } else if (side.equals("red")) {
                    dominion.join(player, DominionRules.Side.RED);
                } else if (side.equals("start")) {
                    dominion.start(player);
                } else {
                    dominion.joinAuto(player);
                }
            } else if (command.equalsIgnoreCase("waves")) {
                if ((params != null) && params.trim().equalsIgnoreCase("top")) {
                    waves.showTop(player, 0);
                } else {
                    final String n = params == null ? "" : params.trim();
                    waves.start(player, n.matches("\\d") ? Integer.parseInt(n) : 0);
                }
            } else if (command.equalsIgnoreCase("ffa")) {
                ffa.join(player);
            } else if (command.equalsIgnoreCase("defense")) {
                // .defense [solo] [buffer] — same options as Torvald (default: bots, no buffer)
                boolean withBots = true;
                boolean withBuffer = false;
                if (params != null) {
                    for (String token : params.trim().toLowerCase().split("\\s+")) {
                        if (token.isEmpty()) {
                            continue;
                        }
                        if (token.equals("solo")) {
                            withBots = false;
                        } else if (token.equals("buffer") || token.equals("buff")) {
                            withBuffer = true;
                        }
                    }
                }
                defense.start(player, withBots, withBuffer);
            } else if (command.equalsIgnoreCase("shop")) {
                if (arenaMode) {
                    shop.handle(player, "arenashop");
                }
            } else if (command.equalsIgnoreCase("party")) {
                // .party = the party as it is; .party N = a match of N with bot allies filling the team
                final String n = params == null ? "" : params.trim();
                if (n.matches("\\d")) {
                    matches.joinAllies(player, Integer.parseInt(n), false);
                } else {
                    matches.joinParty(player);
                }
            } else {
                matches.join(player);
            }
            return true;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "1x1", "party", "leave", "rating", "shop", "waves", "ffa", "dominion", "defense" };
        }
    }

    /** Party section of the Arena Manager: the party as it is, or a match of 2..9 with bot allies (queue or bots at once). */
    private void partyMenu(org.l2jmobius.gameserver.entity.actor.Npc npc, Player p) {
        final String bp = "bypass -h npc_" + npc.getObjectId() + "_arena ";
        final StringBuilder sb = new StringBuilder("<html><title>Arena Manager</title><body><center><font color=\"LEVEL\">").append(ctx.i18n().get(p, "arena.menu.party.title")).append("</font></center><br>");
        sb.append("<a action=\"").append(bp).append("partyjoin\">").append(ctx.i18n().get(p, "arena.menu.party.asIs")).append("</a><br><br>");
        sb.append(ctx.i18n().get(p, "arena.menu.party.allies")).append("<br><table width=270>");
        final int min = Math.max(2, ctx.config().getInt("PartyMinSize"));
        final int max = ctx.config().getInt("PartyMaxSize");
        for (int n = min; n <= max; n++) {
            sb.append("<tr><td width=60>").append(n).append("x").append(n).append("</td><td width=105><a action=\"").append(bp).append("allies ").append(n).append("\">").append(ctx.i18n().get(p, "arena.menu.party.queue")).append("</a></td><td width=105><a action=\"").append(bp).append("alliesnow ").append(n).append("\">").append(ctx.i18n().get(p, "arena.menu.party.now")).append("</a></td></tr>");
        }
        sb.append("</table><br><font color=\"808080\">").append(ctx.i18n().get(p, "arena.menu.party.note")).append("</font><br><center><a action=\"").append(bp).append("main\">").append(ctx.i18n().get(p, "arena.shop.back")).append("</a></center></body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    /** arenashop ...: the free shop, from the Arena Manager or .shop (no NPC needed), lobby only. */
    private final class ShopBypass implements IBypassHandler {
        @Override
        public boolean onCommand(String command, Player player, Creature origin) {
            if (arenaMode && (shop != null)) {
                if (command.startsWith(ArenaShop.PAID)) {
                    shop.handleDefense(player, command);
                } else {
                    shop.handle(player, command);
                }
            }
            return true;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "arenashop", ArenaShop.PAID };
        }
    }

    /** Removes and returns the last argument when it is a known map id (a player named like a map can still be given before it). */
    private String takeMap(List<String> args) {
        if (args.isEmpty()) {
            return null;
        }
        final String id = matches.mapId(args.get(args.size() - 1));
        if (id != null) {
            args.remove(args.size() - 1);
        }
        return id;
    }

    /** //arena: state of the closed world; //arena lobby: go to the lobby. */
    private final class AdminArena implements IAdminCommandHandler {
        @Override
        public boolean onCommand(String command, Player player) {
            final String[] a = command.trim().split("\\s+");
            if ((a.length > 1) && a[1].equalsIgnoreCase("lobby")) {
                toLobby(player);
                return true;
            }
            if ((a.length > 1) && a[1].equalsIgnoreCase("match")) {
                final Player p1 = a.length > 2 ? World.getPlayer(a[2]) : null;
                final Player p2 = a.length > 3 ? World.getPlayer(a[3]) : player;
                player.sendMessage(matches.force(p1, p2) ? "Arena: match " + p1.getName() + " vs " + p2.getName() + " starts" : "Arena: usage //arena match <name> [name2]; both online, not in a match");
                return true;
            }
            if ((a.length > 1) && a[1].equalsIgnoreCase("party")) {
                // //arena party <name> [name2] [map]: a trailing known map id forces the map
                final List<String> args = new ArrayList<>(Arrays.asList(a).subList(2, a.length));
                final String map = takeMap(args);
                final Player p1 = args.size() > 0 ? World.getPlayer(args.get(0)) : null;
                final Player p2 = args.size() > 1 ? World.getPlayer(args.get(1)) : player;
                player.sendMessage(matches.forceParty(p1, p2, map) ? "Arena: party match of " + p1.getName() + " vs " + p2.getName() + " starts" + (map == null ? "" : " on " + map) : "Arena: usage //arena party <name> [name2] [map]; maps " + matches.mapIds() + "; their parties (or each alone), nobody in a match, no common member");
                return true;
            }
            if ((a.length > 1) && a[1].equalsIgnoreCase("bot")) {
                // //arena bot [party] [name] [map]: a match against bots now (the player must be ready as for the queue)
                final List<String> args = new ArrayList<>(Arrays.asList(a).subList(2, a.length));
                final String map = takeMap(args);
                final boolean party = !args.isEmpty() && args.get(0).equalsIgnoreCase("party");
                if (party) {
                    args.remove(0);
                }
                // //arena bot party [size] ...: a size above the team gives bot allies
                int size = 0;
                if (party && !args.isEmpty() && args.get(0).matches("\\d")) {
                    size = Integer.parseInt(args.remove(0));
                }
                final Player who = !args.isEmpty() ? World.getPlayer(args.get(0)) : player;
                if ((who == null) || !matches.ready(who)) {
                    player.sendMessage("Arena: usage //arena bot [party [size]] [name] [map]; maps " + matches.mapIds() + "; the player must be in the lobby with a 3rd profession and an arena weapon, not in a match");
                    return true;
                }
                final String why = party && (size > matches.teamSize(who)) ? matches.startFilled(who, null, size, "//arena bot", map) : matches.startBotMatch(who, party, "//arena bot", map);
                player.sendMessage(why == null ? "Arena: bots for " + who.getName() + " are coming" + (map == null ? "" : " (map " + map + ")") : "Arena: " + why);
                return true;
            }
            if ((a.length > 1) && a[1].equalsIgnoreCase("ffa")) {
                // //arena ffa: the FFA queue stops waiting (start now, bots fill up to FfaMin)
                player.sendMessage("Arena: " + ffa.hurry());
                return true;
            }
            if ((a.length > 1) && a[1].equalsIgnoreCase("stopall")) {
                matches.stopAll();
                waves.stopAll();
                ffa.stopAll();
                defense.stopAll();
                dominion.stopAll();
                player.sendMessage("Arena: all matches stopped");
                return true;
            }
            int online = 0;
            int in = 0;
            for (Player p : World.getPlayers()) {
                online++;
                if (inside(p)) {
                    in++;
                }
            }
            player.sendMessage("Arena: mode=" + arenaMode + ", stock spawns=" + ctx.config().getBoolean("StockSpawns") + ", zones=" + zones.size() + "/" + zoneNames.size()
                + ", lobby=" + lobby.x() + "," + lobby.y() + "," + lobby.z() + ", players " + in + "/" + online + " inside, you inside=" + inside(player));
            player.sendMessage("Arena 1x1: " + matches.status());
            player.sendMessage("Arena missions: waves runs=" + waves.running() + ", " + ffa.status() + ", defense runs=" + defense.running() + ", dominion matches=" + dominion.running() + ", campaign runs=" + campaign.running());
            return true;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "admin_arena" };
        }
    }
}
