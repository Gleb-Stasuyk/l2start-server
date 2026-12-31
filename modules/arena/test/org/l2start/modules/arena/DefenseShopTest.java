package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Stage 4: shop prices and the potion rule. Class steps stay on the player's own race. */
class DefenseShopTest {
    private static final DefenseShop.Prices PRICES = new DefenseShop.Prices(
            new int[] { 5_000, 40_000, 200_000, 800_000, 2_500_000 },
            new int[] { 15_000, 120_000, 600_000, 2_000_000, 6_000_000 },
            new int[] { 8_000, 50_000, 250_000, 1_000_000, 3_000_000 },
            new int[] { 2_000, 5_000, 12_000, 25_000, 50_000 },
            new int[] { 150, 400, 800, 200, 500 },
            new int[] { 5_000, 20_000, 80_000, 300_000, 1_000_000 },
            new int[] { 2_000, 8_000, 30_000, 120_000, 400_000 },
            3);

    @Test
    void pricesFollowGradeAndScrollKind() {
        assertEquals(5_000, DefenseShop.price(58, PRICES));
        assertEquals(6_000_000, DefenseShop.price(6582, PRICES));
        assertEquals(3_000_000, DefenseShop.price(858, PRICES));
        assertEquals(2_000, DefenseShop.price(1463, PRICES));
        assertEquals(50_000, DefenseShop.price(1467, PRICES));
        assertEquals(400, DefenseShop.price(1539, PRICES));
        assertEquals(5_000, DefenseShop.price(955, PRICES));
        assertEquals(2_000, DefenseShop.price(956, PRICES));
        assertEquals(15_000, DefenseShop.price(6575, PRICES));
        assertEquals(1_200_000, DefenseShop.price(6578, PRICES));
        assertEquals(0, DefenseShop.price(999999, PRICES));
        assertEquals(0, DefenseShop.price(8627, PRICES));
    }

    @Test
    void potionsOnlyInsideARunAndElixirsNever() {
        assertTrue(DefenseShop.allowConsumable(true, false, true, false));
        assertTrue(DefenseShop.allowConsumable(false, true, true, false));
        assertFalse(DefenseShop.allowConsumable(false, false, true, false));
        assertFalse(DefenseShop.allowConsumable(false, true, false, true));
        assertTrue(DefenseShop.allowConsumable(true, false, false, true));
        assertTrue(DefenseShop.allowConsumable(false, false, false, false));
    }

    @Test
    void classChangeIsTheNextStepOfTheSameRace() {
        assertEquals(java.util.List.of(1, 4, 7), DefenseShop.offered(0, 20));
        assertTrue(DefenseShop.offered(0, 19).isEmpty());
        assertEquals(java.util.List.of(88), DefenseShop.offered(2, 76));
        assertTrue(DefenseShop.offered(2, 75).isEmpty());
        assertFalse(DefenseShop.offered(0, 80).contains(19));
        assertEquals(java.util.List.of(54, 56), DefenseShop.offered(53, 20));
        assertEquals("Дуэлист", DefenseShop.className(88));
        assertEquals(1, DefenseShop.stepToward(0, 88, 20));
        assertEquals(0, DefenseShop.stepToward(0, 88, 19));
        assertEquals(2, DefenseShop.stepToward(1, 88, 40));
        assertEquals(88, DefenseShop.stepToward(2, 88, 76));
        assertEquals(15, DefenseShop.stepToward(10, 97, 20));
        assertEquals(16, DefenseShop.stepToward(15, 97, 40));
        assertEquals(97, DefenseShop.stepToward(16, 97, 76));
        assertEquals(0, DefenseShop.stepToward(88, 88, 80));
        assertEquals(97, DefenseShop.thirdClassGoal(97));
        assertEquals(97, DefenseShop.thirdClassGoal(16)); // Bishop → Cardinal
        assertEquals(0, DefenseShop.thirdClassGoal(10)); // Human Mystic still branches
        assertEquals(0, DefenseShop.thirdClassGoal(15)); // Cleric → Bishop or Prophet
        assertTrue(DefenseShop.isThird(97));
        assertFalse(DefenseShop.isThird(16));
    }
}
