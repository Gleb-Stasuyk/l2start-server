package org.l2start.modules.arena;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2start.platform.api.ModuleContext;

/**
 * Free GM shop of the arena (Arena Manager "Shop" button and .shop, lobby only): every S-grade weapon (with special abilities),
 * the three S armor sets, S/A shields, Tateossian and Majestic jewelry at +GearEnchant, and the consumables skills and bows need.
 * No price, no ingredients: the module creates the item itself, so it gets the same arena lock as the kits (no drop, trade, sale,
 * warehouse). No potions (they are blocked in fights anyway). Bypass: arenashop [cat <key> | buy <key> <itemId>].
 */
final class ArenaShop {
    /** A shop category: i18n key arena.shop.cat.<key>, items, how many per purchase (1 = gear at +GearEnchant). */
    record Category(String key, List<Integer> items, int count) {
        boolean gear() {
            return count == 1;
        }
    }

    static final Map<String, Category> CATEGORIES = new LinkedHashMap<>();
    static {
        cat("sword", 1, 6364, 6581, 6582, 6583); // Forgotten Blade
        cat("bigsword", 1, 6372, 6605, 6606, 6607); // Heaven's Divider
        cat("blunt", 1, 6365, 6584, 6585, 6586, 6579, 6608, 6609, 6610); // Basalt Battlehammer, Arcana Mace
        cat("bigblunt", 1, 6366, 6587, 6588, 6589, 6369, 6596, 6597, 6598); // Imperial Staff, Dragon Hunter Axe
        cat("dagger", 1, 6367, 6590, 6591, 6592); // Angel Slayer
        cat("bow", 1, 6368, 6593, 6594, 6595, 7575, 7576, 7577, 7578); // Shining Bow, Draconic Bow
        cat("pole", 1, 6370, 6599, 6600, 6601); // Saint Spear
        cat("fist", 1, 6371, 6602, 6603, 6604); // Demon Splinter
        cat("dual", 1, 6580); // Tallum Blade*Dark Legion's Edge
        cat("heavy", 1, 6378, 6373, 6374, 6375, 6376); // Imperial Crusader
        cat("light", 1, 6382, 6379, 6380, 6381); // Draconic Leather
        cat("robe", 1, 6386, 6383, 6384, 6385); // Major Arcana
        cat("shield", 1, 6377, 641, 2498); // Imperial Crusader Shield (S), Dark Crystal Shield, Shield of Nightmare (A)
        cat("jewel", 1, 858, 889, 920, 862, 893, 924); // Tateossian (S), Majestic (A)
        cat("shots", 1000, 1467, 2514, 3952); // Soulshot S, Spiritshot S, Blessed Spiritshot S
        cat("ammo", 1000, 1345, 3031, 1785); // Shining Arrow, Spirit Ore, Soul Ore
    }

    /** Every item id the shop gives (locked like the kits). */
    static final Set<Integer> ITEMS;
    /** Shop weapons (count as arena weapons for the queues). */
    static final Set<Integer> WEAPONS;
    static {
        final Set<Integer> all = new LinkedHashSet<>();
        final Set<Integer> weapons = new LinkedHashSet<>();
        for (Category c : CATEGORIES.values()) {
            all.addAll(c.items());
            if (List.of("sword", "bigsword", "blunt", "bigblunt", "dagger", "bow", "pole", "fist", "dual").contains(c.key())) {
                weapons.addAll(c.items());
            }
        }
        ITEMS = Collections.unmodifiableSet(all);
        WEAPONS = Collections.unmodifiableSet(weapons);
    }

    private static void cat(String key, int count, int... ids) {
        CATEGORIES.put(key, new Category(key, java.util.Arrays.stream(ids).boxed().toList(), count));
    }

    private final ModuleContext ctx;
    private final ArenaMatches matches;

    ArenaShop(ModuleContext ctx, ArenaMatches matches) {
        this.ctx = ctx;
        this.matches = matches;
    }

    private boolean allowed(Player p) {
        if (p.isDead() || !ArenaLoadout.inLobby(p) || matches.inMatch(p)) {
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
        if ((a.length >= 3) && a[1].equals("cat")) {
            category(p, CATEGORIES.get(a[2]), null);
        } else if ((a.length >= 4) && a[1].equals("buy")) {
            buy(p, CATEGORIES.get(a[2]), a[3]);
        } else {
            main(p);
        }
    }

    private void send(Player p, String body) {
        final NpcHtmlMessage msg = new NpcHtmlMessage(0);
        msg.setHtml("<html><title>" + ctx.i18n().get(p, "arena.shop.title") + "</title><body>" + body + "</body></html>");
        p.sendPacket(msg);
    }

    private static String button(String text, String bypass, int width) {
        return "<button value=\"" + text + "\" action=\"bypass -h " + bypass + "\" width=" + width + " height=21 back=\"L2UI_ch3.Btn1_normalOn\" fore=\"L2UI_ch3.Btn1_normal\">";
    }

    void main(Player p) {
        final StringBuilder sb = new StringBuilder("<center><font color=\"LEVEL\">").append(ctx.i18n().get(p, "arena.shop.title")).append("</font></center><br>");
        sb.append(ctx.i18n().get(p, "arena.shop.intro", ctx.config().getInt("GearEnchant"))).append("<br><br>");
        section(sb, p, "arena.shop.weapons", "sword", "bigsword", "blunt", "bigblunt", "dagger", "bow", "pole", "fist", "dual");
        section(sb, p, "arena.shop.armor", "heavy", "light", "robe", "shield");
        section(sb, p, "arena.shop.jewelry", "jewel");
        section(sb, p, "arena.shop.consumables", "shots", "ammo");
        send(p, sb.toString());
    }

    private void section(StringBuilder sb, Player p, String title, String... keys) {
        sb.append("<font color=\"LEVEL\">").append(ctx.i18n().get(p, title)).append("</font><br><table width=270>");
        for (int i = 0; i < keys.length; i += 2) {
            sb.append("<tr><td>").append(button(ctx.i18n().get(p, "arena.shop.cat." + keys[i]), "arenashop cat " + keys[i], 130)).append("</td><td>");
            if ((i + 1) < keys.length) {
                sb.append(button(ctx.i18n().get(p, "arena.shop.cat." + keys[i + 1]), "arenashop cat " + keys[i + 1], 130));
            }
            sb.append("</td></tr>");
        }
        sb.append("</table><br>");
    }

    private void category(Player p, Category c, String note) {
        if (c == null) {
            main(p);
            return;
        }
        final StringBuilder sb = new StringBuilder("<center><font color=\"LEVEL\">").append(ctx.i18n().get(p, "arena.shop.cat." + c.key())).append("</font></center><br>");
        if (note != null) {
            sb.append("<font color=\"00FF00\">").append(note).append("</font><br><br>");
        }
        sb.append("<table width=270>");
        final int enchant = ctx.config().getInt("GearEnchant");
        for (int id : c.items()) {
            final ItemTemplate t = ItemData.getInstance().getTemplate(id);
            if (t == null) {
                continue;
            }
            final String name = (c.gear() && (enchant > 0) ? "+" + enchant + " " : "") + t.getName() + (c.gear() ? "" : " x" + c.count());
            sb.append("<tr><td width=200>").append(name).append("</td><td width=70>").append(button(ctx.i18n().get(p, "arena.shop.take"), "arenashop buy " + c.key() + " " + id, 60)).append("</td></tr>");
        }
        sb.append("</table><br><center>").append(button(ctx.i18n().get(p, "arena.shop.back"), "arenashop", 100)).append("</center>");
        send(p, sb.toString());
    }

    private void buy(Player p, Category c, String idText) {
        final int id;
        try {
            id = Integer.parseInt(idText);
        } catch (NumberFormatException e) {
            main(p);
            return;
        }
        if ((c == null) || !c.items().contains(id)) {
            main(p);
            return;
        }
        final ItemTemplate t = ItemData.getInstance().getTemplate(id);
        if (t == null) {
            main(p);
            return;
        }
        final boolean stackHeld = !c.gear() && (p.getInventory().getItemByItemId(id) != null);
        if ((!stackHeld && !p.getInventory().validateCapacity(1)) || !p.getInventory().validateWeight((long) t.getWeight() * c.count())) {
            category(p, c, ctx.i18n().get(p, "arena.shop.full"));
            return;
        }
        final Item it = p.addItem(ItemProcessType.REWARD, id, c.count(), c.gear() ? ctx.config().getInt("GearEnchant") : 0, null, true);
        if (it == null) {
            category(p, c, ctx.i18n().get(p, "arena.shop.full"));
            return;
        }
        ctx.metrics().counter("shopItems").inc();
        ctx.log().debug("shop: " + p.getName() + " took " + id + " x" + c.count());
        category(p, c, ctx.i18n().get(p, "arena.shop.given", t.getName()));
    }
}
