package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

class CampaignRulesTest {
    private static final Path MOD = Path.of("modules/arena");

    @Test
    void allFiveChaptersHaveVerifiedBoundsAndExistingArenaGeodata() {
        assertEquals(5, CampaignRules.Chapter.values().length);
        final Set<String> arenaGeo = Set.of("16_12", "18_10", "18_24", "22_17", "22_22", "24_18", "24_19", "25_15");
        for (int i = 1; i <= 5; i++) {
            final CampaignRules.Chapter c = CampaignRules.Chapter.of(i);
            assertNotNull(c);
            assertTrue(arenaGeo.contains(c.geoRegion), "unexpected geodata region: " + c.geoRegion);
            assertTrue(c.bounds.contains(c.start.x(), c.start.y(), c.start.z()), "start outside bounds for " + c);
        }
        assertNull(CampaignRules.Chapter.of(0));
        assertNull(CampaignRules.Chapter.of(6));

        // Chapter 1 objectives
        final CampaignRules.Box b1 = CampaignRules.Chapter.BANDIT_LAIR.bounds;
        assertTrue(b1.contains(CampaignRules.CH1_OUTER_PACK.x(), CampaignRules.CH1_OUTER_PACK.y(), CampaignRules.CH1_OUTER_PACK.z()));
        assertTrue(b1.contains(CampaignRules.CH1_YARD_PACK.x(), CampaignRules.CH1_YARD_PACK.y(), CampaignRules.CH1_YARD_PACK.z()));
        assertTrue(b1.contains(CampaignRules.CH1_BOSS.x(), CampaignRules.CH1_BOSS.y(), CampaignRules.CH1_BOSS.z()));
        for (CampaignRules.Pos p : CampaignRules.CH1_PRISONERS) {
            assertTrue(b1.contains(p.x(), p.y(), p.z()), "Ch1 prisoner outside bounds");
        }

        // Chapter 2 altars & boss
        final CampaignRules.Box b2 = CampaignRules.Chapter.CATACOMBS.bounds;
        for (CampaignRules.Pos p : CampaignRules.CH2_ALTARS) {
            assertTrue(b2.contains(p.x(), p.y(), p.z()), "Ch2 altar outside bounds");
        }
        assertTrue(b2.contains(CampaignRules.CH2_BOSS.x(), CampaignRules.CH2_BOSS.y(), CampaignRules.CH2_BOSS.z()));

        // Chapter 3 caravan waypoints
        final CampaignRules.Box b3 = CampaignRules.Chapter.CARAVAN.bounds;
        for (CampaignRules.Pos p : CampaignRules.CH3_WAYPOINTS) {
            assertTrue(b3.contains(p.x(), p.y(), p.z()), "Ch3 waypoint outside bounds");
        }

        // Chapter 4 assault points
        final CampaignRules.Box b4 = CampaignRules.Chapter.ASSAULT.bounds;
        assertTrue(b4.contains(CampaignRules.CH4_OUTER_GARRISON.x(), CampaignRules.CH4_OUTER_GARRISON.y(), CampaignRules.CH4_OUTER_GARRISON.z()));
        assertTrue(b4.contains(CampaignRules.CH4_YARD_GARRISON.x(), CampaignRules.CH4_YARD_GARRISON.y(), CampaignRules.CH4_YARD_GARRISON.z()));
        assertTrue(b4.contains(CampaignRules.CH4_SANCTUM.x(), CampaignRules.CH4_SANCTUM.y(), CampaignRules.CH4_SANCTUM.z()));

        // Chapter 5 boss, pillars & champions
        final CampaignRules.Box b5 = CampaignRules.Chapter.LAST_SEAL.bounds;
        assertTrue(b5.contains(CampaignRules.CH5_BOSS.x(), CampaignRules.CH5_BOSS.y(), CampaignRules.CH5_BOSS.z()));
        for (CampaignRules.Pos p : CampaignRules.CH5_PILLARS) {
            assertTrue(b5.contains(p.x(), p.y(), p.z()), "Ch5 pillar outside bounds");
        }
        for (CampaignRules.Pos p : CampaignRules.CH5_CHAMPIONS) {
            assertTrue(b5.contains(p.x(), p.y(), p.z()), "Ch5 champion spawn outside bounds");
        }
    }

    @Test
    void startValidationCoversAllFailureModesAndValidLaunch() {
        final List<CampaignRules.Candidate> ok = List.of(new CampaignRules.Candidate("Hero", true, false, false));
        assertEquals(CampaignRules.Verdict.OFF, CampaignRules.canStart(false, 1, true, 1, ok));
        assertEquals(CampaignRules.Verdict.BAD_CHAPTER, CampaignRules.canStart(true, 9, true, 5, ok));
        assertEquals(CampaignRules.Verdict.NOT_LEADER, CampaignRules.canStart(true, 1, false, 1, ok));
        assertEquals(CampaignRules.Verdict.LOCKED, CampaignRules.canStart(true, 3, true, 2, ok));
        assertEquals(CampaignRules.Verdict.BUSY, CampaignRules.canStart(true, 1, true, 1, List.of(new CampaignRules.Candidate("A", true, true, false))));
        assertEquals(CampaignRules.Verdict.NOT_LOBBY, CampaignRules.canStart(true, 1, true, 1, List.of(new CampaignRules.Candidate("A", false, false, false))));
        assertEquals(CampaignRules.Verdict.SUBCLASS, CampaignRules.canStart(true, 1, true, 1, List.of(new CampaignRules.Candidate("A", true, false, true))));
        assertEquals(CampaignRules.Verdict.OK, CampaignRules.canStart(true, 1, true, 1, ok));
        assertEquals(CampaignRules.Verdict.OK, CampaignRules.canStart(true, 3, true, 5, ok));
    }

    @Test
    void scalingGrowsWithGroupSizeAndStaysBounded() {
        assertTrue(CampaignRules.mobCount(4, 1) < CampaignRules.mobCount(4, 5));
        assertTrue(CampaignRules.mobCount(4, 5) <= CampaignRules.mobCount(4, 9));
        assertTrue(CampaignRules.hpMultiplier(1, false) < 1.0);
        assertTrue(CampaignRules.hpMultiplier(1, true) < CampaignRules.hpMultiplier(5, true));
        assertTrue(CampaignRules.gateHp(1, false) < CampaignRules.gateHp(5, false));
        assertTrue(CampaignRules.gateHp(5, false) < CampaignRules.gateHp(5, true));

        assertEquals(20, CampaignRules.mobLevel(CampaignRules.Chapter.BANDIT_LAIR, 20, false));
        assertEquals(22, CampaignRules.mobLevel(CampaignRules.Chapter.BANDIT_LAIR, 20, true));
        assertEquals(80, CampaignRules.mobLevel(CampaignRules.Chapter.LAST_SEAL, 80, true));
    }

    @Test
    void botsPrioritizeSupportCoreAndNeverIncludeSummoners() {
        final List<Integer> pool = List.of(88, 90, 92, 94, 96, 97, 98, 100, 104, 107, 111, 114);
        final List<Integer> allies = CampaignRules.alliedBots(8, pool, new Random(42));
        assertEquals(8, allies.size());
        assertEquals(97, allies.get(0));  // Cardinal
        assertEquals(107, allies.get(1)); // Spectral Dancer
        assertEquals(100, allies.get(2)); // Sword Muse
        assertEquals(98, allies.get(3));  // Hierophant
        for (int cls : allies) {
            assertFalse(CampaignRules.isSummoner(cls), "summoner found in allied bots: " + cls);
        }
        for (int stage = 1; stage <= 3; stage++) {
            for (int cls : CampaignRules.enemyBots(CampaignRules.Chapter.ASSAULT, stage, 9)) {
                assertFalse(CampaignRules.isSummoner(cls), "summoner found in Ch4 enemy bots: " + cls);
            }
        }
        for (int cls : CampaignRules.enemyBots(CampaignRules.Chapter.LAST_SEAL, 3, 9)) {
            assertFalse(CampaignRules.isSummoner(cls), "summoner found in Ch5 enemy bots: " + cls);
        }
    }

    @Test
    void catchUpAndBossPhasesWorkAsDesigned() {
        assertTrue(CampaignRules.catchUpNeeded(false, 80, CampaignRules.Chapter.CARAVAN));
        assertTrue(CampaignRules.catchUpNeeded(true, 35, CampaignRules.Chapter.CARAVAN));
        assertFalse(CampaignRules.catchUpNeeded(true, 55, CampaignRules.Chapter.CARAVAN));

        assertEquals(1, CampaignRules.bossPhase(100));
        assertEquals(1, CampaignRules.bossPhase(76));
        assertEquals(2, CampaignRules.bossPhase(75));
        assertEquals(2, CampaignRules.bossPhase(51));
        assertEquals(3, CampaignRules.bossPhase(50));
        assertEquals(3, CampaignRules.bossPhase(26));
        assertEquals(4, CampaignRules.bossPhase(25));
        assertEquals(4, CampaignRules.bossPhase(1));
    }

    @Test
    void dataXmlSqlAndConfigAreCompleteAndFreeOfCollisions() throws Exception {
        final String npcs = Files.readString(MOD.resolve("data/npcs/95100-arena.xml"), StandardCharsets.UTF_8);
        for (int id = 95130; id <= 95145; id++) {
            assertTrue(npcs.contains("id=\"" + id + "\""), "missing campaign NPC " + id);
        }
        assertFalse(npcs.contains("id=\"95127\""), "must not collide with PR #69 Dominion buffer NPC 95127");

        final String spawns = Files.readString(MOD.resolve("data/spawns/arena.xml"), StandardCharsets.UTF_8);
        assertTrue(spawns.contains("id=\"95130\""), "Keeper of the Seals must be spawned in Giran");

        final String sql = Files.readString(MOD.resolve("sql/V011__campaign.sql"), StandardCharsets.UTF_8);
        assertTrue(sql.contains("mod_arena_campaign_stash"));
        assertTrue(sql.contains("mod_arena_campaign_progress"));

        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"CampaignEnabled\""));
        assertTrue(json.contains("\"CampaignPartySize\""));
        assertTrue(json.contains("\"CampaignBots\""));
    }
}
