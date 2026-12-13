package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.xml.XMLConstants;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;

import org.junit.jupiter.api.Test;

/** Data of the arena module and of the arena server profile (docker/overrides/arena). Runs from the repository root. */
class ArenaDataTest {
    private static final Path ROOT = Path.of("").toAbsolutePath();
    private static final Path MOD = ROOT.resolve("modules/arena");
    private static final Path XSD = ROOT.resolve("core/dist/game/data/xsd");
    private static final Path OVR = ROOT.resolve("docker/overrides/arena/game/config");
    private static final Pattern NPC_ID = Pattern.compile("<npc id=\"(\\d+)\"");
    private static final Pattern XYZ = Pattern.compile("x=\"(-?\\d+)\" y=\"(-?\\d+)\" z=\"(-?\\d+)\"");
    private static final Pattern SCHEMA = Pattern.compile("noNamespaceSchemaLocation=\"([^\"]+)\"");

    private static void validate(Path xml, String xsd) throws Exception {
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(XSD.resolve(xsd).toFile()).newValidator().validate(new StreamSource(xml.toFile()));
    }

    private static List<Integer> ids(Path xml) throws IOException {
        final List<Integer> out = new ArrayList<>();
        final Matcher m = NPC_ID.matcher(Files.readString(xml, StandardCharsets.UTF_8));
        while (m.find()) {
            out.add(Integer.parseInt(m.group(1)));
        }
        return out;
    }

    private static Properties ini(Path file) throws IOException {
        final Properties p = new Properties();
        try (var r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    @Test
    void npcAndSpawnFilesAreValidAndInsideTheReservedBlock() throws Exception {
        final Path npcs = MOD.resolve("data/npcs/95100-arena.xml");
        final Path spawns = MOD.resolve("data/spawns/arena.xml");
        validate(npcs, "npcs.xsd");
        validate(spawns, "spawns.xsd");
        final List<Integer> all = new ArrayList<>(ids(npcs));
        all.addAll(ids(spawns));
        assertFalse(all.isEmpty());
        for (int id : all) {
            assertTrue((id >= 95100) && (id <= 95199), "id outside arena block 95100-95199: " + id);
        }
        assertTrue(Files.isRegularFile(MOD.resolve("data/html/95100.htm")));
        assertTrue(ids(npcs).contains(ArenaModule.MANAGER_NPC_ID));
    }

    @Test
    void lobbyNpcAndLobbyPointAreInTheColiseumPeaceZone() throws Exception {
        // colosseum_peace1 (data/zones/peace.xml): x 147078..148047, y 46196..47258, z -3468..-3268
        final Matcher m = XYZ.matcher(Files.readString(MOD.resolve("data/spawns/arena.xml"), StandardCharsets.UTF_8));
        assertTrue(m.find());
        assertInPeace1(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
        final String def = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        final Matcher lm = Pattern.compile("\"Lobby\": \\{[^}]*\"default\": \"([^\"]+)\"").matcher(def);
        assertTrue(lm.find());
        final ArenaRules.Point lobby = ArenaRules.parsePoint(lm.group(1));
        assertInPeace1(lobby.x(), lobby.y(), lobby.z());
        final Properties start = ini(OVR.resolve("Custom/StartingLocation.ini"));
        assertEquals("True", start.getProperty("CustomStartingLocation"));
        assertEquals(lobby.x(), Integer.parseInt(start.getProperty("CustomStartingLocX")));
        assertEquals(lobby.y(), Integer.parseInt(start.getProperty("CustomStartingLocY")));
        assertEquals(lobby.z(), Integer.parseInt(start.getProperty("CustomStartingLocZ")));
    }

    private static void assertInPeace1(int x, int y, int z) {
        assertTrue((x >= 147078) && (x <= 148047) && (y >= 46196) && (y <= 47258) && (z >= -3468) && (z <= -3268), x + "," + y + "," + z);
    }

    @Test
    void arenaProfileTurnsTheModuleOnAndKeepsTheServerLean() throws Exception {
        final Properties mods = ini(OVR.resolve("modules.local.ini"));
        assertEquals("on", mods.getProperty("arena"));
        // stage E6: bots-core (Lean) and the basic brain are on for the arena bot opponents
        for (String on : new String[] { "bots-core", "bots-brain-basic" }) {
            assertEquals("on", mods.getProperty(on), on);
        }
        for (String off : new String[] { "bots-olympiad", "economy-market", "town-buffer", "rates-floating", "world-info", "stock-npcs", "starter-kit" }) {
            assertEquals("off", mods.getProperty(off), off);
        }
        final Properties player = ini(OVR.resolve("Player.ini"));
        assertEquals("80", player.getProperty("StartingLevel"));
        assertEquals("0", player.getProperty("DeathPenaltyChance"));
        assertEquals("False", player.getProperty("Delevel"));
        final Properties rates = ini(OVR.resolve("Rates.ini"));
        assertEquals("0", rates.getProperty("RateXp"));
        assertEquals("0", rates.getProperty("RateSp"));
        // module is off everywhere else
        assertTrue(Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8).contains("\"defaultEnabled\": { \"solo\": false, \"online\": false }"));
    }

    @Test
    void schemaLocationsOfAllModuleDataResolveInTheDeployedLayout() throws IOException {
        // Deployed: /opt/l2/game/modules/<id>/data/<kind>/<file>.xml, xsd in /opt/l2/game/data/xsd (= core/dist/game here).
        final Path game = ROOT.resolve("core/dist/game");
        final List<String> bad = new ArrayList<>();
        for (Path base : List.of(ROOT.resolve("modules"), ROOT.resolve("platform/test/fixtures/modules"))) {
            try (Stream<Path> files = Files.walk(base)) {
                for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml") && base.relativize(p).getNameCount() > 2 && base.relativize(p).getName(1).toString().equals("data"))::iterator) {
                    final Matcher m = SCHEMA.matcher(Files.readString(f, StandardCharsets.UTF_8));
                    if (m.find()) {
                        final Path deployed = game.resolve("modules").resolve(base.relativize(f));
                        if (!Files.isRegularFile(deployed.getParent().resolve(m.group(1)).normalize())) {
                            bad.add(ROOT.relativize(f) + " -> " + m.group(1));
                        }
                    }
                }
            }
        }
        assertTrue(bad.isEmpty(), "xsd not found from the deployed path: " + bad);
    }
}
