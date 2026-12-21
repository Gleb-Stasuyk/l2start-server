package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;

/** Loadouts against the stock Interlude data (core/dist/game/data). Runs from the repository root. */
class LoadoutsTest {
    private static final Path DATA = Path.of("").toAbsolutePath().resolve("core/dist/game/data");
    private static final Pattern ITEM = Pattern.compile("<item id=\"(\\d+)\"[^>]*>(.*?)</item>", Pattern.DOTALL);
    private static final Pattern SKILL = Pattern.compile("<skill id=\"(\\d+)\" levels=\"(\\d+)\"");
    private static final Map<Integer, String> ITEMS = new HashMap<>();
    private static final Map<Integer, Integer> SKILLS = new HashMap<>();

    @BeforeAll
    static void load() throws IOException {
        try (Stream<Path> files = Files.list(DATA.resolve("stats/items"))) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
                final Matcher m = ITEM.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) {
                    ITEMS.put(Integer.parseInt(m.group(1)), m.group(2));
                }
            }
        }
        try (Stream<Path> files = Files.list(DATA.resolve("stats/skills"))) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
                final Matcher m = SKILL.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) {
                    SKILLS.put(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
                }
            }
        }
    }

    private static String set(String body, String name) {
        final Matcher m = Pattern.compile("<set name=\"" + name + "\" val=\"([^\"]+)\"").matcher(body);
        return m.find() ? m.group(1) : "";
    }

    @Test
    void all31ThirdProfessionsHaveANameKitsAndTheRightRace() {
        assertEquals(31, Loadouts.classes().size());
        final Set<Integer> byRace = new HashSet<>();
        for (String race : List.of("HUMAN", "ELF", "DARK_ELF", "ORC", "DWARF")) {
            for (int id : Loadouts.classesOfRace(race)) {
                final PlayerClass pc = PlayerClass.getPlayerClass(id);
                assertNotNull(pc, "class " + id);
                assertEquals(3, pc.level(), Loadouts.name(id) + " is not a 3rd profession");
                assertEquals(race, pc.getRace().name(), Loadouts.name(id));
                assertTrue(byRace.add(id));
            }
        }
        assertEquals(Loadouts.classes(), byRace);
        for (int id : Loadouts.classes()) {
            final int n = Loadouts.kits(id).size();
            assertTrue((n >= 2) && (n <= 3), Loadouts.name(id) + ": " + n + " kits");
            assertEquals(PlayerClass.getPlayerClass(id).isMage(), Loadouts.profile(id) == Loadouts.Profile.MAGE, Loadouts.name(id) + " buff profile");
        }
        assertTrue(Loadouts.classesOfRace("KAMAEL").isEmpty());
    }

    @Test
    void everyKitIsAFullSGradeSetThatFitsTheBody() {
        for (int classId : Loadouts.classes()) {
            for (Loadouts.Kit k : Loadouts.kits(classId)) {
                final Map<String, Integer> slots = new HashMap<>();
                for (int id : k.items()) {
                    final String body = ITEMS.get(id);
                    assertNotNull(body, k.name() + ": item " + id + " does not exist");
                    assertEquals("S", set(body, "crystal_type"), k.name() + ": item " + id + " is not S-grade");
                    slots.merge(set(body, "bodypart"), 1, Integer::sum);
                }
                final String weaponSlot = set(ITEMS.get(k.weapon()), "bodypart");
                assertTrue(weaponSlot.equals("rhand") || weaponSlot.equals("lrhand"), k.name());
                if (k.shield() > 0) {
                    assertEquals("rhand", weaponSlot, k.name() + ": shield with a two-handed weapon");
                }
                assertEquals(2, slots.get("rear;lear"), k.name() + " earrings");
                assertEquals(2, slots.get("rfinger;lfinger"), k.name() + " rings");
                assertEquals(1, slots.get("neck"), k.name() + " necklace");
                assertEquals(1, slots.get("head"), k.name() + " helmet");
                assertEquals(1, slots.get("gloves"), k.name() + " gloves");
                assertEquals(1, slots.get("feet"), k.name() + " boots");
                if (Loadouts.archer(classId)) {
                    assertEquals("BOW", set(ITEMS.get(k.weapon()), "weapon_type"), k.name());
                }
            }
        }
    }

    @Test
    void shotsAndBuffsExistInTheStockData() {
        assertTrue(ITEMS.get(Loadouts.SOULSHOT_S).contains("SOULSHOT") || ITEMS.containsKey(Loadouts.SOULSHOT_S));
        assertTrue(ITEMS.containsKey(Loadouts.BLESSED_SPIRITSHOT_S));
        assertTrue(ITEMS.containsKey(Loadouts.SHINING_ARROW));
        for (Loadouts.Profile p : Loadouts.Profile.values()) {
            final Set<Integer> seen = new HashSet<>();
            for (int[] b : Loadouts.buffs(p)) {
                assertTrue(SKILLS.containsKey(b[0]), p + ": skill " + b[0] + " missing");
                assertTrue(SKILLS.get(b[0]) >= b[1], p + ": skill " + b[0] + " has no level " + b[1]);
                assertTrue(seen.add(b[0]), p + ": skill " + b[0] + " twice");
            }
        }
    }

    @Test
    void issuedItemsCoverGearShotsAndArrowsButNothingElse() {
        final Set<Integer> issued = Loadouts.issuedItems();
        assertTrue(issued.contains(Loadouts.SOULSHOT_S) && issued.contains(Loadouts.SHINING_ARROW) && issued.contains(Loadouts.SHIELD));
        assertFalse(issued.contains(57), "adena must not be an arena item");
        assertFalse(Loadouts.gearItems().contains(Loadouts.SOULSHOT_S));
        assertTrue(issued.containsAll(Loadouts.gearItems()));
    }
}
