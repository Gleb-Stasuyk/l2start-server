package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

class BotRulesTest {
    @Test
    void classPoolSkipsHealersAndKeepsToArenaClasses() {
        final List<Integer> all = BotRules.pool("", Loadouts.classes());
        assertFalse(all.isEmpty());
        for (int id : BotRules.SUPPORT) {
            assertFalse(all.contains(id), "support " + id);
        }
        assertTrue(Loadouts.classes().containsAll(all));
        assertEquals(List.of(92, 93), BotRules.pool("93, 92;bad 9999", Loadouts.classes()));
        assertEquals(all, BotRules.pool("9999", Loadouts.classes()), "nothing valid = default pool");
        for (int id : all) {
            assertFalse(Loadouts.kits(id).isEmpty(), "every bot class has an arena set: " + id);
        }
    }

    @Test
    void teamsHaveTheSizeATankAndACaster() {
        final List<Integer> pool = BotRules.pool("", Loadouts.classes());
        final Random rnd = new Random(7);
        for (int n = 1; n <= 9; n++) {
            final List<Integer> t = BotRules.team(n, pool, rnd);
            assertEquals(n, t.size());
            assertTrue(pool.containsAll(t));
            if (n >= 3) {
                assertTrue(t.stream().anyMatch(BotRules.TANKS::contains), "tank in " + t);
                assertTrue(t.stream().anyMatch(BotRules.CASTERS::contains), "caster in " + t);
            }
        }
        assertEquals(3, BotRules.team(3, List.of(92), rnd).size());
        assertTrue(BotRules.team(2, List.of(), rnd).isEmpty());
    }

    @Test
    void partyOfFiveGetsAHealerThenATankAndACaster() {
        final List<Integer> pool = BotRules.pool("", Loadouts.classes());
        final Random rnd = new Random(3);
        final List<Integer> small = BotRules.partyBots(2, 4, pool, rnd);
        assertEquals(2, small.size());
        assertTrue(small.stream().noneMatch(id -> contains(BotRules.HEALERS, id)));
        final List<Integer> full = BotRules.partyBots(8, 9, pool, rnd);
        assertEquals(8, full.size());
        assertTrue(contains(BotRules.HEALERS, full.get(0)));
        assertTrue(full.stream().anyMatch(BotRules.TANKS::contains));
        assertTrue(full.stream().anyMatch(BotRules.CASTERS::contains));
        assertTrue(BotRules.partyBots(0, 9, pool, rnd).isEmpty());
    }

    @Test
    void defensePoolExcludesSummoners() {
        final List<Integer> pool = BotRules.defensePool("", Loadouts.classes());
        assertFalse(pool.isEmpty());
        for (int id : BotRules.SUMMONERS) {
            assertFalse(pool.contains(id), "summoner " + id + " must stay out of Defense bot pool");
            assertTrue(Loadouts.classes().contains(id), "live players may still pick summoner " + id);
        }
        assertTrue(BotRules.pool("", Loadouts.classes()).stream().anyMatch(BotRules.SUMMONERS::contains),
            "PvP pool may still list summoners");
        assertEquals(Set.of(96, 104, 111), BotRules.SUMMONERS);
    }

    @Test
    void defenseBotsSeatCardinalBdSwsPpThenDpsWithoutSummoners() {
        final List<Integer> pool = BotRules.defensePool("", Loadouts.classes());
        final Random rnd = new Random(11);
        assertEquals(List.of(BotRules.CARDINAL), BotRules.defenseBots(1, 2, pool, rnd));
        assertEquals(List.of(BotRules.CARDINAL, BotRules.SPECTRAL_DANCER), BotRules.defenseBots(2, 3, pool, rnd));
        assertEquals(List.of(BotRules.CARDINAL, BotRules.SPECTRAL_DANCER, BotRules.SWORD_MUSE), BotRules.defenseBots(3, 4, pool, rnd));
        final List<Integer> four = BotRules.defenseBots(4, 5, pool, rnd);
        assertEquals(List.of(BotRules.CARDINAL, BotRules.SPECTRAL_DANCER, BotRules.SWORD_MUSE, BotRules.HIEROPHANT), four);
        final List<Integer> full = BotRules.defenseBots(8, 9, pool, rnd);
        assertEquals(8, full.size());
        assertEquals(BotRules.CARDINAL, full.get(0));
        assertEquals(BotRules.SPECTRAL_DANCER, full.get(1));
        assertEquals(BotRules.SWORD_MUSE, full.get(2));
        assertEquals(BotRules.HIEROPHANT, full.get(3));
        assertEquals(1, full.stream().filter(id -> id == BotRules.CARDINAL).count());
        assertTrue(full.stream().anyMatch(BotRules.TANKS::contains));
        assertTrue(full.stream().anyMatch(BotRules.DEFENSE_CASTERS::contains));
        assertTrue(full.stream().noneMatch(BotRules.SUMMONERS::contains));
        assertEquals(full.size(), full.stream().distinct().count(), "bot goals must be unique: " + full);
        assertTrue(BotRules.defenseBots(0, 9, pool, rnd).isEmpty());
        assertEquals(97, BotRules.CARDINAL);
        assertEquals(107, BotRules.SPECTRAL_DANCER);
        assertEquals(100, BotRules.SWORD_MUSE);
        assertEquals(98, BotRules.HIEROPHANT);
        assertTrue(Loadouts.classes().containsAll(List.of(97, 107, 100, 98)));
        assertTrue(Loadouts.kits(BotRules.CARDINAL).stream().allMatch(k -> k.armor() == Loadouts.Armor.ROBE));
        assertTrue(Loadouts.kits(BotRules.HIEROPHANT).stream().allMatch(k -> k.armor() == Loadouts.Armor.ROBE));
    }

    @Test
    void defenseBotsSkipTakenPlayerGoalsAndStayUnique() {
        final List<Integer> pool = BotRules.defensePool("", Loadouts.classes());
        final Random rnd = new Random(19);
        final List<Integer> withoutCardinal = BotRules.defenseBots(4, 5, pool, Set.of(BotRules.CARDINAL), rnd);
        assertEquals(4, withoutCardinal.size());
        assertFalse(withoutCardinal.contains(BotRules.CARDINAL), "player Cardinal → skip bot Cardinal: " + withoutCardinal);
        assertEquals(BotRules.SPECTRAL_DANCER, withoutCardinal.get(0));
        assertEquals(withoutCardinal.size(), withoutCardinal.stream().distinct().count());
        for (int seed = 0; seed < 40; seed++) {
            final List<Integer> t = BotRules.defenseBots(8, 9, pool, Set.of(BotRules.CARDINAL, 90), new Random(seed));
            assertEquals(t.size(), t.stream().distinct().count(), "seed " + seed + " " + t);
            assertFalse(t.contains(BotRules.CARDINAL), "seed " + seed);
            assertFalse(t.contains(90), "seed " + seed + " tank taken by player");
            assertTrue(t.stream().noneMatch(BotRules.SUMMONERS::contains));
        }
    }

    private static boolean contains(int[] ids, int id) {
        for (int n : ids) {
            if (n == id) {
                return true;
            }
        }
        return false;
    }

    @Test
    void reactionAndHesitation() {
        assertFalse(BotRules.acts(false, 10_000, 0, 1500, 0), "not in a round");
        assertFalse(BotRules.acts(true, 1_000, 0, 1500, 0), "reaction time");
        assertTrue(BotRules.acts(true, 2_000, 0, 1500, 0));
        assertFalse(BotRules.acts(true, 2_000, 0, 1500, 3_000), "hesitating");
        assertTrue(BotRules.acts(true, 3_000, 0, 1500, 3_000));
    }

    @Test
    void countersDefaultsMigrationAndNeverRated() throws Exception {
        assertEquals("bot_wins", ArenaMatches.botColumn(0, 0));
        assertEquals("bot_losses", ArenaMatches.botColumn(1, 0));
        assertEquals("bot_draws", ArenaMatches.botColumn(MatchScore.TIE, 0));
        final String def = Files.readString(Path.of("modules/arena/module.json"), StandardCharsets.UTF_8);
        assertTrue(def.contains("\"BotsEnabled\": { \"type\": \"bool\", \"default\": true,"));
        assertTrue(def.contains("\"BotFillSeconds\": { \"type\": \"int\", \"default\": 30,"));
        assertTrue(def.contains("\"id\": \"bots-core\", \"version\": \"^0.8.0\", \"optional\": true"));
        final String sql = Files.readString(Path.of("modules/arena/sql/V005__arena_bots.sql"), StandardCharsets.UTF_8);
        for (String c : new String[] { "bot_wins", "bot_losses", "bot_draws", "mod_arena_match", "bot TINYINT" }) {
            assertTrue(sql.contains(c), c);
        }
        final String rating = Files.readString(Path.of("modules/arena/src/org/l2start/modules/arena/ArenaRating.java"), StandardCharsets.UTF_8);
        assertTrue(rating.contains("final String reason = bot ? \"bot\" :"), "bot matches are never rated");
        final String ini = Files.readString(Path.of("docker/overrides/arena/game/config/modules/bots-core.ini"), StandardCharsets.UTF_8);
        assertTrue(ini.contains("Lean = true") && ini.contains("Presence = manual") && ini.contains("RestoreOnStart = false"));
        // bots-core marks are read by the world view (olympiad fight AI reused)
        final String view = Files.readString(Path.of("modules/bots-core/src/org/l2start/bots/core/MobiusWorldView.java"), StandardCharsets.UTF_8);
        assertTrue(view.contains("ArenaFightBoard.get(p.getObjectId())"));
        assertEquals(Set.of(97, 98, 105, 112), BotRules.SUPPORT);
        assertEquals(Set.of(96, 104, 111), BotRules.SUMMONERS);
    }
}
