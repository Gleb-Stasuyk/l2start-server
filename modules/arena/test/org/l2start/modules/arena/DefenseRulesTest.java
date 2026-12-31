package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Defense: who may enter, the grounds, the wave size and who the mobs hit. */
class DefenseRulesTest {
    private static final String POLY = "79028,-17588;84640,-19528;86952,-16888;83636,-13448;79196,-13584";
    private static final Path MOD = Path.of("").toAbsolutePath().resolve("modules/arena");

    @Test
    void partyOfOneToNineMayEnter() {
        assertEquals(DefenseRules.Verdict.OK, DefenseRules.check(true, 0, 2, 9, List.of(mate("A", true, true, false))));
        assertEquals(DefenseRules.Verdict.OK, DefenseRules.check(true, 1, 2, 9, nine(true)));
    }

    @Test
    void refusesABadParty() {
        assertEquals(DefenseRules.Verdict.OFF, DefenseRules.check(false, 0, 2, 9, List.of(mate("A", true, true, false))));
        assertEquals(DefenseRules.Verdict.NOT_LOBBY, DefenseRules.check(true, 0, 2, 9, List.of()));
        assertEquals(DefenseRules.Verdict.NOT_LEADER, DefenseRules.check(true, 0, 2, 9, List.of(mate("A", false, true, false), mate("B", false, true, false))));
        assertEquals(DefenseRules.Verdict.TOO_MANY, DefenseRules.check(true, 0, 2, 9, ninePlus()));
        assertEquals(DefenseRules.Verdict.BUSY, DefenseRules.check(true, 0, 2, 9, List.of(mate("A", true, true, false), mate("B", false, true, true))));
        assertEquals(DefenseRules.Verdict.NOT_LOBBY, DefenseRules.check(true, 0, 2, 9, List.of(mate("A", true, true, false), mate("B", false, false, false))));
        assertEquals(DefenseRules.Verdict.FULL, DefenseRules.check(true, 2, 2, 9, List.of(mate("A", true, true, false))));
        assertEquals("B", DefenseRules.problem(DefenseRules.Verdict.BUSY, List.of(mate("A", true, true, false), mate("B", false, true, true))));
        assertEquals("B", DefenseRules.problem(DefenseRules.Verdict.NOT_LOBBY, List.of(mate("A", true, true, false), mate("B", false, false, false))));
    }

    @Test
    void strongholdContainsTheCourtAndTheCrystal() {
        final DefenseRules.Zone zone = DefenseRules.zone(POLY, -2920, 80);
        assertTrue(zone.contains(82400, -16000, -1824), "court");
        for (int slot = 0; slot < 9; slot++) {
            assertTrue(zone.contains(82400, -16000 + (slot * 80), -1824), "slot " + slot);
        }
        assertTrue(zone.contains(80150, -15440, -1800), "crystal");
        assertTrue(zone.contains(82800, -16000, -1888), "yard crystal");
        assertTrue(zone.contains(82160, -15940, -1824), "merchant");
        assertTrue(zone.contains(82400, -15940, -1824), "commandant");
        assertFalse(zone.contains(83400, 147700, -3404), "lobby");
        assertFalse(zone.contains(85000, -20000, -1824), "south of the gates");
        assertFalse(zone.contains(82400, -16000, -3000), "below the grounds");
    }

    @Test
    void zoneTextMustBeAPolygon() {
        assertThrows(IllegalArgumentException.class, () -> DefenseRules.zone("", -1, 1));
        assertThrows(IllegalArgumentException.class, () -> DefenseRules.zone("1,2;3,4", -1, 1));
        assertThrows(IllegalArgumentException.class, () -> DefenseRules.zone(POLY, 10, 0));
    }

    @Test
    void configNpcAndTexts() throws Exception {
        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        for (String k : List.of("DefenseEnabled", "DefenseMaxPlayers", "DefenseMaxRuns", "DefenseDoors", "DefenseCourt", "DefenseCrystal", "DefenseYardCrystal", "DefenseCrystalNpc", "DefenseZone", "DefenseZoneMinZ", "DefenseZoneMaxZ", "DefenseSlotStep", "DefenseWaves", "DefenseBreakSeconds", "DefenseReviveSeconds", "DefenseGateHp", "DefenseCrystalHp", "DefenseSpawn", "DefenseSpawnDelayMs", "DefenseMelee", "DefensePack0", "DefensePack19", "DefenseBoss", "DefenseBoss19", "DefenseStartLevel", "DefenseExpRate", "DefenseExpWavePercent", "DefenseAdenaRate", "DefenseTierFrom", "DefenseShop", "DefensePriceArmor", "DefensePriceWeapon", "DefensePriceScroll", "DefensePriceBlessed", "DefenseGateRepair", "DefenseGateUpgrade", "DefenseBuffSeconds", "DefenseGuardLimit", "DefenseGuardPrice", "DefenseBots", "DefensePartySize", "DefenseHpStepPercent", "DefenseMobHpMul", "DefenseMobDefMul")) {
            assertTrue(json.contains("\"" + k + "\": {"), k);
        }
        assertTrue(json.contains("\"DefenseBuffSeconds\": { \"type\": \"int\", \"default\": 3600,"), "buffs last 1 hour by default");
        assertTrue(json.contains("\"DefenseHpStepPercent\": { \"type\": \"int\", \"default\": 25,"));
        assertTrue(json.contains("\"DefenseMobHpMul\": { \"type\": \"int\", \"default\": 65,"));
        assertTrue(json.contains("\"DefenseMobDefMul\": { \"type\": \"int\", \"default\": 70,"));
        assertTrue(json.contains("\"DefenseWaves\": { \"type\": \"int\", \"default\": 20,"));
        assertTrue(json.contains("\"DefenseBossWave\": { \"type\": \"int\", \"default\": 20,"));
        assertTrue(json.contains("\"DefenseExpRate\": { \"type\": \"int\", \"default\": 800,"));
        assertTrue(json.contains("\"default\": \"100,100,100,100,110,130,150,170,200,230,270,310,350,400,470,525,625,700,825,925\""));
        assertTrue(json.contains("\"DefenseSpawnDelayMs\": { \"type\": \"int\", \"default\": 1750,"));
        assertTrue(json.contains("\"default\": \"1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20\""));
        assertTrue(json.contains("\"default\": \"4,8,12,16,19\""));
        assertTrue(json.contains("\"DefenseCrystalNpc\": { \"type\": \"int\", \"default\": 95104,"));
        assertTrue(json.contains("22170001,22170002,22170003,22170004"));
        // Waves 1-5 raised +1..2; wave 4 mini Timak Orc Overlord 45; final boss Ketra Prophet 80.
        assertTrue(json.contains("\"DefenseCrystalHp\": { \"type\": \"int\", \"default\": 10000,"));
        assertTrue(json.contains("\"default\": \"20500,20164,20438,20499,20068,20519\""));
        assertTrue(json.contains("\"default\": \"20584,20601,20794,20557,20602,20566\""));
        assertTrue(json.contains("\"default\": \"20588\"") && json.contains("Timak Orc Overlord"));
        assertTrue(json.contains("\"default\": \"21528\"") && json.contains("Anger of Splendor"));
        assertTrue(json.contains("\"default\": \"21347\"") && json.contains("Ketra Prophet"));
        final String npcs = Files.readString(MOD.resolve("data/npcs/95100-arena.xml"), StandardCharsets.UTF_8);
        assertTrue(npcs.contains("id=\"95104\"") && npcs.contains("id=\"95109\"") && npcs.contains("id=\"95105\"") && npcs.contains("id=\"95108\"") && npcs.contains("id=\"95110\"") && npcs.contains("id=\"95121\""));
        assertTrue(npcs.contains("id=\"95128\"") && npcs.contains("usingServerSideName=\"true\""), "optional Defense buffer 95128");
        assertFalse(npcs.contains("id=\"95127\""), "must not claim Dominion buffer id 95127");
        assertTrue(Files.readString(MOD.resolve("data/spawns/arena.xml"), StandardCharsets.UTF_8).contains("id=\"95109\""));
        for (String lang : List.of("ru", "en")) {
            final String text = Files.readString(MOD.resolve("i18n/messages_" + lang + ".properties"), StandardCharsets.UTF_8);
            for (String k : List.of("arena.defense.title", "arena.defense.menu", "arena.defense.go", "arena.defense.goBots", "arena.defense.goBotsBuffer", "arena.defense.goSolo", "arena.defense.goSoloBuffer", "arena.defense.start", "arena.defense.back", "arena.defense.end", "arena.defense.busy", "arena.defense.notLobby", "arena.defense.wave", "arena.defense.raiders", "arena.defense.crystal", "arena.defense.win", "arena.defense.dead", "arena.defense.subclass", "arena.defense.level", "arena.defense.noElixir", "arena.defense.shop.broke", "arena.defense.merchant", "arena.defense.commandant", "arena.defense.buffer", "arena.defense.buffer.help", "arena.defense.yard.limit", "arena.defense.noBots", "arena.defense.shop.greet", "arena.defense.yard.greet", "arena.defense.yard.down", "arena.defense.yard.reinforce", "arena.defense.yard.crystal", "arena.defense.yard.hire", "arena.defense.yard.hireOpen")) {
                assertTrue(text.contains(k + "="), lang + " " + k);
            }
            assertTrue(text.contains("arena.defense.goBots="));
            assertTrue(text.contains("arena.defense.goSolo="));
        }
        assertTrue(srcNoBuffMenu(), "Defense Master must not offer buff links");
        assertTrue(srcCommandantOnlyCrystalAndHire(), "Commandant must only offer crystal and hire");
        assertTrue(srcBbsOnlyStatsWaveLeave(), "Alt+B must only offer next wave and leave");
        assertTrue(srcNoSmithSpawn(), "Blacksmith must not spawn in a Defense run");
        assertTrue(srcRaidersUseWaveSpawnedNotLiving(), "mid-wave raiders must key off cumulative entries, not living mobs");
        assertTrue(srcRaidersSpawnOnBridgeRoute(), "raiders must spawn at DefenseRaiders.SPAWN / bridge, not DefenseCourt");
        assertTrue(srcRaidersInboundUntilEngage(), "marchRaiders must keep inbound march until engage / route end, per-raider");
        assertTrue(srcAdoptClearsBuffs(), "Defense adopt must clear leftover buffs at match start");
        assertTrue(srcMarkBotsUsesDefenseMarks(), "allied bots must stay on markDefense so orders survive raider-only fights");
        assertTrue(srcKeepVitalsOnLevelUp(), "Defense must keep HP/MP/CP on level-up via P18-LEVEL-VITALS");
    }

    private static boolean srcKeepVitalsOnLevelUp() throws Exception {
        final String defense = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final String module = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaModule.java"), StandardCharsets.UTF_8);
        final String playable = Files.readString(Path.of("core/java/org/l2jmobius/gameserver/entity/actor/stat/PlayableStat.java"), StandardCharsets.UTF_8);
        final String playerStat = Files.readString(Path.of("core/java/org/l2jmobius/gameserver/entity/actor/stat/PlayerStat.java"), StandardCharsets.UTF_8);
        return defense.contains("keepVitalsOnLevelUp") && defense.contains("restoreTeamVitals")
            && module.contains("onLevelUpVitals(defense::keepVitalsOnLevelUp)")
            && playable.contains("[HOOK:P18-LEVEL-VITALS]") && playerStat.contains("[HOOK:P18-LEVEL-VITALS]");
    }

    private static boolean srcNoBuffMenu() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int classPage = src.indexOf("private void classPage(");
        final int classEnd = src.indexOf("private void changeRunClass(", classPage);
        if ((classPage < 0) || (classEnd < 0)) {
            return false;
        }
        final String classBody = src.substring(classPage, classEnd);
        // Master keeps profession only; buff links live on the optional buffer NPC.
        return !classBody.contains("buff WARRIOR") && !src.contains("case \"buff\" -> buff(") && !src.contains("buffDefenders");
    }

    private static boolean srcCommandantOnlyCrystalAndHire() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int main = src.indexOf("private void commandMain(");
        final int end = src.indexOf("private void repairCrystal(", main);
        if ((main < 0) || (end < 0)) {
            return false;
        }
        final String body = src.substring(main, end);
        return body.contains("\"crystal\"") && body.contains("\"hire\"")
                && !body.contains("repair outer") && !body.contains("rebuild outer") && !body.contains("\"buff\"")
                && !body.contains("upgrade ");
    }

    private static boolean srcBbsOnlyStatsWaveLeave() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int main = src.indexOf("private void showBbs(");
        final int end = src.indexOf("private String gateStatus(", main);
        if ((main < 0) || (end < 0)) {
            return false;
        }
        final String body = src.substring(main, end);
        return body.contains("Следующая волна") && body.contains("Выйти")
                && body.contains("СТАТИСТИКА ЗАБЕГА")
                && !body.contains("npc merchant") && !body.contains("npc smith")
                && !body.contains("Магазин") && !body.contains("gates close");
    }

    private static boolean srcNoSmithSpawn() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int spawn = src.indexOf("private void spawnShops(");
        final int end = src.indexOf("synchronized void shop(", spawn);
        if ((spawn < 0) || (end < 0)) {
            return false;
        }
        final String body = src.substring(spawn, end);
        return body.contains("MERCHANT_NPC_ID") && body.contains("MASTER_NPC_ID")
                && body.contains("COMMANDANT") && body.contains("BUFFER_NPC_ID")
                && body.contains("r.hasBuffer") && !body.contains("SMITH_NPC_ID");
    }

    /** Mid-wave raiders must use waveSpawned (entered), not r.mobs.size() (living). */
    private static boolean srcRaidersUseWaveSpawnedNotLiving() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int maybe = src.indexOf("private void maybeSpawnRaiders(");
        final int end = src.indexOf("private void marchRaiders(", maybe);
        if ((maybe < 0) || (end < 0)) {
            return false;
        }
        final String body = src.substring(maybe, end);
        return body.contains("r.waveSpawned") && !body.contains("r.mobs.size()");
    }

    /** Raiders enter at the wave-mob bridge approach, then marchRaiders drives the route. */
    private static boolean srcRaidersSpawnOnBridgeRoute() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int maybe = src.indexOf("private void maybeSpawnRaiders(");
        final int end = src.indexOf("private void marchRaiders(", maybe);
        if ((maybe < 0) || (end < 0) || !src.contains("private void marchRaiders(")) {
            return false;
        }
        final String body = src.substring(maybe, end);
        return body.contains("DefenseRaiders.SPAWN") && body.contains("offsetAnchor(0")
                && !body.contains("DefenseCourt") && src.contains("raidersApproaching");
    }

    /**
     * Live bug: unlocking at the outer gate left raiders idle («olympiad: no rival») because the court is
     * past OLYMPIAD_VIEW. March continues along {@code INBOUND} until engage range / route end; unlock is
     * per-raider so one bot stuck outside an arrive radius cannot freeze the pack.
     */
    private static boolean srcRaidersInboundUntilEngage() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int march = src.indexOf("private void marchRaiders(");
        final int end = src.indexOf("private int partyMaxLevel(", march);
        if ((march < 0) || (end < 0)) {
            return false;
        }
        final String body = src.substring(march, end);
        return body.contains("DefenseRaiders.inboundDone(")
                && body.contains("DefenseRaiders.nextInboundAnchor(")
                && body.contains("DefenseRaiders.ENGAGE_RANGE")
                && !body.contains("if (!DefenseRaiders.onBridge(");
    }

    /** When only raiders remain, allies must not flip to PvP {@code mark(...)} (that cleared Defense orders). */
    private static boolean srcMarkBotsUsesDefenseMarks() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int mark = src.indexOf("private void markBots(Run r)");
        final int end = src.indexOf("private void releaseBot(", mark);
        if ((mark < 0) || (end < 0)) {
            return false;
        }
        final String body = src.substring(mark, end);
        return body.contains("markDefense(") && !body.contains("supply.mark(");
    }

    /** adopt() clears effects so the run does not keep lobby buffs. */
    private static boolean srcAdoptClearsBuffs() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDefense.java"), StandardCharsets.UTF_8);
        final int adopt = src.indexOf("private void adopt(Member m, Player p)");
        final int end = src.indexOf("private void stashToDb(", adopt);
        if ((adopt < 0) || (end < 0)) {
            return false;
        }
        return src.substring(adopt, end).contains("stopAllEffects()");
    }

    @Test
    void waveSizeGrowsWithWaveAndPlayersThenCaps() {
        assertEquals(8, DefenseRules.mobCount(1, 8, 2, 1, 50, 40));
        assertEquals(16, DefenseRules.mobCount(1, 8, 2, 3, 50, 40));
        assertEquals(30, DefenseRules.mobCount(12, 8, 2, 1, 50, 40));
        assertEquals(40, DefenseRules.mobCount(12, 8, 2, 9, 50, 40));
        assertEquals(1.0, DefenseRules.playerScale(1, 50));
        assertEquals(2.0, DefenseRules.playerScale(3, 50));
        assertEquals(3.0, DefenseRules.playerScale(9, 25), 1e-9);
        assertEquals(1.95, DefenseRules.mobHpScale(9, 25, 65), 1e-9);
        assertEquals(0.65, DefenseRules.mobHpScale(1, 25, 65), 1e-9);
    }

    @Test
    void rosterAndAim() {
        final List<DefenseRules.Slot> first = DefenseRules.roster(1, 8, 5, 8, 9, 40, false, false);
        assertEquals(8, first.size());
        assertTrue(first.stream().allMatch(s -> s == DefenseRules.Slot.MELEE));
        final List<DefenseRules.Slot> mini = DefenseRules.roster(4, 8, 5, 8, 9, 40, true, false);
        assertEquals(9, mini.size());
        assertEquals(DefenseRules.Slot.MINI, mini.get(0));
        final List<DefenseRules.Slot> late = DefenseRules.roster(9, 10, 5, 8, 9, 40, false, false);
        assertEquals(4, late.stream().filter(s -> s == DefenseRules.Slot.RUNNER).count());
        assertTrue(late.contains(DefenseRules.Slot.ARCHER));
        assertTrue(late.contains(DefenseRules.Slot.MAGE));
        final List<DefenseRules.Slot> last = DefenseRules.roster(12, 8, 5, 8, 9, 40, false, true);
        assertEquals(DefenseRules.Slot.BOSS, last.get(0));
        assertEquals(9, last.size());
        assertTrue(DefenseRules.hitPlayer(false, true));
        assertFalse(DefenseRules.hitPlayer(true, true));
        assertFalse(DefenseRules.hitPlayer(false, false));
        assertEquals(0, DefenseRules.obstacle(true, true));
        assertEquals(1, DefenseRules.obstacle(false, true));
        assertEquals(-1, DefenseRules.obstacle(false, false));
    }

    private static DefenseRules.Mate mate(String name, boolean leader, boolean lobby, boolean busy) {
        return new DefenseRules.Mate(name, leader, lobby, busy);
    }

    private static List<DefenseRules.Mate> nine(boolean ok) {
        final List<DefenseRules.Mate> mates = new java.util.ArrayList<>();
        mates.add(mate("L", true, ok, false));
        for (int i = 1; i < 9; i++) {
            mates.add(mate("P" + i, false, ok, false));
        }
        return mates;
    }

    private static List<DefenseRules.Mate> ninePlus() {
        final List<DefenseRules.Mate> mates = new java.util.ArrayList<>(nine(true));
        mates.add(mate("Extra", false, true, false));
        return mates;
    }
}
