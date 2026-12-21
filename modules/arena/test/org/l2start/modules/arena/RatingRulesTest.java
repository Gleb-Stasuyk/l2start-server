package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class RatingRulesTest {
    private static final Elo.FeedRules RULES = new Elo.FeedRules(true, true, 3, 30, 1);
    private static final double[] DMG = { 500, 400 };

    private static List<Elo.Identity> one(String acc, String ip, String hw) {
        return List.of(new Elo.Identity(acc, ip, hw));
    }

    @Test
    void eloIsSymmetricAndFavoursTheUnderdog() {
        assertEquals(16, Elo.delta(1000, 1000, 1, 32));
        assertEquals(-16, Elo.delta(1000, 1000, 0, 32));
        assertEquals(0, Elo.delta(1000, 1000, 0.5, 32));
        final int up = Elo.delta(1000, 1400, 1, 32);
        final int fav = Elo.delta(1400, 1000, 1, 32);
        assertTrue(up > 25, "underdog win " + up);
        assertTrue(fav < 6, "favourite win " + fav);
        assertEquals(0, Elo.delta(1200, 1000, 1, 32) + Elo.delta(1000, 1200, 0, 32));
        assertEquals(1100.0, Elo.average(new int[] { 1000, 1200, 1100 }));
    }

    @Test
    void windowWidensWithWaiting() {
        assertEquals(100, Elo.window(0, 100, 50, 10, 0));
        assertEquals(100, Elo.window(9_999, 100, 50, 10, 0));
        assertEquals(150, Elo.window(10_000, 100, 50, 10, 0));
        assertEquals(600, Elo.window(100_000, 100, 50, 10, 0));
        assertEquals(300, Elo.window(100_000, 100, 50, 10, 300));
        assertEquals(Integer.MAX_VALUE, Elo.window(0, -1, 50, 10, 0));
    }

    @Test
    void queuePrefersCloseRatingsAndWidens() {
        final MatchQueue q = new MatchQueue();
        final Map<Integer, Integer> r = Map.of(1, 1000, 2, 1500, 3, 1050, 4, 1480);
        q.join(1, 0);
        q.join(2, 0);
        q.join(3, 0);
        q.join(4, 0);
        // window 100: 1 meets 3 (not 2), then 2 meets 4
        assertArrayEquals(new int[] { 1, 3 }, q.pollPair(id -> true, r::get, id -> 100));
        assertArrayEquals(new int[] { 2, 4 }, q.pollPair(id -> true, r::get, id -> 100));
        final MatchQueue far = new MatchQueue();
        far.join(1, 0);
        far.join(2, 0);
        assertNull(far.pollPair(id -> true, r::get, id -> 100));
        assertEquals(2, far.size());
        assertArrayEquals(new int[] { 1, 2 }, far.pollPair(id -> true, r::get, id -> Elo.window(100_000, 100, 50, 10, 0)));
        // plain FIFO keeps working
        final MatchQueue fifo = new MatchQueue();
        fifo.join(5);
        fifo.join(6);
        assertArrayEquals(new int[] { 5, 6 }, fifo.pollPair(id -> true));
    }

    @Test
    void antiFeed() {
        assertNull(Elo.feedReason(RULES, one("a", "1.1.1.1", "m1"), one("b", "2.2.2.2", "m2"), 0, 60_000, DMG));
        assertEquals("same IP", Elo.feedReason(RULES, one("a", "1.1.1.1", "m1"), one("b", "1.1.1.1", "m2"), 0, 60_000, DMG));
        assertEquals("same HWID", Elo.feedReason(RULES, one("a", "1.1.1.1", "m1"), one("b", "2.2.2.2", "M1"), 0, 60_000, DMG));
        assertEquals("same account", Elo.feedReason(RULES, one("a", null, null), one("A", null, null), 0, 60_000, DMG));
        assertNull(Elo.feedReason(new Elo.FeedRules(false, false, 3, 30, 1), one("a", "1.1.1.1", "m"), one("b", "1.1.1.1", "m"), 0, 60_000, DMG), "checks can be off");
        assertTrue(Elo.feedReason(RULES, one("a", "1", null), one("b", "2", null), 3, 60_000, DMG).startsWith("same opponent"));
        assertNull(Elo.feedReason(RULES, one("a", "1", null), one("b", "2", null), 2, 60_000, DMG));
        assertTrue(Elo.feedReason(RULES, one("a", "1", null), one("b", "2", null), 0, 12_000, DMG).startsWith("too short"));
        assertTrue(Elo.feedReason(RULES, one("a", "1", null), one("b", "2", null), 0, 60_000, new double[] { 900, 0 }).startsWith("no damage"));
        // party: any shared IP across the teams
        final List<Elo.Identity> a = List.of(new Elo.Identity("a1", "1", null), new Elo.Identity("a2", "3", null));
        final List<Elo.Identity> b = List.of(new Elo.Identity("b1", "2", null), new Elo.Identity("b2", "3", null));
        assertEquals("same IP", Elo.feedReason(RULES, a, b, 0, 60_000, DMG));
        assertEquals(Elo.pairKey(a, b), Elo.pairKey(b, a));
    }

    @Test
    void titles() {
        final List<Elo.Tier> tiers = Elo.tiers("1200:Challenger;1600:Gladiator;bad;1400:Duelist;x:y");
        assertEquals(3, tiers.size());
        assertEquals("Gladiator", tiers.get(0).title());
        assertEquals("Arena Champion", Elo.title(true, true, 900, 1, 5, "Arena Champion", "Warlord", tiers));
        assertEquals("Warlord", Elo.title(false, true, 1700, 10, 5, "Arena Champion", "Warlord", tiers));
        assertEquals("Duelist", Elo.title(false, false, 1450, 10, 5, "Arena Champion", "Warlord", tiers));
        assertEquals("", Elo.title(false, false, 1450, 4, 5, "Arena Champion", "Warlord", tiers));
        assertEquals("", Elo.title(false, false, 1100, 10, 5, "Arena Champion", "Warlord", tiers));
        for (Elo.Tier t : Elo.tiers("1:" + "X".repeat(30))) {
            assertTrue(t.title().length() <= 16);
        }
    }

    @Test
    void defaultsAndMigration() throws Exception {
        final String def = Files.readString(Path.of("modules/arena/module.json"), StandardCharsets.UTF_8);
        assertTrue(def.contains("\"RatingStart\": { \"type\": \"int\", \"default\": 1000,"));
        assertTrue(def.contains("\"RatingK\": { \"type\": \"int\", \"default\": 32,"));
        assertTrue(def.contains("\"AntiFeedPairPerDay\": { \"type\": \"int\", \"default\": 3,"));
        final String sql = Files.readString(Path.of("modules/arena/sql/V004__arena_rating.sql"), StandardCharsets.UTF_8);
        for (String c : new String[] { "rating_1x1", "rating_party", "games_1x1", "games_party", "arena_title", "mod_arena_match" }) {
            assertTrue(sql.contains(c), c);
        }
        final String rating = Files.readString(Path.of("modules/arena/src/org/l2start/modules/arena/ArenaRating.java"), StandardCharsets.UTF_8);
        for (String c : new String[] { "mode, finished_at, duration_ms, team_a, team_b, wins_a, wins_b, winner, forfeit, rated, reason, rating_a, rating_b, delta_a, delta_b" }) {
            assertTrue(rating.contains(c));
        }
    }
}
