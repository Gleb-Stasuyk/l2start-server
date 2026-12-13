package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class MatchEngineRulesTest {
    @Test
    void bestOfThreeEndsAtTwoWins() {
        final MatchScore s = new MatchScore(3);
        s.round(0);
        assertFalse(s.finished());
        assertEquals(2, s.nextRound());
        s.round(0);
        assertTrue(s.finished());
        assertEquals(0, s.winner());
        assertThrows(IllegalStateException.class, () -> s.round(1));
    }

    @Test
    void ties() {
        final MatchScore s = new MatchScore(3);
        s.round(0);
        s.round(1);
        s.round(MatchScore.TIE);
        assertTrue(s.finished());
        assertEquals(MatchScore.TIE, s.winner());
        final MatchScore t = new MatchScore(3);
        t.round(MatchScore.TIE);
        t.round(1);
        assertFalse(t.finished());
        t.round(MatchScore.TIE);
        assertTrue(t.finished());
        assertEquals(1, t.winner());
    }

    @Test
    void forfeitGivesTheMatchToTheOtherSide() {
        final MatchScore s = new MatchScore(3);
        s.round(0);
        s.forfeit(0);
        assertTrue(s.finished());
        assertTrue(s.forfeited());
        assertEquals(1, s.winner());
    }

    @Test
    void roundsMustBeOdd() {
        assertThrows(IllegalArgumentException.class, () -> new MatchScore(2));
        assertThrows(IllegalArgumentException.class, () -> new MatchScore(0));
        final MatchScore one = new MatchScore(1);
        one.round(1);
        assertTrue(one.finished());
    }

    @Test
    void timeoutGoesToTheHigherHpShare() {
        assertEquals(0, MatchScore.byHp(3000, 6000, 2000, 5000)); // 50% vs 40%
        assertEquals(1, MatchScore.byHp(1000, 6000, 2000, 5000));
        assertEquals(MatchScore.TIE, MatchScore.byHp(3000, 6000, 2500, 5000));
        assertEquals(1, MatchScore.byHp(0, 0, 1, 10));
    }

    @Test
    void queueIsFifoAndSkipsInvalidPlayers() {
        final MatchQueue q = new MatchQueue();
        assertTrue(q.join(1));
        assertFalse(q.join(1));
        q.join(2);
        q.join(3);
        q.join(4);
        assertArrayEquals(new int[] { 1, 3 }, q.pollPair(id -> id != 2));
        assertEquals(1, q.size()); // 2 dropped, 4 waits
        assertNull(q.pollPair(id -> true));
        q.join(5);
        q.requeueFirst(5);
        assertArrayEquals(new int[] { 5, 4 }, q.pollPair(id -> true));
        assertTrue(q.join(6));
        assertTrue(q.leave(6));
        assertFalse(q.contains(6));
    }

    @Test
    void defaultsMatchTheAgreedRulesAndStartPointsAreInThePit() throws Exception {
        final String def = Files.readString(Path.of("modules/arena/module.json"), StandardCharsets.UTF_8);
        assertTrue(def.contains("\"Rounds\": { \"type\": \"int\", \"default\": 3,"));
        assertTrue(def.contains("\"RoundSeconds\": { \"type\": \"int\", \"default\": 180,"));
        // colosseum_battle3 (data/zones/pvp.xml): x 148047..150956, y 46276..47053, z -3587..-3387
        for (String key : new String[] { "StartA", "StartB" }) {
            final var m = java.util.regex.Pattern.compile("\"" + key + "\": \\{[^}]*\"default\": \"([^\"]+)\"").matcher(def);
            assertTrue(m.find(), key);
            final ArenaRules.Point p = ArenaRules.parsePoint(m.group(1));
            assertTrue((p.x() > 148047) && (p.x() < 150956) && (p.y() > 46276) && (p.y() < 47053) && (p.z() > -3587) && (p.z() < -3387), key + " " + p);
        }
    }
}
