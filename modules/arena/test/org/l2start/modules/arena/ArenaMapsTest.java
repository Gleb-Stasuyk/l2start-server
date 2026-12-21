package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Arena maps: data/maps.xml parses, every map fits 9 vs 9 inside its bounds, pools, no repeat, i18n names. */
class ArenaMapsTest {
    private static final Path MOD = Path.of("").toAbsolutePath().resolve("modules/arena");
    private static final ArenaRules.Point A = ArenaRules.parsePoint("148700,46703,-3414,0");
    private static final ArenaRules.Point B = ArenaRules.parsePoint("150250,46714,-3414,32768");

    private static ArenaMaps real() throws Exception {
        return ArenaMaps.load(MOD.resolve("data/maps.xml"), A, B);
    }

    private static String defaultOf(String key) throws Exception {
        final Matcher m = Pattern.compile("\"" + key + "\": \\{ \"type\": \"list\", \"default\": \"([^\"]*)\"").matcher(Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8));
        assertTrue(m.find(), key + " in module.json");
        return m.group(1);
    }

    @Test
    void realMapsLoadAndFitNineVsNine() throws Exception {
        final ArenaMaps maps = real();
        assertEquals(List.of("coliseum", "heretic", "necro_sacrifice", "sepulcher", "rift"), new ArrayList<>(maps.ids()));
        for (String id : maps.ids()) {
            assertEquals(List.of(), ArenaMaps.check(maps.get(id)), id);
        }
        assertTrue(maps.get("coliseum").zoneBounds());
        assertEquals(A, maps.get("coliseum").a());
    }

    @Test
    void defaultPoolsAreKnownMaps() throws Exception {
        final ArenaMaps maps = real();
        final List<String> unknown = new ArrayList<>();
        assertEquals(5, maps.pool(List.of(defaultOf("PartyMaps").split(",")), unknown).size());
        assertEquals(List.of("coliseum"), maps.pool(List.of(defaultOf("OneVsOneMaps").split(",")), unknown));
        assertEquals(List.of(), unknown);
        assertEquals(List.of("rift", "heretic"), maps.pool(List.of(" Rift ", "heretic", "rift", "", "toi"), unknown));
        assertEquals(List.of("toi"), unknown);
    }

    @Test
    void coliseumKeepsTheOldStartLine() throws Exception {
        final ArenaMaps.ArenaMap c = real().get("coliseum");
        // the old engine put member i at StartA.y + memberOffset(i); across an x-axis line the new one does the same
        for (int i = 0; i < 9; i++) {
            final ArenaRules.Point p = c.member(0, i);
            assertTrue(Math.abs(A.x() - p.x()) <= 5, "x of " + i); // StartB is 11 off in y: the line is tilted by under half a degree
            assertTrue(Math.abs((A.y() + ArenaMatches.memberOffset(i)) - p.y()) <= 2, "y of " + i);
        }
        assertEquals(0, c.member(0, 0).heading() >> 8);
        assertTrue(Math.abs(c.member(1, 0).heading() - 32768) < 200);
    }

    @Test
    void teamsFaceEachOther() throws Exception {
        final ArenaMaps.ArenaMap h = real().get("heretic");
        assertEquals(16384, h.member(0, 0).heading());
        assertEquals(49152, h.member(1, 0).heading());
        // the hall runs along y, so team mates spread along x
        assertEquals(h.a().y(), h.member(0, 3).y());
        assertNotEquals(h.a().x(), h.member(0, 3).x());
    }

    @Test
    void pickAvoidsTheLastMapWhenItCan() {
        final Random rnd = new Random(7);
        final List<String> pool = List.of("coliseum", "heretic", "rift");
        for (int i = 0; i < 200; i++) {
            final String id = ArenaMaps.pick(pool, Set.of("heretic", "rift"), rnd);
            assertEquals("coliseum", id);
        }
        assertEquals("rift", ArenaMaps.pick(List.of("rift"), Set.of("rift"), rnd));
        assertEquals("coliseum", ArenaMaps.pick(List.of(), Set.of(), rnd));
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            seen.add(ArenaMaps.pick(pool, Set.of(), rnd));
        }
        assertEquals(3, seen.size());
    }

    @Test
    void badDataIsRefused() {
        final String noColiseum = "<maps><map id=\"x\"><a x=\"0\" y=\"0\" z=\"0\"/><b x=\"900\" y=\"0\" z=\"0\"/><bounds xMin=\"-100\" xMax=\"1000\" yMin=\"-500\" yMax=\"500\" zMin=\"-10\" zMax=\"10\"/></map></maps>";
        assertThrows(IllegalArgumentException.class, () -> ArenaMaps.load(new ByteArrayInputStream(noColiseum.getBytes(StandardCharsets.UTF_8)), A, B));
        final String badBounds = "<maps><map id=\"coliseum\"><bounds xMin=\"5\" xMax=\"1\" yMin=\"0\" yMax=\"1\" zMin=\"0\" zMax=\"1\"/></map></maps>";
        assertThrows(IllegalArgumentException.class, () -> ArenaMaps.load(new ByteArrayInputStream(badBounds.getBytes(StandardCharsets.UTF_8)), A, B));
        final ArenaMaps.ArenaMap tight = new ArenaMaps.ArenaMap("tight", new ArenaRules.Point(0, 0, 0, 0), new ArenaRules.Point(900, 0, 0, 0), -100, 1000, -200, 200, -10, 10, 80, false);
        assertTrue(!ArenaMaps.check(tight).isEmpty(), "9 members at spacing 80 do not fit 400 wide");
    }

    @Test
    void everyMapHasRuAndEnNames() throws Exception {
        final ArenaMaps maps = real();
        for (String lang : List.of("ru", "en")) {
            final Properties p = new Properties();
            try (var r = Files.newBufferedReader(MOD.resolve("i18n/messages_" + lang + ".properties"), StandardCharsets.UTF_8)) {
                p.load(r);
            }
            assertNotNull(p.getProperty("arena.map"), lang);
            assertNotNull(p.getProperty("arena.map.bounds"), lang);
            for (String id : maps.ids()) {
                assertNotNull(p.getProperty("arena.map." + id), lang + " name of " + id);
            }
        }
    }
}
