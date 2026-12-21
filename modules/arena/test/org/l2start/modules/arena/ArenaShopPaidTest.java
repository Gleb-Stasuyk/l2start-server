package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
