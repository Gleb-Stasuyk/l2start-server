package org.l2start.modules.arena;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.l2jmobius.gameserver.cache.HtmCache;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.BuyListData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.mechanics.buylist.BuyListHolder;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.BuyList;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2start.platform.api.ModuleContext;

/**
 * The standard Mobius GM shop (//gmshop: data/html/admin/gmshops.htm and gmstore/**, buylists 9xxx with price 0) for arena
 * players, opened by .shop and the Arena Manager "Магазин" button, lobby only. The stock pages are served as they are, with
 * their admin bypasses rewritten to "arenashop ..." (a player cannot use admin commands). Buying goes through the stock
 * RequestBuyItem purchase, allowed without a merchant by the platform hook P15-BUYLIST (ctx.allowBuyList, API 1.17) for the
 * lists this shop opened for the player. The GM-only "Create Item" row of the main page is left out.
 * Bypass: arenashop | arenashop html <gmstore/page.htm> | arenashop buy <listId>.
 */
final class ArenaShop {
    private static final String ROOT = "gmshops.htm";
    private static final Pattern HTML = Pattern.compile("admin_html\\s+([\\w/.-]+\\.htm)");
    private static final Pattern BUY = Pattern.compile("admin_buy\\s+(\\d+)");
    private static final Pattern LIST_ID = Pattern.compile("admin_buy\\s+(\\d+)");
    private static final Pattern CREATE_ROW = Pattern.compile("<table width=260>\\s*<tr>\\s*<td>Item-ID:.*?</table>", Pattern.DOTALL);

    private final ModuleContext ctx;
    private final ArenaMatches matches;
    /** Lists of the stock GM shop pages (admin_buy ids found in gmshops.htm and gmstore/**). */
    private final Set<Integer> lists = ConcurrentHashMap.newKeySet();
    /** player object id -> list ids this shop sent him (he may buy from them while in the lobby). */
    private final java.util.Map<Integer, Set<Integer>> opened = new ConcurrentHashMap<>();

    ArenaShop(ModuleContext ctx, ArenaMatches matches) {
        this.ctx = ctx;
        this.matches = matches;
        loadLists();
    }

    private File adminDir() {
        return new File(ServerConfig.DATAPACK_ROOT, "data/html/admin");
    }

    private void loadLists() {
        final File dir = adminDir();
        try (Stream<java.nio.file.Path> files = Files.walk(dir.toPath())) {
            files.filter(f -> f.toString().endsWith(".htm")).filter(f -> f.getFileName().toString().equals(ROOT) || f.toString().replace('\\', '/').contains("/gmstore/")).forEach(f -> {
                try {
                    final Matcher m = LIST_ID.matcher(Files.readString(f, StandardCharsets.UTF_8));
                    while (m.find()) {
                        lists.add(Integer.parseInt(m.group(1)));
                    }
                } catch (Exception e) {
                    ctx.log().warn("gm shop page " + f + " not read: " + e.getMessage());
                }
            });
        } catch (Exception e) {
            ctx.log().warn("gm shop pages not found in " + dir + ": " + e.getMessage());
        }
        ctx.log().info("shop: standard Mobius GM shop, " + lists.size() + " buylists");
    }

    private boolean lobby(Player p) {
        return !p.isDead() && ArenaLoadout.inLobby(p) && !matches.inMatch(p);
    }

    /** Hook P15-BUYLIST: the player may buy from a GM shop list this shop opened for him, while he is in the lobby. */
    boolean buyAllowed(Player p, int listId) {
        final Set<Integer> mine = opened.get(p.getObjectId());
        return (mine != null) && mine.contains(listId) && lists.contains(listId) && lobby(p);
    }

    void forget(int objectId) {
        opened.remove(objectId);
    }

    private boolean allowed(Player p) {
        if (!lobby(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.shop.lobby"));
            return false;
        }
        return true;
    }

    void handle(Player p, String command) {
        final String[] a = command.trim().split("\\s+");
        if (!allowed(p)) {
            return;
        }
        if ((a.length >= 3) && a[1].equals("html")) {
            page(p, a[2]);
        } else if ((a.length >= 3) && a[1].equals("buy")) {
            buy(p, a[2]);
        } else {
            page(p, ROOT);
        }
    }

    /** Rewrites the admin bypasses of a stock GM shop page to the arena shop bypass. */
    static String rewrite(String html) {
        String s = CREATE_ROW.matcher(html).replaceAll("");
        s = HTML.matcher(s).replaceAll(m -> "arenashop html " + (m.group(1).equals(ROOT) ? "" : m.group(1)).trim());
        s = BUY.matcher(s).replaceAll("arenashop buy $1");
        s = s.replace("admin_admin7", "arenashop").replace("admin_admin", "arenashop");
        return s;
    }

    private void page(Player p, String path) {
        final String clean = path.replace('\\', '/');
        if (clean.contains("..") || !(clean.equals(ROOT) || clean.startsWith("gmstore/"))) {
            page(p, ROOT);
            return;
        }
        final String html = HtmCache.getInstance().getHtm(p, "data/html/admin/" + clean);
        if (html == null) {
            ctx.log().warn("gm shop page data/html/admin/" + clean + " missing");
            page(p, ROOT);
            return;
        }
        final NpcHtmlMessage msg = new NpcHtmlMessage(0);
        msg.setHtml(rewrite(html));
        p.sendPacket(msg);
    }

    private void buy(Player p, String idText) {
        final int id;
        try {
            id = Integer.parseInt(idText);
        } catch (NumberFormatException e) {
            return;
        }
        if (!lists.contains(id)) {
            return;
        }
        final BuyListHolder list = BuyListData.getInstance().getBuyList(id);
        if (list == null) {
            p.sendPacket(ActionFailed.STATIC_PACKET);
            return;
        }
        opened.computeIfAbsent(p.getObjectId(), k -> ConcurrentHashMap.newKeySet()).add(id);
        p.sendPacket(new BuyList(list, p.getAdena(), 0));
        p.sendPacket(ActionFailed.STATIC_PACKET);
    }
}
