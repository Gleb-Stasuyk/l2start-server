package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DefenseRaidersTest {
    @Test
    void classesAreTwoArchersTankAndDwarf() {
        assertEquals(4, DefenseRaiders.CLASSES.size());
        assertEquals(92, DefenseRaiders.CLASSES.get(0));
        assertEquals(102, DefenseRaiders.CLASSES.get(1));
        assertEquals(90, DefenseRaiders.CLASSES.get(2));
        assertEquals(117, DefenseRaiders.CLASSES.get(3));
        assertTrue(BotRules.TANKS.contains(90));
        assertTrue(Loadouts.archer(92));
        assertTrue(Loadouts.archer(102));
    }

    @Test
    void midCountIsHalfRoundedUp() {
        assertEquals(1, DefenseRaiders.midCount(0));
        assertEquals(1, DefenseRaiders.midCount(1));
        assertEquals(1, DefenseRaiders.midCount(2));
        assertEquals(2, DefenseRaiders.midCount(3));
        assertEquals(3, DefenseRaiders.midCount(5));
        assertEquals(5, DefenseRaiders.midCount(10));
    }

    @Test
    void spawnOnlyMidWaveThreeOnce() {
        assertFalse(DefenseRaiders.shouldSpawn(2, 10, 10, false));
        assertFalse(DefenseRaiders.shouldSpawn(3, 1, 10, false));
        assertTrue(DefenseRaiders.shouldSpawn(3, 5, 10, false));
        assertFalse(DefenseRaiders.shouldSpawn(3, 5, 10, true));
        assertFalse(DefenseRaiders.shouldSpawn(4, 5, 10, false));
        assertTrue(DefenseRaiders.shouldSpawn(3, 2, 3, false));
    }

    @Test
    void midWaveUsesEnteredCountNotLiving() {
        // Full party scales wave 3 toward the cap (40): mid at 20 entered.
        // Living mobs can stay far below that when the party kills faster than the spawn delay;
        // shouldSpawn must key off cumulative entries, not the living list size.
        assertEquals(20, DefenseRaiders.midCount(40));
        assertFalse(DefenseRaiders.shouldSpawn(3, 19, 40, false));
        assertTrue(DefenseRaiders.shouldSpawn(3, 20, 40, false));
    }

    @Test
    void levelClampedToDefenseBand() {
        assertEquals(20, DefenseRaiders.level(10));
        assertEquals(38, DefenseRaiders.level(38));
        assertEquals(80, DefenseRaiders.level(99));
    }
}
