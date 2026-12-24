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

class DominionRulesTest {
    private static final Path MOD = Path.of("modules/arena");

    @Test
    void teamSizeClampedTo5Through9() {
        assertEquals(5, DominionRules.clampTeamSize(1));
        assertEquals(5, DominionRules.clampTeamSize(5));
        assertEquals(9, DominionRules.clampTeamSize(9));
        assertEquals(9, DominionRules.clampTeamSize(99));
    }

    @Test
    void joinRejectsBusyLobbySubclassAndFullSide() {
        assertEquals(DominionRules.Verdict.OFF, DominionRules.join(false, DominionRules.Side.BLUE, 0, 0, 9, true, false, false));
        assertEquals(DominionRules.Verdict.BUSY, DominionRules.join(true, DominionRules.Side.BLUE, 0, 0, 9, true, true, false));
        assertEquals(DominionRules.Verdict.NOT_LOBBY, DominionRules.join(true, DominionRules.Side.BLUE, 0, 0, 9, false, false, false));
        assertEquals(DominionRules.Verdict.SUBCLASS, DominionRules.join(true, DominionRules.Side.RED, 0, 0, 9, true, false, true));
        assertEquals(DominionRules.Verdict.FULL, DominionRules.join(true, DominionRules.Side.BLUE, 9, 0, 9, true, false, false));
        assertEquals(DominionRules.Verdict.OK, DominionRules.join(true, DominionRules.Side.RED, 9, 3, 9, true, false, false));
        assertEquals(DominionRules.Verdict.BAD_TEAM, DominionRules.join(true, null, 0, 0, 9, true, false, false));
    }

    @Test
    void startNeedsLivingPlayersInLobby() {
        final List<DominionRules.Mate> ok = List.of(new DominionRules.Mate("A", DominionRules.Side.BLUE, true, false, false));
        assertEquals(DominionRules.Verdict.OK, DominionRules.start(true, 0, 2, ok));
        assertEquals(DominionRules.Verdict.FULL, DominionRules.start(true, 2, 2, ok));
        assertEquals(DominionRules.Verdict.NOT_LOBBY, DominionRules.start(true, 0, 2, List.of()));
        final List<DominionRules.Mate> busy = List.of(new DominionRules.Mate("B", DominionRules.Side.RED, true, true, false));
        assertEquals(DominionRules.Verdict.BUSY, DominionRules.start(true, 0, 2, busy));
        assertEquals("B", DominionRules.problem(DominionRules.Verdict.BUSY, busy));
    }

    /**
     * Queued Dominion fighters must be marked {@code busy=false} for {@link DominionRules#start}:
     * sitting in this queue is expected. A mate busy in another mode still blocks the launch.
     */
    @Test
    void startAllowsQueuedMatesButBlocksOtherModeBusy() {
        final List<DominionRules.Mate> queuedOnly = List.of(
            new DominionRules.Mate("Blue1", DominionRules.Side.BLUE, true, false, false),
            new DominionRules.Mate("Red1", DominionRules.Side.RED, true, false, false));
        assertEquals(DominionRules.Verdict.OK, DominionRules.start(true, 0, 2, queuedOnly));

        final List<DominionRules.Mate> mixed = List.of(
            new DominionRules.Mate("Blue1", DominionRules.Side.BLUE, true, false, false),
            new DominionRules.Mate("BusyGuy", DominionRules.Side.RED, true, true, false));
        assertEquals(DominionRules.Verdict.BUSY, DominionRules.start(true, 0, 2, mixed));
        assertEquals("BusyGuy", DominionRules.problem(DominionRules.Verdict.BUSY, mixed));
        assertEquals("BusyGuy", DominionRules.problem(DominionRules.Verdict.BUSY, mixed, "Self"));
    }

    @Test
    void problemFallsBackToSelfNameWhenNoMateMatches() {
        assertEquals("", DominionRules.problem(DominionRules.Verdict.BUSY, List.of()));
        assertEquals("Hero", DominionRules.problem(DominionRules.Verdict.BUSY, List.of(), "Hero"));
        assertEquals("Hero", DominionRules.problem(DominionRules.Verdict.NOT_LOBBY, List.of(
            new DominionRules.Mate("Ok", DominionRules.Side.BLUE, true, false, false)), "Hero"));
        assertEquals("", DominionRules.problem(DominionRules.Verdict.BUSY, List.of(), null));
    }

    @Test
    void botSlotsFillToTeamSize() {
        assertEquals(8, DominionRules.botSlots(9, 1));
        assertEquals(0, DominionRules.botSlots(5, 5));
        assertEquals(4, DominionRules.botSlots(5, 1));
    }

    @Test
    void winnerRaceAndTimer() {
        assertEquals(DominionRules.Winner.NONE, DominionRules.winner(100, 90, 1000, false));
        assertEquals(DominionRules.Winner.BLUE, DominionRules.winner(1000, 900, 1000, false));
        assertEquals(DominionRules.Winner.RED, DominionRules.winner(800, 1000, 1000, false));
        assertEquals(DominionRules.Winner.BLUE, DominionRules.winner(500, 400, 1000, true));
        assertEquals(DominionRules.Winner.DRAW, DominionRules.winner(500, 500, 1000, true));
        assertEquals(DominionRules.Winner.RED, DominionRules.winner(0, 1, 0, true));
    }

    @Test
    void thinnerPrefersBlueOnTie() {
        assertEquals(DominionRules.Side.BLUE, DominionRules.thinner(0, 0));
        assertEquals(DominionRules.Side.RED, DominionRules.thinner(3, 1));
        assertEquals(DominionRules.Side.BLUE, DominionRules.thinner(1, 3));
    }

    /** Default DominionZone from module.json — bases, doors, points, flanks and outer-wall routes. */
    private static final String ZONE_DEFAULT = "146400,45200;152600,45200;152600,48250;146400,48250";

    @Test
    void zoneParsesColiseumPolygonAndContainsBases() {
        final DominionRules.Zone z = DominionRules.zone(ZONE_DEFAULT, -3600, -3200);
        assertTrue(z.contains(147400, 46730, -3400));
        assertTrue(z.contains(151570, 46730, -3400));
        assertTrue(z.contains(149500, 46660, -3414));
        assertFalse(z.contains(83400, 147700, -3404));
        assertThrows(IllegalArgumentException.class, () -> DominionRules.zone("1,2", 0, 1));
    }

    @Test
    void zoneContainsDoorsPointsFlanksAndOuterRoutes() {
        final DominionRules.Zone z = DominionRules.zone(ZONE_DEFAULT, -3600, -3200);
        // Aden Coliseum doors (Doors.xml): west outer/inner, east inner/outer
        assertTrue(z.contains(147086, 46721, -3288));
        assertTrue(z.contains(148045, 46721, -3288));
        assertTrue(z.contains(150950, 46721, -3288));
        assertTrue(z.contains(151910, 46721, -3288));
        // Control points A/B/C
        assertTrue(z.contains(148200, 46690, -3414));
        assertTrue(z.contains(149500, 46660, -3414));
        assertTrue(z.contains(150800, 46690, -3414));
        // Flank spots
        assertTrue(z.contains(149500, 47800, -3430));
        assertTrue(z.contains(149500, 45650, -3430));
        // Routes past outer doors around the wall toward N/S flanks
        assertTrue(z.contains(146800, 46721, -3400));
        assertTrue(z.contains(146800, 47500, -3430));
        assertTrue(z.contains(146800, 45800, -3430));
        assertTrue(z.contains(152200, 46721, -3400));
        assertTrue(z.contains(152200, 47500, -3430));
        assertTrue(z.contains(152200, 45800, -3430));
        assertTrue(z.contains(147200, 47800, -3430));
        assertTrue(z.contains(151800, 47800, -3430));
        assertTrue(z.contains(147200, 45650, -3430));
        assertTrue(z.contains(151800, 45650, -3430));
        // Still rejects far Aden road / Giran lobby
        assertFalse(z.contains(145000, 46700, -3400));
        assertFalse(z.contains(83400, 147700, -3404));
    }

    @Test
    void moduleJsonDeclaresDominionKeysAndNpc() throws Exception {
        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"DominionEnabled\""));
        assertTrue(json.contains("\"DominionTeamSize\""));
        assertTrue(json.contains("\"DominionMatchSeconds\""));
        assertTrue(json.contains("\"DominionWaveSeconds\""));
        assertTrue(json.contains("\"DominionAncientHp\""));
        assertTrue(json.contains("\"DominionCenter\""));
        assertTrue(json.contains("\"DominionAncientBlue\""));
        assertTrue(json.contains("\"DominionMiniRbSeconds\""));
        assertTrue(json.contains("\"DominionBaseBlue\""));
        assertTrue(json.contains("\"DominionDoors\""));
        assertTrue(json.contains("24190001,24190002,24190003,24190004"));
        assertTrue(json.contains("\"DominionZone\""));
        assertTrue(json.contains(ZONE_DEFAULT));
        assertFalse(json.contains("\"DominionCaptureSeconds\""));
        assertFalse(json.contains("\"DominionPointA\""));
        final String npcs = Files.readString(MOD.resolve("data/npcs/95100-arena.xml"), StandardCharsets.UTF_8);
        assertTrue(npcs.contains("id=\"95101\"") && npcs.contains("id=\"95122\""));
        assertTrue(npcs.contains("id=\"95123\"") && npcs.contains("id=\"95126\""));
        assertTrue(npcs.contains("id=\"95127\""), "Dominion buffer");
        assertTrue(json.contains("\"DominionBuffSeconds\""));
        assertTrue(Files.readString(MOD.resolve("data/spawns/arena.xml"), StandardCharsets.UTF_8).contains("id=\"95101\""));
    }

    /**
     * Runtime: spawnWorld opens DominionDoors. Stock Coliseum doors default to open, so openMe alone
     * is a no-op — force close→open + broadcast so the Interlude client gets an open transition.
     */
    @Test
    void dominionRuntimeOpensColiseumDoorsInSpawnWorld() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDominion.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("private void openDoors(Instance instance)"), "openDoors helper");
        assertTrue(src.contains("openDoors(instance);"), "spawnWorld opens doors");
        assertTrue(src.contains("ctx.config().getList(\"DominionDoors\")"), "DominionDoors config");
        assertTrue(src.contains("door.closeMe();"), "force close before open (default_status=open no-op)");
        assertTrue(src.contains("door.openMe();"));
        assertTrue(src.contains("door.broadcastStatusUpdate();"), "client open transition");
        assertTrue(src.contains("door.setIsAttackableDoor(false);"));
        assertTrue(src.contains("instance.spawnDoors();"));
    }

    /** Lane creeps spawn on the pit side of the inner gate (route[1]), not deep in the peace pen. */
    @Test
    void dominionRuntimeSpawnsLaneCreepsPastInnerGates() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDominion.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("laneGateSpawn"), "pit-side lane spawn helper");
        assertTrue(src.contains("spawnLaneCreep(m, side, meleeId, gate,"), "melee uses gate spawn");
        assertTrue(src.contains("spawnLaneCreep(m, side, rangedId, gate,"), "ranged uses gate spawn");
        assertFalse(src.contains("spawnLaneCreep(m, side, meleeId, base,"), "must not spawn creeps at hero base behind gates");
    }

    /** Runtime: Dota-like lane waves + ancients; no capture points. */
    @Test
    void dominionRuntimeUsesLaneWavesAndAncientsNotCapture() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDominion.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("spawnLaneWaves"), "lane waves");
        assertTrue(src.contains("spawnAncient"), "ancients");
        assertTrue(src.contains("DominionLane.decide"), "ancient victory");
        assertFalse(src.contains("DominionCapture"));
        assertFalse(src.contains("spawnAltar"));
        assertFalse(src.contains("DominionPointA"));
        assertTrue(Files.exists(MOD.resolve("src/org/l2start/modules/arena/DominionLane.java")));
        assertFalse(Files.exists(MOD.resolve("src/org/l2start/modules/arena/DominionCapture.java")));
    }

    /**
     * Runtime contract (ArenaDominion is Mobius-bound): queue join uses full busy (incl. queued),
     * launch mates use busyOutsideQueue so queued players are not rejected as «уже в другом бою».
     * Start without a prior join auto-seats the clicker first.
     */
    @Test
    void dominionRuntimeSeparatesQueueBusyFromLaunchBusy() throws Exception {
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaDominion.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("private boolean busyOutsideQueue(Player p)"), "launch busy helper");
        assertTrue(src.contains("return queued(p) || busyOutsideQueue(p);"), "join busy includes queued");
        assertTrue(src.contains("busyOutsideQueue(o)"), "matesFromQueue must not treat queued as busy");
        assertFalse(src.contains("busy(o)"), "matesFromQueue must not call busy(o)");
        assertTrue(src.contains("DominionRules.problem(v, matesFromQueue(), p.getName())"), "join refuse names the clicker");
        assertTrue(src.contains("if (!queued(p)) {\n            joinAuto(p);"), "start auto-joins when not queued");
        assertTrue(src.contains("if (queued(p)) {\n            final Queued q = queue.get(p.getObjectId());"), "double-join keeps status, no false busy");
    }
}
