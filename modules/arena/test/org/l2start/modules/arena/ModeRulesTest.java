package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Arena missions: waves (solo PvE) and free-for-all rules, data and texts. */
class ModeRulesTest {
    private static final Path ROOT = Path.of("").toAbsolutePath();
    private static final Path MOD = ROOT.resolve("modules/arena");

    @Test
    void wavesGrowAndAreCapped() {
        assertEquals(3, ModeRules.waveCount(1, 3, 1, 20));
        assertEquals(4, ModeRules.waveCount(2, 3, 1, 20));
        assertEquals(20, ModeRules.waveCount(100, 3, 1, 20));
        assertEquals(1, ModeRules.waveCount(1, 0, 0, 0));
        assertEquals(1.0, ModeRules.waveMultiplier(1, 10), 1e-9);
        assertEquals(1.5, ModeRules.waveMultiplier(6, 10), 1e-9);
        assertEquals(1.0, ModeRules.waveMultiplier(9, 0), 1e-9);
        final List<Integer> npcs = List.of(1, 2, 3);
        assertEquals(1, ModeRules.waveNpc(npcs, 1, 0));
        assertEquals(2, ModeRules.waveNpc(npcs, 1, 1));
        assertEquals(2, ModeRules.waveNpc(npcs, 2, 0));
        assertThrows(IllegalArgumentException.class, () -> ModeRules.waveNpc(List.of(), 1, 0));
        assertEquals(3, ModeRules.clearedWave(3, true));
        assertEquals(2, ModeRules.clearedWave(3, false));
        assertEquals(0, ModeRules.clearedWave(1, false));
    }

    @Test
    void ffaWinnerByKillsThenDeathsElseDraw() {
        final ModeRules.Score a = new ModeRules.Score(1, "A", 5, 3);
        final ModeRules.Score b = new ModeRules.Score(2, "B", 5, 1);
        final ModeRules.Score c = new ModeRules.Score(3, "C", 2, 0);
        assertEquals(2, ModeRules.winner(List.of(a, b, c)));
        assertEquals(List.of(b, a, c), ModeRules.rank(List.of(a, c, b)));
        assertEquals(-1, ModeRules.winner(List.of(a, new ModeRules.Score(4, "D", 5, 3))), "same kills and deaths = draw");
        assertEquals(-1, ModeRules.winner(List.of(new ModeRules.Score(1, "A", 0, 0), new ModeRules.Score(2, "B", 0, 2))), "nobody scored = draw");
        assertEquals(-1, ModeRules.winner(List.of()));
    }

    @Test
    void ffaAntiFeedFollowsTheAntiFeedToggles() {
        final Elo.Identity x = new Elo.Identity("a", "1.1.1.1", "hw1");
        final Elo.Identity sameIp = new Elo.Identity("b", "1.1.1.1", "hw2");
        final Elo.Identity sameHw = new Elo.Identity("c", "2.2.2.2", "hw1");
        final Elo.Identity other = new Elo.Identity("d", "3.3.3.3", null);
        assertTrue(ModeRules.killCounts(true, true, x, other, false));
        assertFalse(ModeRules.killCounts(true, true, x, sameIp, false));
        assertTrue(ModeRules.killCounts(false, true, x, sameIp, false));
        assertFalse(ModeRules.killCounts(true, true, x, sameHw, false));
        assertTrue(ModeRules.killCounts(true, false, x, sameHw, false));
        assertFalse(ModeRules.killCounts(false, false, x, other, true), "suicide never counts");
        assertTrue(ModeRules.killCounts(true, true, new Elo.Identity("e", null, null), new Elo.Identity("f", null, null), false), "bots (no IP) count");
    }

    @Test
    void ffaQueueStartsFullOrAfterFillTime() {
        assertEquals(ModeRules.Start.WAIT, ModeRules.ffaStart(0, 99_000, 6, 12, 30));
        assertEquals(ModeRules.Start.START, ModeRules.ffaStart(12, 0, 6, 12, 30));
        assertEquals(ModeRules.Start.WAIT, ModeRules.ffaStart(7, 29_000, 6, 12, 30));
        assertEquals(ModeRules.Start.START, ModeRules.ffaStart(7, 30_000, 6, 12, 30));
        assertEquals(ModeRules.Start.FILL_BOTS, ModeRules.ffaStart(1, 30_000, 6, 12, 30));
        assertEquals(5, ModeRules.botsToAdd(1, 6, 0, 18));
        assertEquals(2, ModeRules.botsToAdd(1, 6, 16, 18), "global bot cap");
        assertEquals(0, ModeRules.botsToAdd(1, 6, 18, 18));
        assertEquals(0, ModeRules.botsToAdd(7, 6, 0, 18));
    }

    @Test
    void randomSpawnsStayInsideEveryMap() throws Exception {
        final ArenaMaps maps = ArenaMaps.load(MOD.resolve("data/maps.xml"), ArenaRules.parsePoint("148700,46703,-3414,0"), ArenaRules.parsePoint("150250,46714,-3414,32768"));
        final Random rnd = new Random(3);
        for (String id : maps.ids()) {
            final ArenaMaps.ArenaMap m = maps.get(id);
            for (int i = 0; i < 500; i++) {
                final ArenaRules.Point p = ModeRules.randomPoint(m, 200, rnd);
                assertTrue(m.inside(p.x(), p.y(), p.z()), id + " " + p);
            }
        }
    }

    @Test
    void configMigrationAndTexts() throws IOException {
        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        for (String k : List.of("WavesEnabled", "WavesNpcs", "WavesBaseCount", "WavesCountStep", "WavesMaxMobs", "WavesStatStepPercent", "WavesSeconds", "WavesBreakSeconds", "WavesStartSeconds", "WavesMap", "WavesMaxRuns",
            "FfaEnabled", "FfaMin", "FfaMax", "FfaFillSeconds", "FfaSeconds", "FfaRespawnSeconds", "FfaCountdownSeconds", "FfaMap", "FfaMaxGames")) {
            assertTrue(json.contains("\"" + k + "\": {"), k);
        }
        assertTrue(json.contains("\"WavesSeconds\": { \"type\": \"int\", \"default\": 120,"));
        assertTrue(json.contains("\"WavesBreakSeconds\": { \"type\": \"int\", \"default\": 20,"));
        assertTrue(json.contains("\"FfaMin\": { \"type\": \"int\", \"default\": 6,"));
        assertTrue(json.contains("\"FfaMax\": { \"type\": \"int\", \"default\": 12,"));
        assertTrue(json.contains("\"FfaSeconds\": { \"type\": \"int\", \"default\": 300,"));
        assertTrue(json.contains("\"FfaRespawnSeconds\": { \"type\": \"int\", \"default\": 5,"));
        assertTrue(json.contains("\"FfaFillSeconds\": { \"type\": \"int\", \"default\": 30,"));
        final String sql = Files.readString(MOD.resolve("sql/V006__arena_missions.sql"), StandardCharsets.UTF_8);
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS mod_arena_waves"));
        for (String c : List.of("ffa_games", "ffa_wins", "ffa_kills", "ffa_deaths")) {
            assertTrue(sql.contains(c), c);
        }
        assertTrue(Files.readString(MOD.resolve("sql/remove.sql"), StandardCharsets.UTF_8).contains("mod_arena_waves"));
        // wave monsters exist as level 76+ Monster templates
        final Matcher m = Pattern.compile("\"WavesNpcs\": \\{ \"type\": \"list\", \"default\": \"([^\"]*)\"").matcher(json);
        assertTrue(m.find());
        final StringBuilder npcs = new StringBuilder();
        try (var files = Files.list(ROOT.resolve("core/dist/game/data/stats/npcs"))) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
                npcs.append(Files.readString(f, StandardCharsets.UTF_8));
            }
        }
        for (String id : m.group(1).split(",")) {
            final Matcher n = Pattern.compile("<npc id=\"" + id.trim() + "\" level=\"(\\d+)\" type=\"(\\w+)\"").matcher(npcs);
            assertTrue(n.find(), "npc " + id);
            assertEquals("Monster", n.group(2), "npc " + id);
            assertTrue(Integer.parseInt(n.group(1)) >= 76, "npc " + id);
        }
        for (String lang : List.of("ru", "en")) {
            final Properties p = new Properties();
            try (var r = Files.newBufferedReader(MOD.resolve("i18n/messages_" + lang + ".properties"), StandardCharsets.UTF_8)) {
                p.load(r);
            }
            for (String k : List.of("arena.mode.busy", "arena.waves.start", "arena.waves.wave", "arena.waves.cleared", "arena.waves.end", "arena.waves.top", "arena.waves.own", "arena.ffa.joined", "arena.ffa.start", "arena.ffa.go", "arena.ffa.kill", "arena.ffa.feed", "arena.ffa.board", "arena.ffa.winner", "arena.ffa.draw")) {
                assertNotNull(p.getProperty(k), lang + " " + k);
            }
        }
        final String html = Files.readString(MOD.resolve("data/html/95100.htm"), StandardCharsets.UTF_8);
        assertTrue(html.contains("_arena waves\"") && html.contains("_arena ffa\"") && html.contains("_arena wavestop\""));
    }

    @Test
    void modesExcludeEachOther() throws IOException {
        final String matches = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaMatches.java"), StandardCharsets.UTF_8);
        assertTrue(matches.contains("return readyBase(p) && !otherMode.test(p);"), "1x1/party queues refuse players of a mission");
        final String waves = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaWaves.java"), StandardCharsets.UTF_8);
        assertTrue(waves.contains("matches.inMatch(p) || matches.queuedAnywhere(p) || ffa.involved(p)"));
        final String ffa = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaFfa.java"), StandardCharsets.UTF_8);
        assertTrue(ffa.contains("matches.inMatch(p) || matches.queuedAnywhere(p) || waves.active(p)"));
    }

    @Test
    void groupWavesScaleWithParticipants() {
        assertEquals(3, ModeRules.groupWaveCount(3, 1, 60, 40));
        assertEquals(5, ModeRules.groupWaveCount(3, 2, 60, 40));
        assertEquals(10, ModeRules.groupWaveCount(3, 5, 60, 40));
        assertEquals(40, ModeRules.groupWaveCount(20, 9, 60, 40), "capped");
    }

    @Test
    void waveMixHasMeleeArchersAndMages() {
        final List<Integer> melee = List.of(1, 2);
        final List<Integer> archers = List.of(10);
        final List<Integer> mages = List.of(20);
        final List<Integer> mix = ModeRules.mixOrder(melee, archers, mages, 3, 1, 1, 1);
        long a = mix.stream().filter(i -> i == 10).count();
        long g = mix.stream().filter(i -> i == 20).count();
        long m = mix.size() - a - g;
        assertEquals(3 * a, m, "3 melee per archer");
        assertEquals(a, g);
        final List<Integer> noRanged = ModeRules.mixOrder(melee, List.of(), List.of(), 3, 1, 1, 2);
        assertTrue(noRanged.stream().allMatch(i -> i < 10));
        assertTrue(ModeRules.mixOrder(List.of(), List.of(), List.of(), 3, 1, 1, 1).isEmpty());
    }

    @Test
    void fixes2ConfigAndMigration() throws IOException {
        final String cfg = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        for (String k : List.of("WavesNpcsMelee", "WavesNpcsArcher", "WavesNpcsMage", "WavesMixMelee", "WavesMixArcher", "WavesMixMage", "WavesExtraPerParticipantPercent", "WavesReviveOnBreak")) {
            assertTrue(cfg.contains(String.valueOf((char) 34) + k + (char) 34), k);
        }
        final String sql = Files.readString(MOD.resolve("sql/V007__arena_waves_group.sql"), StandardCharsets.UTF_8);
        assertTrue(sql.contains("group_best_wave"));
        final String matches = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaMatches.java"), StandardCharsets.UTF_8);
        assertTrue(matches.contains("instance.setEjectTime(0)"), "dead fighters are not ejected from the match instance");
        assertTrue(matches.contains("brought back"), "a fighter taken out of the instance returns");
    }
}
