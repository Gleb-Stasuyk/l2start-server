package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class DefenseRaidersTest {
    @Test
    void wave3IsTwoArchersTankAndDwarf() {
        assertEquals(List.of(92, 102, 90, 117), DefenseRaiders.WAVE3);
        assertEquals(DefenseRaiders.WAVE3, DefenseRaiders.CLASSES);
        assertEquals(DefenseRaiders.WAVE3, DefenseRaiders.classes(3));
        assertTrue(BotRules.TANKS.contains(90));
        assertTrue(Loadouts.archer(92));
        assertTrue(Loadouts.archer(102));
    }

    @Test
    void wave8IsFiveDwarves() {
        assertEquals(5, DefenseRaiders.WAVE8.size());
        assertEquals(DefenseRaiders.WAVE8, DefenseRaiders.classes(8));
        for (int id : DefenseRaiders.WAVE8) {
            assertTrue(id == 117 || id == 118, "dwarf 3rd class, got " + id);
        }
    }

    @Test
    void wave12IsSixArchers() {
        assertEquals(6, DefenseRaiders.WAVE12.size());
        assertEquals(DefenseRaiders.WAVE12, DefenseRaiders.classes(12));
        for (int id : DefenseRaiders.WAVE12) {
            assertTrue(Loadouts.archer(id), "archer, got " + id);
        }
    }

    @Test
    void wave18IsTwoOfEachRoleWithoutSummoners() {
        assertEquals(List.of(94, 103, 90, 91, 93, 108, 92, 102), DefenseRaiders.WAVE18);
        assertEquals(DefenseRaiders.WAVE18, DefenseRaiders.classes(18));
        assertEquals(2, DefenseRaiders.WAVE18.stream().filter(BotRules.DEFENSE_CASTERS::contains).count());
        assertEquals(2, DefenseRaiders.WAVE18.stream().filter(BotRules.TANKS::contains).count());
        assertEquals(2, DefenseRaiders.WAVE18.stream().filter(id -> id == 93 || id == 101 || id == 108).count());
        assertEquals(2, DefenseRaiders.WAVE18.stream().filter(Loadouts::archer).count());
        for (int id : DefenseRaiders.WAVE18) {
            assertFalse(BotRules.SUMMONERS.contains(id));
        }
    }

    @Test
    void packsOnlyOnWavesThreeEightTwelveEighteen() {
        assertTrue(DefenseRaiders.hasPack(3));
        assertTrue(DefenseRaiders.hasPack(8));
        assertTrue(DefenseRaiders.hasPack(12));
        assertTrue(DefenseRaiders.hasPack(18));
        assertFalse(DefenseRaiders.hasPack(1));
        assertFalse(DefenseRaiders.hasPack(7));
        assertFalse(DefenseRaiders.hasPack(19));
        assertTrue(DefenseRaiders.classes(7).isEmpty());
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
    void spawnOnlyMidPackWaveOnce() {
        assertFalse(DefenseRaiders.shouldSpawn(2, 10, 10, false));
        assertFalse(DefenseRaiders.shouldSpawn(3, 1, 10, false));
        assertTrue(DefenseRaiders.shouldSpawn(3, 5, 10, false));
        assertFalse(DefenseRaiders.shouldSpawn(3, 5, 10, true));
        assertFalse(DefenseRaiders.shouldSpawn(4, 5, 10, false));
        assertTrue(DefenseRaiders.shouldSpawn(3, 2, 3, false));
        assertTrue(DefenseRaiders.shouldSpawn(8, 5, 10, false));
        assertTrue(DefenseRaiders.shouldSpawn(12, 5, 10, false));
        assertTrue(DefenseRaiders.shouldSpawn(18, 5, 10, false));
        assertFalse(DefenseRaiders.shouldSpawn(8, 1, 10, false));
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

    @Test
    void bridgeRouteMatchesWaveMobAnchors() {
        assertEquals(86276, DefenseRaiders.SPAWN[0]);
        assertEquals(-19588, DefenseRaiders.SPAWN[1]);
        assertEquals(-1912, DefenseRaiders.SPAWN[2]);
        assertEquals(3, DefenseRaiders.BRIDGE.length);
        assertEquals(DefenseRaiders.SPAWN[0], DefenseRaiders.BRIDGE[0][0]);
        assertEquals(86228, DefenseRaiders.BRIDGE[1][0]);
        assertEquals(-19300, DefenseRaiders.BRIDGE[1][1]);
        assertEquals(85420, DefenseRaiders.BRIDGE[2][0]);
        assertEquals(-18294, DefenseRaiders.BRIDGE[2][1]);
        assertEquals(2, DefenseRaiders.BRIDGE_LAST);
    }

    @Test
    void onBridgeIsSpawnSideOfOuterGate() {
        assertTrue(DefenseRaiders.onBridge(DefenseRaiders.SPAWN[0], DefenseRaiders.SPAWN[1]));
        assertTrue(DefenseRaiders.onBridge(86228, -19300));
        // Past the outer-gate / bridge-exit anchor toward the yard — off the bridge.
        assertFalse(DefenseRaiders.onBridge(82800, -16000));
        assertFalse(DefenseRaiders.onBridge(80150, -15440));
    }

    @Test
    void nextBridgeAnchorAdvancesAlongRoute() {
        assertEquals(1, DefenseRaiders.nextBridgeAnchor(DefenseRaiders.SPAWN[0], DefenseRaiders.SPAWN[1], 1));
        // Standing on bridge entry → advance toward outer gate.
        assertEquals(2, DefenseRaiders.nextBridgeAnchor(86228, -19300, 1));
        // Standing on outer gate exit → past the last bridge index.
        assertEquals(3, DefenseRaiders.nextBridgeAnchor(85420, -18294, 2));
        // Far into the yard is off-bridge by onBridge(); nextBridgeAnchor alone still aims at exit.
        assertEquals(2, DefenseRaiders.nextBridgeAnchor(82800, -16000, 2));
        assertFalse(DefenseRaiders.onBridge(82800, -16000));
    }

    /**
     * Live bug: lateral pack spread at the outer-gate anchor leaves some raiders on the spawn side of
     * {@link DefenseRaiders#onBridge}, so approach must end on arrived index, not the half-plane alone.
     * Positions match {@code ArenaDefense.offsetAnchor} at BRIDGE_LAST with spreads ±36 / ±72.
     */
    @Test
    void approachDoneAtGateDespiteLateralSpreadOnSpawnSide() {
        // Exact last anchor: on the half-plane boundary (not onBridge) and arrived.
        assertFalse(DefenseRaiders.onBridge(85420, -18294));
        assertTrue(DefenseRaiders.approachDone(85420, -18294, DefenseRaiders.BRIDGE.length));
        assertEquals(DefenseRaiders.BRIDGE.length, DefenseRaiders.nextBridgeAnchor(85420, -18294, 2));

        // +36 / +72: still onBridge, but within 130 of the last anchor → approachDone.
        assertTrue(DefenseRaiders.onBridge(85396, -18319));
        assertEquals(DefenseRaiders.BRIDGE.length, DefenseRaiders.nextBridgeAnchor(85396, -18319, 2));
        assertTrue(DefenseRaiders.approachDone(85396, -18319, DefenseRaiders.BRIDGE.length));
        assertTrue(DefenseRaiders.onBridge(85371, -18345));
        assertEquals(DefenseRaiders.BRIDGE.length, DefenseRaiders.nextBridgeAnchor(85371, -18345, 2));
        assertTrue(DefenseRaiders.approachDone(85371, -18345, DefenseRaiders.BRIDGE.length));

        // −36 / −72: already past the half-plane.
        assertFalse(DefenseRaiders.onBridge(85444, -18269));
        assertTrue(DefenseRaiders.approachDone(85444, -18269, 2));
        assertFalse(DefenseRaiders.onBridge(85469, -18243));
        assertTrue(DefenseRaiders.approachDone(85469, -18243, 2));

        // Mid-bridge: still approaching.
        assertTrue(DefenseRaiders.onBridge(86228, -19300));
        assertFalse(DefenseRaiders.approachDone(86228, -19300, 1));
        assertFalse(DefenseRaiders.approachDone(86228, -19300, 2));
    }
}
