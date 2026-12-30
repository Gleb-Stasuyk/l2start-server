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
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.buylist.BuyListHolder;
import org.l2jmobius.gameserver.mechanics.buylist.Product;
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
 * Defense: the same pages and lists under the bypass "defenseshop", opened by the run merchant NPC only inside a run (not Alt+B).
 * There the lists are paid copies (same list id): every product at its Interlude reference price (ItemTemplate price) times
 * DefenseGmShopRate percent, paid with run adena; items without a reference price are not sold. The purchase is checked
 * against the paid copy (BuyListFilter.list, API 1.20), so a free list opened in the lobby cannot be used in a run, and the
 * bought items become run items (BuyListFilter.bought). The free .shop stays lobby only.
 */
final class ArenaShop {
    static final String PAID = "defenseshop";
    private static final String ROOT = "gmshops.htm";
    private static final Pattern HTML = Pattern.compile("admin_html\\s+([\\w/.-]+\\.htm)");
    private static final Pattern BUY = Pattern.compile("admin_buy\\s+(\\d+)");
    private static final Pattern LIST_ID = Pattern.compile("admin_buy\\s+(\\d+)");
    private static final Pattern CREATE_ROW = Pattern.compile("<table width=260>\\s*<tr>\\s*<td>Item-ID:.*?</table>", Pattern.DOTALL);

    private final ModuleContext ctx;
    private final ArenaMatches matches;
    ArenaDefense defense;
    ArenaDominion dominion;
    ArenaCampaign campaign;
    /** Lists of the stock GM shop pages (admin_buy ids found in gmshops.htm and gmstore/**). */
    private final Set<Integer> lists = ConcurrentHashMap.newKeySet();
    /** Strict whitelist of buylists allowed in Defense GM Shop (C/B/A/S SA weapons, C/B/A/S armor, top jewels, spell consumables, scrolls; no D/NG, no non-SA weapons). */
    static final Set<Integer> DEFENSE_LISTS = Set.of(
        95110, 95111, 95112, 95113, // C-grade SA weapons
        95120, 95121,               // B-grade SA weapons
        95130, 95131, 95132,        // A-grade SA weapons
        95140,                      // S-grade SA weapons
        9953, 9954, 9955, 9956,     // C, B, A, S armor sets (no NG/D/Apella)
        95150,                      // Top jewels (Blessed C, Black Ore B, Majestic A, Tateossian S)
        95160, 9979, 9938, 9928, 9948, // Spell consumables, Arrows, Shots, Potions, Dyes (no Elixirs, no SA crystals)
        9930, 9931                  // Misc scrolls, Enchant scrolls
    );
    /** player object id -> list ids this shop sent him (he may buy from them while in the lobby). */
    private final java.util.Map<Integer, Set<Integer>> opened = new ConcurrentHashMap<>();
    /** list id -> paid copy for the Defense, built for paidRate. */
    private final java.util.Map<Integer, BuyListHolder> paid = new ConcurrentHashMap<>();
    private volatile int paidRate = -1;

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
        return !p.isDead() && (p.getInstanceId() == 0) && ArenaLoadout.inLobby(p) && !matches.inMatch(p) && ((defense == null) || !defense.active(p)) && ((dominion == null) || !dominion.active(p)) && ((campaign == null) || !campaign.active(p));
    }

    private boolean inDefense(Player p) {
        return ((defense != null) && defense.shopOpen(p)) || ((dominion != null) && dominion.shopOpen(p)) || ((campaign != null) && campaign.shopOpen(p));
    }

    /** Hook P15-BUYLIST: the player may buy from a GM shop list this shop opened for him, in the lobby (free) or in his run (paid). */
    private static String btn(String label, String action) {
        return "<td align=center><button action=\"bypass " + action + "\" value=\"" + label + "\" width=\"120\" height=\"21\" back=\"bigbutton_over\" fore=\"bigbutton\"></td>";
    }

    /** Pages allowed in Defense GM Shop (C/B/A/S only, SA weapons only, top jewels, spell consumables; stock gmshops.htm untouched). */
    static boolean isDefensePage(String path) {
        if (path == null) {
            return false;
        }
        return switch (path.replace('\\', '/')) {
            case ROOT, "gmstore/gear/weapons.htm", "gmstore/gear/weapons/c.htm", "gmstore/gear/weapons/b.htm", "gmstore/gear/weapons/a.htm",
                 "gmstore/gear/armor.htm", "gmstore/gear/jewels.htm", "gmstore/consumables.htm", "gmstore/scrolls.htm" -> true;
            default -> false;
        };
    }

    /** Clean HTML pages for paid session GM Shop (C/B/A/S, SA weapons only, top jewels, spell consumables). */
    static String defensePageHtml(String clean) {
        return defensePageHtml(clean, "GM Shop - Оборона");
    }

    static String defensePageHtml(String clean, String title) {
        final String head = "<html><title>GM Shop</title><body><center><table width=270><tr><td align=center><font color=\"LEVEL\">" + title + "</font></td></tr></table><br>";
        final String back = "<br><table width=260><tr>" + btn("Back", "defenseshop") + "</tr></table></center></body></html>";
        return switch (clean) {
            case "gmstore/gear/weapons.htm" -> head + "<font color=\"B09979\">Оружие с SA (C / B / A / S)</font><br><table width=260>"
                + "<tr>" + btn("C Grade (SA)", "defenseshop html gmstore/gear/weapons/c.htm") + btn("B Grade (SA)", "defenseshop html gmstore/gear/weapons/b.htm") + "</tr>"
                + "<tr>" + btn("A Grade (SA)", "defenseshop html gmstore/gear/weapons/a.htm") + btn("S Grade (SA)", "defenseshop buy 95140") + "</tr>"
                + "</table>" + back;
            case "gmstore/gear/weapons/c.htm" -> head + "<font color=\"B09979\">C Grade - Оружие с SA</font><br><table width=260>"
                + "<tr>" + btn("Swords", "defenseshop buy 95110") + btn("Blunts / Staffs", "defenseshop buy 95111") + "</tr>"
                + "<tr>" + btn("Daggers / Fists", "defenseshop buy 95112") + btn("Bows / Poles", "defenseshop buy 95113") + "</tr>"
                + "</table><br><table width=260><tr>" + btn("Back", "defenseshop html gmstore/gear/weapons.htm") + "</tr></table></center></body></html>";
            case "gmstore/gear/weapons/b.htm" -> head + "<font color=\"B09979\">B Grade - Оружие с SA</font><br><table width=260>"
                + "<tr>" + btn("Swords / Blunts", "defenseshop buy 95120") + btn("Bow / Dag / Pole", "defenseshop buy 95121") + "</tr>"
                + "</table><br><table width=260><tr>" + btn("Back", "defenseshop html gmstore/gear/weapons.htm") + "</tr></table></center></body></html>";
            case "gmstore/gear/weapons/a.htm" -> head + "<font color=\"B09979\">A Grade - Оружие с SA</font><br><table width=260>"
                + "<tr>" + btn("Swords", "defenseshop buy 95130") + btn("Blunts / Staffs", "defenseshop buy 95131") + "</tr>"
                + "<tr>" + btn("Bow / Dag / Pole", "defenseshop buy 95132") + "</tr>"
                + "</table><br><table width=260><tr>" + btn("Back", "defenseshop html gmstore/gear/weapons.htm") + "</tr></table></center></body></html>";
            case "gmstore/gear/armor.htm" -> head + "<font color=\"B09979\">Броня (C / B / A / S)</font><br><table width=260>"
                + "<tr>" + btn("C Grade Sets", "defenseshop buy 9953") + btn("B Grade Sets", "defenseshop buy 9954") + "</tr>"
                + "<tr>" + btn("A Grade Sets", "defenseshop buy 9955") + btn("S Grade Sets", "defenseshop buy 9956") + "</tr>"
                + "</table>" + back;
            case "gmstore/gear/jewels.htm" -> head + "<font color=\"B09979\">Топ бижутерия (C / B / A / S)</font><br><table width=260>"
                + "<tr>" + btn("Top Jewels C-S", "defenseshop buy 95150") + "</tr>"
                + "</table>" + back;
            case "gmstore/consumables.htm" -> head + "<font color=\"B09979\">Расходники</font><br><table width=260>"
                + "<tr>" + btn("Spell Ore/Cryst", "defenseshop buy 95160") + btn("Shots", "defenseshop buy 9938") + "</tr>"
                + "<tr>" + btn("Arrows", "defenseshop buy 9979") + btn("Potions", "defenseshop buy 9928") + "</tr>"
                + "<tr>" + btn("Dyes", "defenseshop buy 9948") + "</tr>"
                + "</table>" + back;
            case "gmstore/scrolls.htm" -> head + "<font color=\"B09979\">Свитки</font><br><table width=260>"
                + "<tr>" + btn("Enchant Scrolls", "defenseshop buy 9931") + btn("Misc Scrolls", "defenseshop buy 9930") + "</tr>"
                + "</table>" + back;
            default -> defenseRootHtml(title);
        };
    }

    /** Clean main menu for paid session GM Shop with only the 5 allowed sections. Stock gmshops.htm is untouched for admin / lobby .shop. */
    static String defenseRootHtml() {
        return defenseRootHtml("GM Shop - Оборона");
    }

    static String defenseRootHtml(String title) {
        return "<html><title>GM Shop</title><body><center>"
            + "<table width=270><tr><td align=center><font color=\"LEVEL\">" + title + "</font></td></tr></table>"
            + "<br><table width=260>"
            + "<tr>" + btn("Weapons (SA)", "defenseshop html gmstore/gear/weapons.htm") + btn("Armor (C-S)", "defenseshop html gmstore/gear/armor.htm") + "</tr>"
            + "<tr>" + btn("Top Jewels", "defenseshop buy 95150") + btn("Consumables", "defenseshop html gmstore/consumables.htm") + "</tr>"
            + "<tr>" + btn("Scrolls", "defenseshop html gmstore/scrolls.htm") + "</tr>"
            + "</table></center></body></html>";
    }

    boolean buyAllowed(Player p, int listId) {
        final Set<Integer> mine = opened.get(p.getObjectId());
        if ((mine == null) || !mine.contains(listId)) {
            return false;
        }
        if (inDefense(p)) {
            return DEFENSE_LISTS.contains(listId);
        }
        return lists.contains(listId) && lobby(p);
    }

    /** Hook P15-BUYLIST, API 1.20: in a run the purchase is priced by the paid copy; in the lobby by the stock (free) list. */
    BuyListHolder list(Player p, int listId) {
        return inDefense(p) ? paid(listId, paidRatePercent(p)) : null;
    }

    void bought(Player p, Item item) {
        if ((defense != null) && defense.shopOpen(p)) {
            defense.markBought(p, item);
        } else if ((dominion != null) && dominion.shopOpen(p)) {
            dominion.markBought(p, item);
        } else if ((campaign != null) && campaign.shopOpen(p)) {
            campaign.markBought(p, item);
        }
    }

    private String paidShopTitle(Player p) {
        if ((campaign != null) && campaign.shopOpen(p)) {
            return "GM Shop - Кампания";
        }
        if ((dominion != null) && dominion.shopOpen(p)) {
            return "GM Shop - Доминион";
        }
        return "GM Shop - Оборона";
    }

    private int paidRatePercent(Player p) {
        if ((dominion != null) && dominion.shopOpen(p)) {
            return Math.max(1, ctx.config().getInt("DominionGmShopRate"));
        }
        return Math.max(1, ctx.config().getInt("DefenseGmShopRate"));
    }

    /**
     * Crystal Scroll (100% enchant) item ids → synthetic reference price = exactly 2× the matching Blessed scroll
     * Interlude reference price. Stock ItemData leaves Crystal scrolls at price 0, so without this they never appear
     * in the paid Defense GM shop. EnchantItemData already gives them bonusRate 100 (never fail / never break).
     */
    static final java.util.Map<Integer, Long> CRYSTAL_SCROLL_REF = java.util.Map.ofEntries(
        java.util.Map.entry(957, 1_800_000L), // Crystal W D = 2 × Blessed 6575 (900_000)
        java.util.Map.entry(958, 200_000L), // Crystal A D = 2 × Blessed 6576 (100_000)
        java.util.Map.entry(953, 6_000_000L), // Crystal W C = 2 × Blessed 6573 (3_000_000)
        java.util.Map.entry(954, 700_000L), // Crystal A C = 2 × Blessed 6574 (350_000)
        java.util.Map.entry(949, 14_000_000L), // Crystal W B = 2 × Blessed 6571 (7_000_000)
        java.util.Map.entry(950, 1_500_000L), // Crystal A B = 2 × Blessed 6572 (750_000)
        java.util.Map.entry(731, 30_000_000L), // Crystal W A = 2 × Blessed 6569 (15_000_000)
        java.util.Map.entry(732, 3_600_000L), // Crystal A A = 2 × Blessed 6570 (1_800_000)
        java.util.Map.entry(961, 60_000_000L), // Crystal W S = 2 × Blessed 6577 (30_000_000)
        java.util.Map.entry(962, 9_000_000L) // Crystal A S = 2 × Blessed 6578 (4_500_000)
    );
    /** Blessed scroll ids paired with Crystal scrolls above (same grade / weapon|armor). */
    static final java.util.Map<Integer, Integer> CRYSTAL_TO_BLESSED = java.util.Map.ofEntries(
        java.util.Map.entry(957, 6575), java.util.Map.entry(958, 6576),
        java.util.Map.entry(953, 6573), java.util.Map.entry(954, 6574),
        java.util.Map.entry(949, 6571), java.util.Map.entry(950, 6572),
        java.util.Map.entry(731, 6569), java.util.Map.entry(732, 6570),
        java.util.Map.entry(961, 6577), java.util.Map.entry(962, 6578)
    );

    /** Paid copy of a stock GM shop list: reference price x session GM rate %, at least 1 adena; no reference price, not sold. */
    private BuyListHolder paid(int listId, int rate) {
        final int r = Math.max(1, rate);
        if (r != paidRate) {
            paid.clear();
            paidRate = r;
        }
        return paid.computeIfAbsent(listId, id -> {
            final BuyListHolder stock = BuyListData.getInstance().getBuyList(id);
            final BuyListHolder copy = new BuyListHolder(id);
            if (stock != null) {
                for (Product pr : stock.getProducts()) {
                    long ref = pr.getItem().getReferencePrice();
                    if (ref <= 0) {
                        ref = crystalScrollReference(pr.getItem().getId());
                    }
                    if (ref <= 0) {
                        continue;
                    }
                    copy.addProduct(new Product(id, pr.getItem(), (int) paidPrice(ref, r), 0, -1));
                }
            }
            return copy;
        });
    }

    /** Synthetic reference for a Crystal (100%) enchant scroll, or 0 when the item is not one. */
    static long crystalScrollReference(int itemId) {
        return CRYSTAL_SCROLL_REF.getOrDefault(itemId, 0L);
    }

    /** One item in the paid Defense shop: reference price x rate %, rounded, at least 1 adena. */
    static long paidPrice(long reference, int ratePercent) {
        return Math.max(1, Math.min(Integer.MAX_VALUE, Math.round((reference * (double) ratePercent) / 100)));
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
        open(p, a, "arenashop", false);
    }

    /** defenseshop ...: the paid GM shop of the Defense (run merchant NPC), inside the player's run only. */
    void handleDefense(Player p, String command) {
        if (!inDefense(p)) {
            p.sendMessage("Платный GM-магазин доступен только в Обороне, Доминионе или лагере Кампании.");
            return;
        }
        open(p, command.trim().split("\\s+"), PAID, true);
    }

    private void open(Player p, String[] a, String prefix, boolean pay) {
        if ((a.length >= 3) && a[1].equals("html")) {
            page(p, a[2], prefix);
        } else if ((a.length >= 3) && a[1].equals("buy")) {
            buy(p, a[2], pay);
        } else {
            page(p, ROOT, prefix);
        }
    }

    /** Rewrites the admin bypasses of a stock GM shop page to the arena shop bypass. */
    static String rewrite(String html) {
        return rewrite(html, "arenashop");
    }

    static String rewrite(String html, String prefix) {
        String s = CREATE_ROW.matcher(html).replaceAll("");
        s = HTML.matcher(s).replaceAll(m -> prefix + " html " + (m.group(1).equals(ROOT) ? "" : m.group(1)).trim());
        s = BUY.matcher(s).replaceAll(prefix + " buy $1");
        s = s.replace("admin_admin7", prefix).replace("admin_admin", prefix);
        return s;
    }

    private void page(Player p, String path, String prefix) {
        final String clean = path.replace('\\', '/');
        final boolean def = PAID.equals(prefix);
        if (clean.contains("..") || !(clean.equals(ROOT) || clean.startsWith("gmstore/")) || (def && !isDefensePage(clean))) {
            page(p, ROOT, prefix);
            return;
        }
        if (def) {
            final NpcHtmlMessage msg = new NpcHtmlMessage(0);
            msg.setHtml(defensePageHtml(clean, paidShopTitle(p)));
            p.sendPacket(msg);
            return;
        }
        final String html = HtmCache.getInstance().getHtm(p, "data/html/admin/" + clean);
        if (html == null) {
            ctx.log().warn("gm shop page data/html/admin/" + clean + " missing");
            page(p, ROOT, prefix);
            return;
        }
        final NpcHtmlMessage msg = new NpcHtmlMessage(0);
        msg.setHtml(rewrite(html, prefix));
        p.sendPacket(msg);
    }

    private void buy(Player p, String idText, boolean pay) {
        final int id;
        try {
            id = Integer.parseInt(idText);
        } catch (NumberFormatException e) {
            return;
        }
        if (pay ? !DEFENSE_LISTS.contains(id) : !lists.contains(id)) {
            return;
        }
        final BuyListHolder list = pay ? paid(id, paidRatePercent(p)) : BuyListData.getInstance().getBuyList(id);
        if ((list == null) || list.getProducts().isEmpty()) {
            p.sendPacket(ActionFailed.STATIC_PACKET);
            return;
        }
        opened.computeIfAbsent(p.getObjectId(), k -> ConcurrentHashMap.newKeySet()).add(id);
        p.sendPacket(new BuyList(list, p.getAdena(), 0));
        p.sendPacket(ActionFailed.STATIC_PACKET);
    }
}
