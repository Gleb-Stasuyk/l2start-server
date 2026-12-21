package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class ArenaRulesTest {
    @Test
    void parsesLobbyPoint() {
        assertEquals(new ArenaRules.Point(83400, 147700, -3404, 16384), ArenaRules.parsePoint("83400,147700,-3404,16384"));
        assertEquals(new ArenaRules.Point(1, -2, 3, 0), ArenaRules.parsePoint(" 1 , -2 ,3 "));
        for (String bad : new String[] { null, "", "1,2", "1,2,3,4,5", "a,b,c", "1,2,3,70000", "1,2,3,-1" }) {
            assertThrows(IllegalArgumentException.class, () -> ArenaRules.parsePoint(bad), String.valueOf(bad));
        }
    }

    @Test
    void cleansZoneNames() {
        assertEquals(List.of("colosseum_peace1", "colosseum_battle1"), ArenaRules.zoneNames(Arrays.asList(" colosseum_peace1", "", null, "COLOSSEUM_PEACE1", "colosseum_battle1 ")));
        assertTrue(ArenaRules.zoneNames(null).isEmpty());
    }

    @Test
    void decidesReturnToLobby() {
        assertEquals(ArenaRules.Action.RETURN_TO_LOBBY, ArenaRules.decide(true, false, true, false));
        assertEquals(ArenaRules.Action.STAY, ArenaRules.decide(true, false, true, true));
        assertEquals(ArenaRules.Action.STAY, ArenaRules.decide(false, false, true, false));
        assertEquals(ArenaRules.Action.STAY, ArenaRules.decide(true, true, true, false));
        assertEquals(ArenaRules.Action.RETURN_TO_LOBBY, ArenaRules.decide(true, true, false, false));
    }

    @Test
    void fallbackAreaIsARadiusAroundTheLobby() {
        final ArenaRules.Point lobby = new ArenaRules.Point(0, 0, 0, 0);
        assertTrue(ArenaRules.insideFallback(lobby, 1500, 1500, 0));
        assertFalse(ArenaRules.insideFallback(lobby, 1500, 1100, 1100));
    }
}
