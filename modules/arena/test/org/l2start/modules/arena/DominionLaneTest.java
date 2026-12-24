package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DominionLaneTest {
    @Test
    void waveSizeAddsMeleeAndRanged() {
        assertEquals(4, DominionLane.waveSize(3, 1));
        assertEquals(0, DominionLane.waveSize(0, 0));
        assertEquals(2, DominionLane.waveSize(-1, 2));
    }

    @Test
    void canSpawnRespectsAliveCap() {
        assertTrue(DominionLane.canSpawn(0, 12, 4));
        assertTrue(DominionLane.canSpawn(8, 12, 4));
        assertFalse(DominionLane.canSpawn(9, 12, 4));
        assertFalse(DominionLane.canSpawn(0, 12, 0));
        assertTrue(DominionLane.canSpawn(100, 0, 4));
    }

    @Test
    void marchIndexAdvancesAlongAnchors() {
        final int[][] a = {
            { 0, 0 },
            { 100, 0 },
            { 200, 0 },
            { 300, 0 }
        };
        assertEquals(0, DominionLane.marchIndex(a, 0, -50, 0, 40));
        assertEquals(1, DominionLane.marchIndex(a, 0, 5, 0, 40));
        assertEquals(2, DominionLane.marchIndex(a, 1, 100, 0, 40));
        assertEquals(3, DominionLane.marchIndex(a, 2, 200, 0, 40));
        assertEquals(3, DominionLane.marchIndex(a, 3, 300, 0, 40));
    }

    @Test
    void decideAncientDestroyAndTimerFallback() {
        assertEquals(DominionRules.Winner.BLUE, DominionLane.decide(false, true, 100, 0, false));
        assertEquals(DominionRules.Winner.RED, DominionLane.decide(true, false, 0, 100, false));
        assertEquals(DominionRules.Winner.DRAW, DominionLane.decide(true, true, 0, 0, false));
        assertEquals(DominionRules.Winner.NONE, DominionLane.decide(false, false, 80, 80, false));
        assertEquals(DominionRules.Winner.BLUE, DominionLane.decide(false, false, 90, 40, true));
        assertEquals(DominionRules.Winner.RED, DominionLane.decide(false, false, 10, 70, true));
        assertEquals(DominionRules.Winner.DRAW, DominionLane.decide(false, false, 50, 50, true));
    }

    @Test
    void hpPercentClamps() {
        assertEquals(0, DominionLane.hpPercent(0, 100));
        assertEquals(0, DominionLane.hpPercent(10, 0));
        assertEquals(50, DominionLane.hpPercent(50, 100));
        assertEquals(100, DominionLane.hpPercent(100, 100));
    }
}
