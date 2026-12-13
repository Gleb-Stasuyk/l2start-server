package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneType;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.mechanics.events.EventType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureTeleported;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.npc.OnNpcFirstTalk;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.player.OnPlayerLogin;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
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
        ctx.events().<OnNpcFirstTalk> onNpc(MANAGER_NPC_ID, EventType.ON_NPC_FIRST_TALK, e -> managerPage(e.getNpc().getObjectId(), e.getPlayer()));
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

    private void managerPage(int objectId, Player player) {
        final NpcHtmlMessage msg = new NpcHtmlMessage(objectId);
        msg.setFile(player, ctx.resources().html(MANAGER_NPC_ID + ".htm"));
        player.sendPacket(msg);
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
