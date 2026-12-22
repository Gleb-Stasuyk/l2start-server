package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Stage 3: the kill split, the D-grade kit, and the snapshot that leaves the run unchanged. */
class DefenseProgressTest {
    @Test
    void rewardSplitsInIntegersAcrossTheLiving() {
        assertEquals(0, DefenseProgress.reward(1000, 1, 0));
        assertEquals(0, DefenseProgress.reward(9, 1, 10));
        assertEquals(3498L * 800 / 3, DefenseProgress.reward(3498, 800, 3));
        assertEquals(1000, DefenseProgress.reward(1000, 1, 1));
    }

    @Test
    void wavePercentAndEffectiveRate() {
        final int[] pcts = { 100, 100, 100, 100, 110, 130, 150, 170, 200, 230, 270, 310, 350, 400, 470, 525, 625, 700, 825, 925 };
        assertEquals(100, DefenseProgress.wavePercent(1, pcts));
        assertEquals(100, DefenseProgress.wavePercent(4, pcts));
        assertEquals(110, DefenseProgress.wavePercent(5, pcts));
        assertEquals(925, DefenseProgress.wavePercent(20, pcts));
        assertEquals(100, DefenseProgress.wavePercent(21, pcts));
        assertEquals(100, DefenseProgress.wavePercent(1));
        assertEquals(100, DefenseProgress.wavePercent(3, 100, 0, -5));
        assertEquals(800, DefenseProgress.effectiveRate(800, 100));
        assertEquals(880, DefenseProgress.effectiveRate(800, 110));
        assertEquals(7400, DefenseProgress.effectiveRate(800, 925));
        assertEquals(0, DefenseProgress.effectiveRate(800, 0));
        assertEquals(0, DefenseProgress.effectiveRate(0, 100));
    }

    @Test
    void tiersFollowTheWaveMarks() {
        final int[] from = { 1, 2, 4, 7 };
        assertEquals(0, DefenseProgress.tier(1, from));
        assertEquals(1, DefenseProgress.tier(3, from));
        assertEquals(2, DefenseProgress.tier(6, from));
        assertEquals(3, DefenseProgress.tier(12, from));
        final int[] twenty = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20 };
        assertEquals(0, DefenseProgress.tier(1, twenty));
        assertEquals(3, DefenseProgress.tier(4, twenty));
        assertEquals(19, DefenseProgress.tier(20, twenty));
    }

    @Test
    void kitMatchesTheRootClass() {
        assertTrue(DefenseProgress.kit(0).contains(123));
        assertTrue(DefenseProgress.kit(0).contains(58));
        assertTrue(DefenseProgress.kit(18).contains(394));
        assertFalse(DefenseProgress.kit(18).contains(58));
        assertTrue(DefenseProgress.kit(10).contains(178));
        assertTrue(DefenseProgress.kit(49).contains(436));
        assertTrue(DefenseProgress.mage(25));
        assertFalse(DefenseProgress.mage(44));
    }

    @Test
    void leaveRestoresTheLobbySnapshot() {
        final DefenseProgress.Snap lobby = new DefenseProgress.Snap(80, 88, 88, 4_200_000_000L, 50_000, 123_456, 2);
        final DefenseProgress.Snap run = DefenseProgress.enter(lobby, 20, 0, 835_854, 50_000);
        assertEquals(20, run.level());
        assertEquals(0, run.classId());
        assertEquals(0, run.sp());
        assertEquals(50_000, run.adena());
        assertEquals(0, run.deathPenalty());
        assertEquals(lobby, new DefenseProgress.Snap(lobby.level(), lobby.classId(), lobby.baseClass(), lobby.exp(), lobby.sp(), lobby.adena(), lobby.deathPenalty()));
    }
}
