package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

class DominionMobsTest {
    private static final Path MOD = Path.of("").toAbsolutePath().resolve("modules/arena");

    @Test
    void heroLevelAveragesAndClamps() {
        assertEquals(20, DominionMobs.heroLevel(List.of(), 20));
        assertEquals(20, DominionMobs.heroLevel(null, 20));
        assertEquals(20, DominionMobs.heroLevel(List.of(20, 20, 20), 20));
        assertEquals(30, DominionMobs.heroLevel(List.of(20, 40), 20));
        assertEquals(80, DominionMobs.heroLevel(List.of(90, 100), 20));
        assertEquals(1, DominionMobs.heroLevel(List.of(0, -5), 1));
    }

    @Test
    void creepLevelTracksHeroesOneToOne() {
        assertEquals(20, DominionMobs.creepLevel(20));
        assertEquals(45, DominionMobs.creepLevel(45));
        assertEquals(80, DominionMobs.creepLevel(99));
    }

    @Test
    void statMulGrowsFromBaseLevel() {
        assertEquals(1.0, DominionMobs.statMul(20), 1e-9);
        assertEquals(1.0 + (0.07 * 20), DominionMobs.statMul(40), 1e-9);
        assertEquals(1.0 + (0.07 * 60), DominionMobs.statMul(80), 1e-9);
        assertTrue(DominionMobs.scaledHp(false, 40) > DominionMobs.MELEE_BASE_HP);
        assertTrue(DominionMobs.scaledPAtk(true, 60) > DominionMobs.RANGED_BASE_PATK);
    }

    @Test
    void flankTierFollowHeroLevelNotTimer() {
        assertEquals(0, DominionMobs.flankTier(20));
        assertEquals(0, DominionMobs.flankTier(29));
        assertEquals(1, DominionMobs.flankTier(30));
        assertEquals(2, DominionMobs.flankTier(40));
        assertEquals(3, DominionMobs.flankTier(52));
        assertEquals(4, DominionMobs.flankTier(64));
        assertEquals(4, DominionMobs.flankTier(80));
    }

    @Test
    void laneCreepExpGrowsWithLevel() {
        assertTrue(DominionMobs.laneCreepExp(40) > DominionMobs.laneCreepExp(20));
        assertTrue(DominionMobs.laneCreepExp(80) > DominionMobs.laneCreepExp(40));
        assertTrue(DominionMobs.laneCreepSp(20) >= 1);
        assertEquals(DominionMobs.laneCreepExp(20) / 20L, DominionMobs.laneCreepSp(20));
    }

    @Test
    void laneCreepAdenaScalesWithLevel() {
        assertEquals(300L, DominionMobs.laneCreepAdena(20));
        assertEquals(600L, DominionMobs.laneCreepAdena(40));
        assertEquals(1200L, DominionMobs.laneCreepAdena(80));
        assertTrue(DominionMobs.laneCreepAdena(40) > DominionMobs.laneCreepAdena(20));
        assertEquals(300L, DefenseProgress.reward(DominionMobs.laneCreepAdena(20), 1, 1));
        assertEquals(150L, DefenseProgress.reward(DominionMobs.laneCreepAdena(20), 1, 2));
    }

    @Test
    void creepVsCreepHpAtkRatioIsShortFight() {
        // ~76 * patk / pdef hits to kill; want well under the old ~80-hit trades.
        final double hits = (76.0 * DominionMobs.MELEE_BASE_PATK) / DominionMobs.MELEE_BASE_PDEF;
        final double toKill = DominionMobs.MELEE_BASE_HP / hits;
        assertTrue(toKill < 15.0, "melee creeps should die in under ~15 equal hits, was " + toKill);
    }

    @Test
    void bufferNpcAndBuffSecondsDeclared() throws Exception {
        final String npcs = Files.readString(MOD.resolve("data/npcs/95100-arena.xml"), StandardCharsets.UTF_8);
        assertTrue(npcs.contains("id=\"95127\""), "Dominion buffer NPC");
        assertTrue(npcs.contains("usingServerSideName=\"true\""));
        assertTrue(npcs.contains("name=\"Buffer\""));
        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"DominionBuffSeconds\": { \"type\": \"int\", \"default\": 3600,"));
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDominion.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("BUFFER_NPC_ID = 95127"));
        assertTrue(src.contains("DominionMobs.heroLevel"));
        assertTrue(src.contains("laneCreepExp"));
        assertTrue(src.contains("laneCreepAdena"));
        assertTrue(src.contains("livingOnSide(m, side, true)"), "EXP to opposing living heroes incl. bots");
    }

    @Test
    void laneCreepTemplatesAreBaseLevelNotForty() throws Exception {
        final String npcs = Files.readString(MOD.resolve("data/npcs/95100-arena.xml"), StandardCharsets.UTF_8);
        assertTrue(npcs.contains("id=\"95123\" level=\"20\""));
        assertTrue(npcs.contains("id=\"95124\" level=\"20\""));
        assertTrue(npcs.contains("id=\"95125\" level=\"20\""));
        assertTrue(npcs.contains("id=\"95126\" level=\"20\""));
        assertTrue(npcs.contains("hp=\"" + DominionMobs.MELEE_BASE_HP + "\""));
        assertTrue(npcs.contains("hp=\"" + DominionMobs.RANGED_BASE_HP + "\""));
    }
}
