package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class PartyRulesTest {
    @Test
    void membersStandSideBySideInsideThePit() {
        final Set<Integer> seen = new HashSet<>();
        // StartA y = 46703, StartB y = 46714; colosseum_battle3 y 46276..47053
        for (int i = 0; i < 9; i++) {
            final int off = ArenaMatches.memberOffset(i);
            assertTrue(seen.add(off), "offset " + off + " twice");
            assertTrue(((46703 + off) > 46276) && ((46714 + off) < 47053), "member " + i + " outside the pit: " + off);
        }
        assertEquals(0, ArenaMatches.memberOffset(0));
    }

    @Test
    void resultColumnsPerMode() {
        assertEquals("wins", ArenaMatches.column(ArenaMatches.Mode.SOLO, 0, 0));
        assertEquals("losses", ArenaMatches.column(ArenaMatches.Mode.SOLO, 0, 1));
        assertEquals("party_wins", ArenaMatches.column(ArenaMatches.Mode.PARTY, 1, 1));
        assertEquals("party_losses", ArenaMatches.column(ArenaMatches.Mode.PARTY, 1, 0));
        assertEquals("party_draws", ArenaMatches.column(ArenaMatches.Mode.PARTY, MatchScore.TIE, 0));
    }

    @Test
    void teamTimeoutUsesTotalHp() {
        // team A: 2 alive of 3 (4000+3000 of 18000 = 38.9%), team B: 1 alive (6000 of 15000 = 40%)
        assertEquals(1, MatchScore.byHp(7000, 18000, 6000, 15000));
        assertEquals(0, MatchScore.byHp(8000, 18000, 6000, 15000));
    }

    @Test
    void defaultsAndMigration() throws Exception {
        final String def = Files.readString(Path.of("modules/arena/module.json"), StandardCharsets.UTF_8);
        assertTrue(def.contains("\"PartySize\": { \"type\": \"int\", \"default\": 3, \"min\": 1, \"max\": 9,"));
        assertTrue(def.contains("\"BlockSummons\": { \"type\": \"bool\", \"default\": true,"));
        final String sql = Files.readString(Path.of("modules/arena/sql/V003__arena_party.sql"), StandardCharsets.UTF_8);
        for (String c : new String[] { "party_wins", "party_losses", "party_draws" }) {
            assertTrue(sql.contains(c), c);
        }
    }
}
