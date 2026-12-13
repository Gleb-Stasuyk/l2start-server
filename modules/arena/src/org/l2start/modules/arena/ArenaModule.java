package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneType;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureSkillUse;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.mechanics.events.EventType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureTeleported;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.npc.OnNpcFirstTalk;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLogin;
import org.l2start.platform.api.GameModule;
import org.l2start.platform.api.ModuleContext;

/**
 * Arena server, stage E1 (docs/ARENA_PLAN.md): closed world around the Aden Coliseum. Stock world spawns are off
 * (hook P12-SPAWNS-STOCK-OFF), the lobby with the Arena Manager is in the Coliseum peace zone, and a player found outside
 * the allowed zones (on login, after any teleport: unstuck, "to village", scrolls, GM teleports of others; and by a periodic
 * check for walking out) is sent back to the lobby.
 */
public final class ArenaModule implements GameModule {
    static final int MANAGER_NPC_ID = 95100;

    private ModuleContext ctx;
    private volatile boolean arenaMode;
    private volatile boolean gmFree;
    private volatile ArenaRules.Point lobby;
    private volatile List<String> zoneNames = List.of();
    private volatile List<ZoneType> zones = List.of();
    private volatile int fallbackRadius;
    private volatile boolean blockPotions;
    private volatile boolean blockSummons;
    private ArenaLoadout loadout;

    @Override
    public void onEnable(ModuleContext context) {
        ctx = context;
        load();
        if (arenaMode && !ctx.config().getBoolean("StockSpawns")) {
            ctx.disableStockSpawns();
            ctx.log().info("stock data/spawns off: only module spawns (lobby NPCs) are loaded");
        }
        ctx.events().<OnPlayerLogin> onPlayers(EventType.ON_PLAYER_LOGIN, e -> onLogin(e.getPlayer()));
        ctx.events().<OnCreatureTeleported> onPlayers(EventType.ON_CREATURE_TELEPORTED, e -> onTeleported(e.getCreature()));
        loadout = new ArenaLoadout(ctx);
        ctx.events().<OnNpcFirstTalk> onNpc(MANAGER_NPC_ID, EventType.ON_NPC_FIRST_TALK, e -> loadout.main(e.getNpc(), e.getPlayer()));
        ctx.handlers().bypass(new ManagerBypass());
        // E2: arena items stay with their owner; no potions outside the lobby; no summons/pets in battle zones.
        ctx.lockItems(item -> arenaMode && ArenaLoadout.ISSUED.contains(item.getId()));
        ctx.onItemUse(this::allowItem);
        ctx.events().<OnCreatureSkillUse> vetoPlayers(EventType.ON_CREATURE_SKILL_USE, e -> vetoSkill(e.getCaster(), e.getSkill()));
        ctx.handlers().admin(new AdminArena());
        ctx.log().info("enabled: arenaMode=" + arenaMode + ", lobby=" + lobby + ", zones=" + zoneNames);
    }

    @Override
    public void onServerReady(ModuleContext context) {
        resolveZones();
        final Duration period = ctx.config().getDuration("CheckPeriod");
        ctx.scheduler().fixedRate("bounds", period, period, this::sweep);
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
        blockSummons = ctx.config().getBoolean("BlockSummons");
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
        if (p == null) {
            return;
        }
        remember(p);
        check(p, "login");
        loadout.shots(p, true);
    }

    private void onTeleported(Creature c) {
        if ((c != null) && c.isPlayer()) {
            check(c.asPlayer(), "teleport");
        }
    }

    private void sweep() {
        if (!arenaMode) {
            return;
        }
        for (Player p : World.getPlayers()) {
            if (p.isOnline() && !p.isTeleporting()) {
                check(p, "outside");
                loadout.shots(p, false);
                if (blockSummons && p.hasSummon() && !ArenaLoadout.inLobby(p) && !(p.isGM() && gmFree)) {
                    p.getSummon().unSummon(p);
                    p.sendMessage(ctx.i18n().get(p, "arena.noSummon"));
                }
            }
        }
    }

    private void check(Player p, String why) {
        if (ArenaRules.decide(arenaMode, p.isGM(), gmFree, inside(p)) != ArenaRules.Action.RETURN_TO_LOBBY) {
            return;
        }
        final ArenaRules.Point l = lobby;
        ctx.log().debug("return to lobby (" + why + "): " + p.getName() + " at " + p.getX() + "," + p.getY() + "," + p.getZ());
        p.teleToLocation(l.x(), l.y(), l.z(), l.heading());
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
                ctx.db().update("INSERT INTO " + ctx.db().table("player") + " (char_id, char_name, first_seen, last_login) VALUES (?, ?, ?, ?)"
                    + " ON DUPLICATE KEY UPDATE char_name = VALUES(char_name), last_login = VALUES(last_login)", charId, name, now, now);
            } catch (Exception e) {
                ctx.log().warn("player record failed: " + e.getMessage());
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
            p.sendMessage(ctx.i18n().get(p, "arena.noPotion"));
            return false;
        }
        if (blockSummons && (item.getEtcItem() != null) && "SummonItems".equals(item.getEtcItem().getHandlerName())) {
            p.sendMessage(ctx.i18n().get(p, "arena.noSummon"));
            return false;
        }
        return true;
    }

    /** ON_CREATURE_SKILL_USE veto: no servitor/pet summoning outside the lobby (BlockSummons; E4 may relax it for parties). */
    private boolean vetoSkill(Creature caster, org.l2jmobius.gameserver.mechanics.skill.Skill skill) {
        if (!blockSummons || (caster == null) || !caster.isPlayer() || (skill == null)) {
            return false;
        }
        final Player p = caster.asPlayer();
        if (free(p) || ArenaLoadout.inLobby(p) || !skill.hasEffectType(EffectType.SUMMON, EffectType.SUMMON_PET)) {
            return false;
        }
        p.sendMessage(ctx.i18n().get(p, "arena.noSummon"));
        return true;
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

    /** //arena: state of the closed world; //arena lobby: go to the lobby. */
    private final class AdminArena implements IAdminCommandHandler {
        @Override
        public boolean onCommand(String command, Player player) {
            if (command.trim().equalsIgnoreCase("admin_arena lobby")) {
                final ArenaRules.Point l = lobby;
                player.teleToLocation(l.x(), l.y(), l.z(), l.heading());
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
            return true;
        }

        @Override
        public String[] getCommandList() {
            return new String[] { "admin_arena" };
        }
    }
}
