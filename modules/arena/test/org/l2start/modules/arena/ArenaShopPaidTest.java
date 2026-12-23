package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** Defense: the standard Mobius GM shop, paid with run adena (reference price x DefenseGmShopRate %). */
class ArenaShopPaidTest {
    @Test
    void paidPriceIsReferenceTimesRate() {
        assertEquals(2_440_000, ArenaShop.paidPrice(48_800_000, 5));
        assertEquals(104_500, ArenaShop.paidPrice(2_090_000, 5));
        assertEquals(48_800_000, ArenaShop.paidPrice(48_800_000, 100));
        assertEquals(1, ArenaShop.paidPrice(10, 5));
        assertEquals(488_000_000, ArenaShop.paidPrice(48_800_000, 1000));
        assertEquals(Integer.MAX_VALUE, ArenaShop.paidPrice(Integer.MAX_VALUE, 200));
    }

    @Test
    void crystalScrollsCostExactlyTwiceBlessed() throws Exception {
        // Blessed Interlude reference prices (ItemData) → Crystal synthetic ref = 2×.
        assertEquals(6_000_000L, ArenaShop.crystalScrollReference(953)); // C weapon
        assertEquals(700_000L, ArenaShop.crystalScrollReference(954)); // C armor
        assertEquals(14_000_000L, ArenaShop.crystalScrollReference(949)); // B weapon
        assertEquals(1_500_000L, ArenaShop.crystalScrollReference(950)); // B armor
        assertEquals(30_000_000L, ArenaShop.crystalScrollReference(731)); // A weapon
        assertEquals(3_600_000L, ArenaShop.crystalScrollReference(732)); // A armor
        assertEquals(60_000_000L, ArenaShop.crystalScrollReference(961)); // S weapon
        assertEquals(9_000_000L, ArenaShop.crystalScrollReference(962)); // S armor
        assertEquals(0L, ArenaShop.crystalScrollReference(6573), "Blessed scrolls keep their own ItemData price");
        // Defense paid price at default 5%: Crystal = paidPrice(2 × BlessedRef, 5).
        assertEquals(ArenaShop.paidPrice(6_000_000, 5), ArenaShop.paidPrice(ArenaShop.crystalScrollReference(953), 5));
        assertEquals(300_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(953), 5));
        assertEquals(35_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(954), 5));
        assertEquals(700_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(949), 5));
        assertEquals(75_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(950), 5));
        assertEquals(1_500_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(731), 5));
        assertEquals(180_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(732), 5));
        assertEquals(3_000_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(961), 5));
        assertEquals(450_000, ArenaShop.paidPrice(ArenaShop.crystalScrollReference(962), 5));
        for (var e : ArenaShop.CRYSTAL_TO_BLESSED.entrySet()) {
            assertEquals(e.getValue().intValue(), ArenaShop.CRYSTAL_TO_BLESSED.get(e.getKey()));
            assertTrue(ArenaShop.CRYSTAL_SCROLL_REF.containsKey(e.getKey()));
        }
        final String enchant = Files.readString(Path.of("core/dist/game/data/EnchantItemData.xml"), StandardCharsets.UTF_8);
        for (int id : new int[] { 953, 954, 949, 950, 731, 732, 961, 962 }) {
            assertTrue(enchant.contains("<enchant id=\"" + id + "\"") && enchant.contains("id=\"" + id + "\" targetGrade=")
                    && enchant.lines().anyMatch(l -> l.contains("id=\"" + id + "\"") && l.contains("bonusRate=\"100\"")),
                "Crystal scroll " + id + " must stay 100% in EnchantItemData");
        }
        final String buylist = Files.readString(Path.of("core/dist/game/data/buylists/0009931.xml"), StandardCharsets.UTF_8);
        for (int id : new int[] { 953, 954, 949, 950, 731, 732, 961, 962 }) {
            assertTrue(buylist.contains("id=\"" + id + "\""), "GM enchant list 9931 must list Crystal " + id);
        }
    }

    @Test
    void defensePagesUseTheirOwnBypass() {
        final String html = "<a action=\"bypass admin_html gmstore/gear/armor.htm\">A</a><a action=\"bypass admin_buy 9001\">B</a><a action=\"bypass admin_admin\">M</a>";
        final String paid = ArenaShop.rewrite(html, ArenaShop.PAID);
        assertTrue(paid.contains("defenseshop html gmstore/gear/armor.htm"));
        assertTrue(paid.contains("defenseshop buy 9001"));
        assertFalse(paid.contains("admin_"));
        assertFalse(paid.contains("arenashop"));
        assertTrue(ArenaShop.rewrite(html).contains("arenashop buy 9001"));
    }

    @Test
    void defenseRootExcludesForbiddenSections() {
        final String root = ArenaShop.defenseRootHtml();
        for (String ok : new String[] { "Weapons", "Armor", "Jewels", "Consumables", "Scrolls" }) {
            assertTrue(root.contains(ok), ok);
        }
        for (String bad : new String[] { "Elemental", "Life Stones", "Books", "Currency", "Event Items", "Pets", "Fishing", "Quest", "Craft", "Hair", "Castles", "9902", "9903", "9916" }) {
            assertFalse(root.contains(bad), bad);
        }
        assertTrue(ArenaShop.isDefensePage("gmstore/gear/weapons/b.htm"));
        assertFalse(ArenaShop.isDefensePage("gmstore/gear/weapons/d.htm"));
        assertFalse(ArenaShop.isDefensePage("gmstore/gear/weapons/ng.htm"));
        assertFalse(ArenaShop.DEFENSE_LISTS.contains(9951));
        assertFalse(ArenaShop.DEFENSE_LISTS.contains(9952));
        assertTrue(ArenaShop.DEFENSE_LISTS.contains(95140));
        assertTrue(ArenaShop.DEFENSE_LISTS.contains(95150));
        assertTrue(ArenaShop.DEFENSE_LISTS.contains(95160));
        assertTrue(ArenaShop.isDefensePage("gmstore/consumables.htm"));
        assertTrue(ArenaShop.isDefensePage("gmstore/scrolls.htm"));
        for (String badPage : new String[] { "gmstore/hair.htm", "gmstore/castles.htm", "gmstore/craft.htm", "gmstore/pets.htm", "gmstore/fishing.htm", "gmstore/quest.htm", "gmstore/events.htm", "gmstore/books.htm" }) {
            assertFalse(ArenaShop.isDefensePage(badPage), badPage);
        }
    }
}
