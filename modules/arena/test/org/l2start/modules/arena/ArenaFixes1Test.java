package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Arena fixes 1: class skills after a class change, the free shop, bot allies, shot amounts. */
class ArenaFixes1Test {
    private static final Path ROOT = Path.of("").toAbsolutePath();
    private static final Path MOD = ROOT.resolve("modules/arena");
    private static final Path TREES = ROOT.resolve("core/dist/game/data/stats/players/skillTrees");
    private static final Path ITEMS = ROOT.resolve("core/dist/game/data/stats/items");

    /** skill tree entry: id, level, getLevel, learnable (npc or autoGet), needs an item (spellbook). */
    private record Entry(int id, int level, int getLevel, boolean learnable, boolean item) {
    }

    private static final Map<Integer, List<Entry>> TREE = new HashMap<>();
    private static final Map<Integer, Integer> PARENT = new HashMap<>();
    private static final Map<Integer, String[]> ITEM = new HashMap<>(); // id -> type, name, body

    @BeforeAll
    static void load() throws IOException {
        final Pattern tree = Pattern.compile("<skillTree type=\"classSkillTree\" classId=\"(\\d+)\"(?: parentClassId=\"(\\d+)\")?>(.*?)</skillTree>", Pattern.DOTALL);
        final Pattern skill = Pattern.compile("<skill ([^>]*?)(/>|>(.*?)</skill>)", Pattern.DOTALL);
        try (Stream<Path> files = Files.walk(TREES)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
                final Matcher t = tree.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (t.find()) {
                    final int c = Integer.parseInt(t.group(1));
                    if (t.group(2) != null) {
                        PARENT.put(c, Integer.parseInt(t.group(2)));
                    }
                    final List<Entry> list = TREE.computeIfAbsent(c, k -> new ArrayList<>());
                    final Matcher s = skill.matcher(t.group(3));
                    while (s.find()) {
                        final String a = s.group(1);
                        list.add(new Entry(attr(a, "skillId"), attr(a, "skillLevel"), attr(a, "getLevel"), a.contains("learnedByNpc=\"true\"") || a.contains("autoGet=\"true\""), (s.group(3) != null) && s.group(3).contains("<item")));
                    }
                }
            }
        }
        final Pattern item = Pattern.compile("<item id=\"(\\d+)\" type=\"(\\w+)\" name=\"([^\"]*)\"[^>]*>(.*?)</item>", Pattern.DOTALL);
        try (Stream<Path> files = Files.list(ITEMS)) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
                final Matcher m = item.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) {
                    ITEM.put(Integer.parseInt(m.group(1)), new String[] { m.group(2), m.group(3), m.group(4) });
                }
            }
        }
    }

    private static int attr(String attrs, String name) {
        final Matcher m = Pattern.compile(name + "=\"(-?\\d+)\"").matcher(attrs);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    /** Same walk as SkillTreeData.getAllAvailableSkills: the class tree with its parents, level 1 first, then +1 each pass. */
    private static Map<Integer, Integer> learn(int classId, int level, boolean items) {
        final Map<Integer, Entry> complete = new HashMap<>();
        for (Integer c = classId; c != null; c = PARENT.get(c)) {
            for (Entry e : TREE.getOrDefault(c, List.of())) {
                complete.putIfAbsent((e.id() * 1000) + e.level(), e);
            }
        }
        final Map<Integer, Integer> have = new HashMap<>();
        boolean added = true;
        while (added) {
            added = false;
            for (Entry e : complete.values()) {
                if (!e.learnable() || (e.getLevel() > level) || (!items && e.item())) {
                    continue;
                }
                final int cur = have.getOrDefault(e.id(), 0);
                if (cur == (e.level() - 1)) {
                    have.put(e.id(), e.level());
                    added = true;
                }
            }
        }
        return have;
    }

    @Test
    void everyArenaClassGetsItsWholeChainAtLevel80() {
        for (int c : Loadouts.classes()) {
            assertTrue(TREE.containsKey(c), "skill tree of class " + c);
            int depth = 0;
            for (Integer p = c; PARENT.get(p) != null; p = PARENT.get(p)) {
                depth++;
            }
            assertEquals(3, depth, "class " + c + " has its 2nd, 1st and starting class trees");
            final Map<Integer, Integer> all = learn(c, 80, true);
            // every skill of the chain up to level 80 is reached at its top level
            for (Integer p = c; p != null; p = PARENT.get(p)) {
                for (Entry e : TREE.get(p)) {
                    if (e.learnable() && (e.getLevel() <= 80)) {
                        assertTrue(all.getOrDefault(e.id(), 0) >= e.level(), "class " + c + ": skill " + e.id() + " level " + e.level() + " (tree of " + p + ")");
                    }
                }
            }
        }
    }

    @Test
    void rootCauseSpellbookSkillsWereSkipped() throws IOException {
        // stock AutoLearnSkillsWithoutItems=False skips every skill whose level 1 needs a spellbook: an Archmage lost most skills
        assertTrue(learn(94, 80, true).size() > (learn(94, 80, false).size() + 30));
        final String ini = Files.readString(ROOT.resolve("docker/overrides/arena/game/config/Player.ini"), StandardCharsets.UTF_8);
        assertTrue(ini.contains("AutoLearnSkillsWithoutItems = True"), "arena profile learns spellbook skills");
        final String src = Files.readString(MOD.resolve("src/org/l2start/modules/arena/ArenaLoadout.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("p.giveAvailableSkills(false, true, true)"), "class change learns spellbook skills regardless of config");
        assertTrue(src.contains("oldIds.contains(s.getId()) && !SkillTreeData.getInstance().isSkillAllowed(p, s)"), "only skills the new class may not have are removed (shortcuts of kept skills stay)");
        assertFalse(src.contains("for (Skill s : new ArrayList<>(p.getAllSkills())) {\n            p.removeSkill(s, true, true);\n        }\n        p.setPlayerClass"), "no wipe of all skills before the class change");
    }

    @Test
    void shopHoldsOnlyArenaGearAndConsumables() {
        final Set<Integer> seen = new HashSet<>();
        for (ArenaShop.Category c : ArenaShop.CATEGORIES.values()) {
            assertFalse(c.items().isEmpty(), c.key());
            for (int id : c.items()) {
                assertTrue(seen.add(id), "item " + id + " only once");
                final String[] it = ITEM.get(id);
                assertNotNull(it, "item " + id + " exists");
                assertFalse(it[1].toLowerCase().contains("potion") || it[2].contains("POTION"), "no potions: " + it[1]);
                assertFalse(it[2].contains("name=\"is_tradable\" val=\"false\""), "no hero/quest items: " + it[1]);
                final Matcher grade = Pattern.compile("name=\"crystal_type\" val=\"(\\w+)\"").matcher(it[2]);
                if (c.gear()) {
                    assertTrue(it[0].equals("Weapon") || it[0].equals("Armor"), it[1]);
                    assertTrue(grade.find() && (grade.group(1).equals("S") || grade.group(1).equals("A")), "S/A grade: " + it[1]);
                    assertFalse(it[1].startsWith("Sealed"), it[1]);
                } else {
                    assertEquals("EtcItem", it[0], it[1]);
                    assertTrue(it[2].contains("name=\"is_stackable\" val=\"true\""), "stackable: " + it[1]);
                }
            }
        }
        for (int id : ArenaShop.WEAPONS) {
            assertEquals("Weapon", ITEM.get(id)[0], ITEM.get(id)[1]);
        }
        // every S-grade weapon a kit gives is in the shop too; all three S armor sets and Tateossian jewelry
        for (int id : Loadouts.JEWELRY) {
            assertTrue(ArenaShop.ITEMS.contains(id));
        }
        assertTrue(ArenaShop.ITEMS.containsAll(List.of(6373, 6379, 6383, 6377, 1467, 3952, 1345, 3031, 1785)));
    }

    @Test
    void shopAndAlliesTextsInRuAndEn() throws IOException {
        for (String lang : List.of("ru", "en")) {
            final Properties p = new Properties();
            try (var r = Files.newBufferedReader(MOD.resolve("i18n/messages_" + lang + ".properties"), StandardCharsets.UTF_8)) {
                p.load(r);
            }
            for (String k : ArenaShop.CATEGORIES.keySet()) {
                assertNotNull(p.getProperty("arena.shop.cat." + k), lang + " " + k);
            }
            for (String k : List.of("title", "intro", "weapons", "armor", "jewelry", "consumables", "take", "back", "full", "given", "lobby")) {
                assertNotNull(p.getProperty("arena.shop." + k), lang + " shop " + k);
            }
            for (String k : List.of("arena.allies.size", "arena.allies.off", "arena.allies.coming", "arena.allies.joined", "arena.menu.party.title", "arena.menu.party.asIs", "arena.menu.party.allies", "arena.menu.party.queue", "arena.menu.party.now", "arena.menu.party.note")) {
                assertNotNull(p.getProperty(k), lang + " " + k);
            }
        }
        final String html = Files.readString(MOD.resolve("data/html/95100.htm"), StandardCharsets.UTF_8);
        assertTrue(html.contains("_arena shop\""), "Shop button at the Arena Manager");
    }

    @Test
    void alliesFillOnlyAShortTeam() {
        assertTrue(ArenaMatches.alliesAllowed(1, 2, 2, 9));
        assertTrue(ArenaMatches.alliesAllowed(1, 9, 2, 9));
        assertTrue(ArenaMatches.alliesAllowed(3, 5, 2, 9));
        assertFalse(ArenaMatches.alliesAllowed(5, 5, 2, 9), "a full team is a normal party");
        assertFalse(ArenaMatches.alliesAllowed(6, 5, 2, 9));
        assertFalse(ArenaMatches.alliesAllowed(1, 10, 2, 9));
        assertFalse(ArenaMatches.alliesAllowed(1, 1, 1, 9), "1x1 is not a party match");
        assertFalse(ArenaMatches.alliesAllowed(0, 3, 2, 9));
        assertFalse(ArenaMatches.alliesAllowed(1, 3, 4, 9), "below PartyMinSize");
    }

    @Test
    void shotsAreThreeThousandRefilledBelowOneThousand() throws IOException {
        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"ShotsMin\": { \"type\": \"int\", \"default\": 1000,"));
        assertTrue(json.contains("\"ShotsMax\": { \"type\": \"int\", \"default\": 3000,"));
    }
}
