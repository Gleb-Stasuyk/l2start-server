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

    @Test
    void zoneParsesColiseumPolygonAndContainsBases() throws Exception {
        final String poly = "147078,46203;147779,46196;148238,45301;150781,45307;151252,45918;151928,46183;151925,47248;151253,47550;150767,48129;148252,48132;147751,47545;147078,47258";
        final DominionRules.Zone z = DominionRules.zone(poly, -3600, -3200);
        assertTrue(z.contains(147400, 46730, -3400));
        assertTrue(z.contains(151570, 46730, -3400));
        assertTrue(z.contains(149500, 46660, -3414));
        assertFalse(z.contains(83400, 147700, -3404));
        assertThrows(IllegalArgumentException.class, () -> DominionRules.zone("1,2", 0, 1));
    }

    @Test
    void moduleJsonDeclaresDominionKeysAndNpc() throws Exception {
        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"DominionEnabled\""));
        assertTrue(json.contains("\"DominionTeamSize\""));
        assertTrue(json.contains("\"DominionScoreToWin\""));
        assertTrue(json.contains("\"DominionMatchSeconds\""));
        assertTrue(json.contains("\"DominionCaptureSeconds\""));
        assertTrue(json.contains("\"DominionMiniRbSeconds\""));
        assertTrue(json.contains("\"DominionBaseBlue\""));
        final String npcs = Files.readString(MOD.resolve("data/npcs/95100-arena.xml"), StandardCharsets.UTF_8);
        assertTrue(npcs.contains("id=\"95101\"") && npcs.contains("id=\"95122\""));
        assertTrue(Files.readString(MOD.resolve("data/spawns/arena.xml"), StandardCharsets.UTF_8).contains("id=\"95101\""));
    }
}
