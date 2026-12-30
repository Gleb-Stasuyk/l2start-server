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
        final org.w3c.dom.NodeList definitions = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .newDocumentBuilder().parse(MOD.resolve("data/npcs/95100-arena.xml").toFile()).getElementsByTagName("npc");
        final java.util.Map<String, String> names = new java.util.HashMap<>();
        for (int i = 0; i < definitions.getLength(); i++) {
            final org.w3c.dom.Element npc = (org.w3c.dom.Element) definitions.item(i);
            final String id = npc.getAttribute("id");
            assertFalse(names.containsKey(id), "duplicate arena NPC " + id);
            names.put(id, npc.getAttribute("name"));
        }
        assertEquals("Buffer", names.get(String.valueOf(ArenaDominion.BUFFER_NPC_ID)), "NPC 95127 must remain the Dominion buffer");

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

    @Test
    void weaponStyleEquipsDualsForBdSwsBowsForArchersAndDaggersForDaggers() {
        assertEquals(CampaignRules.WeaponStyle.DUAL, CampaignRules.weaponStyle(107, false)); // Spectral Dancer (BD)
        assertEquals(CampaignRules.WeaponStyle.DUAL, CampaignRules.weaponStyle(100, false)); // Sword Muse (SWS)
        assertEquals(CampaignRules.WeaponStyle.BOW, CampaignRules.weaponStyle(92, false));   // Sagittarius
        assertEquals(CampaignRules.WeaponStyle.BOW, CampaignRules.weaponStyle(102, false));  // Moonlight Sentinel
        assertEquals(CampaignRules.WeaponStyle.BOW, CampaignRules.weaponStyle(109, false));  // Ghost Sentinel
        assertEquals(CampaignRules.WeaponStyle.DAGGER, CampaignRules.weaponStyle(93, false)); // Adventurer
        assertEquals(CampaignRules.WeaponStyle.MAGE, CampaignRules.weaponStyle(97, true));   // Cardinal
        assertEquals(CampaignRules.WeaponStyle.SWORD, CampaignRules.weaponStyle(90, false)); // Phoenix Knight
    }

    @Test
    void chapterBaseExpScalesAcrossChaptersAndBosses() {
        long prev = 0;
        for (CampaignRules.Chapter ch : CampaignRules.Chapter.values()) {
            final long mob = CampaignRules.mobBaseExp(ch, false);
            final long boss = CampaignRules.mobBaseExp(ch, true);
            assertTrue(mob > prev, "EXP should grow with chapter: " + ch);
            assertTrue(boss > mob, "Boss EXP should exceed mob EXP: " + ch);
            assertTrue(CampaignRules.mobBaseSp(ch, false) > 0);
            prev = mob;
        }
    }

    @Test
    void fullPartyWipeDetectionWorks() {
        assertFalse(CampaignRules.isFullPartyWipe(0, 0));
        assertFalse(CampaignRules.isFullPartyWipe(1, 1));
        assertFalse(CampaignRules.isFullPartyWipe(3, 1));
        assertTrue(CampaignRules.isFullPartyWipe(1, 0));
        assertTrue(CampaignRules.isFullPartyWipe(4, 0));
    }

    @Test
    void regressionGuardsOnRuntimeFixes() throws Exception {
        final String campSrc = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaCampaign.java"), StandardCharsets.UTF_8);
        // Bug 1: bots must complete teleport with onTeleported()
        assertTrue(campSrc.contains("finishBotTeleport("), "bots must call onTeleported() after teleport");
        assertTrue(campSrc.contains("bot.onTeleported()"));
        // Bug 2: BD/SWS duals + archer bows/arrows + weight limit
        assertTrue(campSrc.contains("ArenaDefense.BOT_DUAL_SETS"));
        assertTrue(campSrc.contains("ArenaDefense.BOT_BOW_SETS"));
        assertTrue(campSrc.contains("ARROWS[g]"));
        assertTrue(campSrc.contains("BOT_WEIGHT_OWNER"));
        // Bug 3: Chapter 1 spawns outer + inner doors once (no double addAndOpenDoors)
        assertFalse(campSrc.contains("addAndOpenDoors(instance, CampaignRules.BANDIT_OUTER_DOORS)"), "Ch1 must not double-spawn doors");
        // Bug 4: Chapter 3 caravan must not returnHome
        assertTrue(campSrc.contains("setCanReturnToSpawnPoint(false)"));
        assertTrue(campSrc.contains("cart.setSpawn(null)"));
        assertTrue(campSrc.contains("cart.setRandomWalking(false)"));
        // Bug 5: onLogout inside a chapter must restore lobby stash and clear inCampaign
        assertTrue(campSrc.contains("restoreLobbyFromStash(p);"));
        // Bug 7: PvP instance + Team BLUE/RED for enemy bots
        assertTrue(campSrc.contains("instance.setPvP(true)"));
        assertTrue(campSrc.contains("Team.RED"));
        assertTrue(campSrc.contains("Team.BLUE"));
        // Bug 8: full-party wipe uses fail.wipe & shop title uses Кампания
        assertTrue(campSrc.contains("arena.campaign.fail.wipe"));
        assertTrue(ArenaShop.defenseRootHtml("GM Shop - Кампания").contains("GM Shop - Кампания"));
        assertTrue(ArenaShop.defensePageHtml("gmstore/gear/weapons.htm", "GM Shop - Кампания").contains("GM Shop - Кампания"));
    }

    @Test
    void chapter4TargetsBehindClosedGatesAreHiddenFromAlliedBots() {
        // Original outer garrison stands behind the outer gates; the chapter start is in front of them.
        assertEquals(85300, CampaignRules.CH4_OUTER_GARRISON.x());
        assertEquals(-18150, CampaignRules.CH4_OUTER_GARRISON.y());
        final CampaignRules.Pos start = CampaignRules.Chapter.ASSAULT.start;
        assertFalse(CampaignRules.behindClosedGate(false, false, start.x(), start.y()), "start is in front of the outer gate");
        assertTrue(CampaignRules.behindClosedGate(false, false, CampaignRules.CH4_OUTER_GARRISON.x(), CampaignRules.CH4_OUTER_GARRISON.y()), "outer garrison is behind the closed outer gate");
        assertTrue(CampaignRules.behindClosedGate(false, false, CampaignRules.CH4_YARD_GARRISON.x(), CampaignRules.CH4_YARD_GARRISON.y()));
        // Outer gate broken: yard is reachable, sanctum is behind the closed inner gate.
        assertFalse(CampaignRules.behindClosedGate(true, false, CampaignRules.CH4_YARD_GARRISON.x(), CampaignRules.CH4_YARD_GARRISON.y()));
        assertTrue(CampaignRules.behindClosedGate(true, false, CampaignRules.CH4_SANCTUM.x(), CampaignRules.CH4_SANCTUM.y()), "sanctum is behind the closed inner gate");
        // Both broken: nothing is hidden.
        assertFalse(CampaignRules.behindClosedGate(true, true, CampaignRules.CH4_SANCTUM.x(), CampaignRules.CH4_SANCTUM.y()));
    }

    @Test
    void alliedBotsAreGivenClosedCampaignGates() throws Exception {
        final String campSrc = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaCampaign.java"), StandardCharsets.UTF_8);
        assertTrue(campSrc.contains("addClosedGates(run, pveTargets);"), "closed chapter 4 gates must be allied bot targets");
        final String viewSrc = Files.readString(MOD.resolve("../bots-core/src/org/l2start/bots/core/MobiusWorldView.java"), StandardCharsets.UTF_8);
        assertTrue(viewSrc.contains("o instanceof Door d"), "PvE bot view must resolve listed doors");
        assertTrue(viewSrc.contains("arenaMobs().contains(objectId)"), "doors are visible only when listed as targets");
    }

    @Test
    void alliedBotsFightMonstersAndEnemyBotsTogether() throws Exception {
        final String campSrc = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaCampaign.java"), StandardCharsets.UTF_8);
        assertTrue(campSrc.contains("supply.markCampaign(b, run.instanceId, pveTargets, pvpTargets, true);"), "allied bots get monsters and enemy bots together");
        assertFalse(campSrc.contains("!pvpTargets.isEmpty() && pveTargets.isEmpty()"), "allied bots must not wait until monsters are gone to fight enemy bots");
        assertTrue(campSrc.contains("(ep.getInstanceId() == run.instanceId) && !behindClosedGate(run, ep)"), "enemy bots behind a closed gate are not targets");
    }
}
