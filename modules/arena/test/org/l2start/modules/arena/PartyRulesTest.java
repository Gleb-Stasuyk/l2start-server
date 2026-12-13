package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        assertTrue(def.contains("\"PartyMinSize\": { \"type\": \"int\", \"default\": 2, \"min\": 2, \"max\": 9,"));
        assertTrue(def.contains("\"PartyMaxSize\": { \"type\": \"int\", \"default\": 9, \"min\": 2, \"max\": 9,"));
        assertTrue(def.contains("\"PartySoloTest\": { \"type\": \"bool\", \"default\": false,"));
        assertTrue(def.contains("\"BlockSummons1x1\": { \"type\": \"bool\", \"default\": false,"), "summons allowed in 1x1 by default");
        assertTrue(def.contains("\"BlockSummonsParty\": { \"type\": \"bool\", \"default\": false,"), "summons allowed in party by default");
        assertFalse(def.contains("\"PartySize\""));
        assertFalse(def.contains("\"BlockSummons\":"));
        final String sql = Files.readString(Path.of("modules/arena/sql/V003__arena_party.sql"), StandardCharsets.UTF_8);
        for (String c : new String[] { "party_wins", "party_losses", "party_draws" }) {
            assertTrue(sql.contains(c), c);
        }
    }

    @Test
    void anyPartySizeTwoToNineAndSoloOnlyInTestMode() {
        for (int n = 2; n <= 9; n++) {
            assertTrue(ArenaMatches.sizeAllowed(n, 2, 9, false), "size " + n);
        }
        assertFalse(ArenaMatches.sizeAllowed(1, 2, 9, false));
        assertTrue(ArenaMatches.sizeAllowed(1, 2, 9, true));
        assertFalse(ArenaMatches.sizeAllowed(10, 2, 9, true));
        assertFalse(ArenaMatches.sizeAllowed(5, 2, 4, false));
    }

    @Test
    void summonsDismissedAndFriendlyDamageBlocked() throws Exception {
        final String engine = Files.readString(Path.of("modules/arena/src/org/l2start/modules/arena/ArenaMatches.java"), StandardCharsets.UTF_8);
        // dismissed before each round, on drop-out and on the way back to the lobby (3 places)
        int n = 0;
        for (int i = engine.indexOf("unSummon("); i >= 0; i = engine.indexOf("unSummon(", i + 1)) {
            n++;
        }
        assertTrue(n >= 3, "unSummon calls: " + n);
        final String module = Files.readString(Path.of("modules/arena/src/org/l2start/modules/arena/ArenaModule.java"), StandardCharsets.UTF_8);
        assertTrue(module.contains("ctx.onDamage((target, attacker) -> matches.friendly(attacker, target))"));
        final String creature = Files.readString(Path.of("core/java/org/l2jmobius/gameserver/entity/actor/Creature.java"), StandardCharsets.UTF_8);
        final String player = Files.readString(Path.of("core/java/org/l2jmobius/gameserver/entity/actor/Player.java"), StandardCharsets.UTF_8);
        assertTrue(creature.contains("CoreHooks.blockDamage(this, attacker)) // [HOOK:P14-DAMAGE-BLOCK]"));
        assertTrue(player.contains("CoreHooks.blockDamage(this, attacker)) // [HOOK:P14-DAMAGE-BLOCK]"));
    }
}
