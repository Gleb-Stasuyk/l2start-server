package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Stage 5: gate levels, the guard cap, and the commandant refusing outside a pause. */
class DefenseCommandTest {
    private static final int[] HP = { 150, 200, 300, 450, 700 };
    private static final int[] DEF = { 120, 150, 190, 240, 300 };

    @Test
    void gateLevelRaisesHpAndDefenceThenStops() {
        assertEquals(316500, DefenseCommand.gateHp(316500, 0, HP));
        assertEquals(316500 * 150 / 100, DefenseCommand.gateHp(316500, 1, HP));
        assertEquals(316500 * 700 / 100, DefenseCommand.gateHp(316500, 5, HP));
        assertEquals(1, DefenseCommand.nextLevel(0));
        assertEquals(5, DefenseCommand.nextLevel(4));
        assertEquals(-1, DefenseCommand.nextLevel(5));
        assertEquals(1.0, DefenseCommand.gateDef(0, DEF));
        assertEquals(1.5, DefenseCommand.gateDef(2, DEF));
        assertEquals(3.0, DefenseCommand.gateDef(5, DEF));
    }

    @Test
    void onlyFourGuardsAndOnlyDuringAPause() {
        assertTrue(DefenseCommand.canHire(0, 4));
        assertTrue(DefenseCommand.canHire(3, 4));
        assertFalse(DefenseCommand.canHire(4, 4));
        assertFalse(DefenseCommand.canHire(5, 4));
        assertTrue(DefenseCommand.open(false, true));
        assertFalse(DefenseCommand.open(true, true));
        assertFalse(DefenseCommand.open(false, false));
        assertEquals(95110, DefenseCommand.guardId(0, DefenseCommand.TANK));
        assertEquals(95121, DefenseCommand.guardId(2, DefenseCommand.HEALER));
        assertTrue(DefenseCommand.guard(95115));
        assertFalse(DefenseCommand.guard(95108));
        assertEquals(DefenseCommand.ARCHER, DefenseCommand.roleOf(95115));
        assertEquals(1, DefenseCommand.tierOf(95115));
    }
}
