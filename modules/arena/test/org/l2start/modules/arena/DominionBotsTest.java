package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

class DominionBotsTest {
    @Test
    void supportCoreOrderAndNoSummonersInDpsPool() {
        assertEquals(97, DominionBots.SUPPORT_CORE[0]);
        assertEquals(107, DominionBots.SUPPORT_CORE[1]);
        assertEquals(100, DominionBots.SUPPORT_CORE[2]);
        assertEquals(98, DominionBots.SUPPORT_CORE[3]);
        final Set<Integer> arena = new HashSet<>(Loadouts.classes());
        arena.add(96);
        arena.add(104);
        arena.add(111);
        final List<Integer> dps = DominionBots.dpsPool(arena);
        assertFalse(dps.contains(96));
        assertFalse(dps.contains(104));
        assertFalse(dps.contains(111));
        assertFalse(dps.contains(97));
        assertFalse(dps.contains(107));
        assertTrue(DominionBots.isSummoner(96));
        assertTrue(DominionBots.isSupport(100));
    }

    @Test
    void lineupFillsSupportsFirstThenDps() {
        final List<Integer> dps = List.of(88, 89, 92);
        final List<Integer> three = DominionBots.lineup(3, dps, new Random(1));
        assertEquals(List.of(97, 107, 100), three);
        final List<Integer> nine = DominionBots.lineup(9, dps, new Random(2));
        assertEquals(97, nine.get(0));
        assertEquals(107, nine.get(1));
        assertEquals(100, nine.get(2));
        assertEquals(98, nine.get(3));
        assertEquals(9, nine.size());
        for (int id : nine) {
            assertFalse(DominionBots.isSummoner(id));
        }
        for (int i = 4; i < 9; i++) {
            assertTrue(dps.contains(nine.get(i)));
        }
    }

    @Test
    void ordersMapToLaneObjectives() {
        assertEquals(DominionBots.Objective.PUSH_LANE, DominionBots.fromOrder(DominionBots.Order.PUSH, DominionRules.Side.BLUE, false));
        assertEquals(DominionBots.Objective.DEFEND_BASE, DominionBots.fromOrder(DominionBots.Order.DEFEND, DominionRules.Side.RED, false));
        assertEquals(DominionBots.Objective.FARM_NORTH, DominionBots.fromOrder(DominionBots.Order.FARM, DominionRules.Side.BLUE, false));
        assertEquals(DominionBots.Objective.FOLLOW, DominionBots.fromOrder(DominionBots.Order.FOLLOW, DominionRules.Side.RED, false));
        assertEquals(DominionBots.Objective.MINI_RB, DominionBots.fromOrder(DominionBots.Order.AUTO, DominionRules.Side.BLUE, true));
        assertEquals(DominionBots.Objective.PUSH_LANE, DominionBots.fromOrder(DominionBots.Order.AUTO, DominionRules.Side.BLUE, false));
    }

    @Test
    void enemyAutoContestsRbThenFarmsWhenBehindThenPushes() {
        assertEquals(DominionBots.Objective.MINI_RB, DominionBots.enemyAuto(50, 50, true, DominionRules.Side.BLUE));
        assertEquals(DominionBots.Objective.FARM_NORTH, DominionBots.enemyAuto(20, 80, false, DominionRules.Side.BLUE));
        assertEquals(DominionBots.Objective.FARM_SOUTH, DominionBots.enemyAuto(10, 90, false, DominionRules.Side.RED));
        assertEquals(DominionBots.Objective.PUSH_LANE, DominionBots.enemyAuto(70, 70, false, DominionRules.Side.RED));
    }

    @Test
    void mobTierFollowMatchProgress() {
        assertEquals(0, DominionBots.mobTier(0, 1500));
        assertEquals(1, DominionBots.mobTier(300_000, 1500));
        assertEquals(2, DominionBots.mobTier(700_000, 1500));
        assertEquals(4, DominionBots.mobTier(1_400_000, 1500));
    }
}
