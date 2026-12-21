package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Arena loadouts (stage E2): 3rd professions per race, preset S-grade sets per class, buff profiles, shots.
 * Pure data (no Mobius types): unit tested against the stock item and skill data.
 */
public final class Loadouts {
    /** Buff profile of a class. */
    public enum Profile {
        WARRIOR,
        DAGGER_ARCHER,
        MAGE
    }

    /** Armor kinds (S-grade sets of Interlude). */
    public enum Armor {
        HEAVY(6373, 6374, 6375, 6376, 6378), // Imperial Crusader
        LIGHT(6379, 6380, 6381, 6382), // Draconic Leather
        ROBE(6383, 6384, 6385, 6386); // Major Arcana

        private final int[] ids;

        Armor(int... ids) {
            this.ids = ids;
        }

        public int[] ids() {
            return ids.clone();
        }
    }

    /** One preset set: weapon, optional shield, armor. Jewelry is always the Tateossian set. */
    public record Kit(String name, int weapon, int shield, Armor armor) {
        /** All items in equip order: armor, weapon, shield, jewelry (2 earrings, 2 rings, necklace). */
        public List<Integer> items() {
            final List<Integer> out = new ArrayList<>();
            for (int id : armor.ids) {
                out.add(id);
            }
            out.add(weapon);
            if (shield > 0) {
                out.add(shield);
            }
            for (int id : JEWELRY) {
                out.add(id);
            }
            return out;
        }
    }

    public static final int SHIELD = 6377; // Imperial Crusader Shield
    public static final int[] JEWELRY = { 858, 858, 889, 889, 920 }; // Tateossian earring x2, ring x2, necklace
    public static final int SOULSHOT_S = 1467;
    public static final int BLESSED_SPIRITSHOT_S = 3952;
    public static final int SHINING_ARROW = 1345;
    public static final int[] SHOTS = { SOULSHOT_S, BLESSED_SPIRITSHOT_S };

    private static final Map<Integer, String> NAMES = new LinkedHashMap<>();
    private static final Map<Integer, List<Kit>> KITS = new LinkedHashMap<>();
    private static final Map<Integer, Profile> PROFILES = new LinkedHashMap<>();
    private static final Map<String, List<Integer>> RACES = new LinkedHashMap<>();
    private static final Set<Integer> ARCHERS = Set.of(92, 102, 109);

    /** skill id, level */
    private static final int[][] BUFFS_COMMON = { { 1204, 2 }, { 1040, 3 }, { 1036, 2 }, { 1035, 4 }, { 1259, 4 }, { 1062, 2 }, { 267, 1 }, { 268, 1 }, { 264, 1 } };
    private static final int[][] BUFFS_WARRIOR = { { 1068, 3 }, { 1045, 6 }, { 1086, 2 }, { 1077, 3 }, { 1242, 3 }, { 1240, 3 }, { 1268, 4 }, { 271, 1 }, { 275, 1 }, { 304, 1 } };
    private static final int[][] BUFFS_DAGGER_ARCHER = { { 1068, 3 }, { 1045, 6 }, { 1086, 2 }, { 1087, 3 }, { 1077, 3 }, { 1242, 3 }, { 1240, 3 }, { 1268, 4 }, { 275, 1 }, { 304, 1 } };
    private static final int[][] BUFFS_MAGE = { { 1048, 6 }, { 1085, 3 }, { 1059, 3 }, { 1078, 6 }, { 1397, 3 }, { 1303, 2 }, { 273, 1 }, { 276, 1 }, { 349, 1 } };

    static {
        // Weapons (S-grade with Special Ability where the stock has one)
        final int bladeHealth = 6582, bladeHaste = 6581, bladeFocus = 6583;
        final int hammerDrain = 6584, hammerHealth = 6585;
        final int duals = 6580; // Tallum Blade*Dark Legion's Edge
        final int dividerHaste = 6605, dividerFocus = 6607;
        final int spearHaste = 6601, spearHealth = 6599, spearGuidance = 6600;
        final int slayerCrit = 6590, slayerHaste = 6592, slayerDrain = 6591;
        final int bowCheap = 7576, bowFocus = 7577, bowSlow = 7578;
        final int axeHealth = 6597, axeDrain = 6598;
        final int fistFocus = 6602, fistStun = 6604, fistHealth = 6603;
        final int staffEmpower = 6587, staffMp = 6588, maceAcumen = 6608, maceMana = 6610;

        final List<Kit> tank = List.of(kit("Forgotten Blade - Health, Imperial Crusader", bladeHealth, SHIELD, Armor.HEAVY), kit("Basalt Battlehammer - HP Drain, Imperial Crusader", hammerDrain, SHIELD, Armor.HEAVY), kit("Forgotten Blade - Haste, Imperial Crusader", bladeHaste, SHIELD, Armor.HEAVY));
        final List<Kit> dual = List.of(kit("Tallum Blade*Dark Legion's Edge, Imperial Crusader", duals, 0, Armor.HEAVY), kit("Tallum Blade*Dark Legion's Edge, Draconic Leather", duals, 0, Armor.LIGHT), kit("Heaven's Divider - Focus, Imperial Crusader", dividerFocus, 0, Armor.HEAVY));
        final List<Kit> spear = List.of(kit("Saint Spear - Haste, Imperial Crusader", spearHaste, 0, Armor.HEAVY), kit("Saint Spear - Health, Imperial Crusader", spearHealth, 0, Armor.HEAVY), kit("Saint Spear - Guidance, Draconic Leather", spearGuidance, 0, Armor.LIGHT));
        final List<Kit> dagger = List.of(kit("Angel Slayer - Critical Damage, Draconic Leather", slayerCrit, 0, Armor.LIGHT), kit("Angel Slayer - Haste, Draconic Leather", slayerHaste, 0, Armor.LIGHT), kit("Angel Slayer - HP Drain, Draconic Leather", slayerDrain, 0, Armor.LIGHT));
        final List<Kit> bow = List.of(kit("Draconic Bow - Cheap Shot, Draconic Leather", bowCheap, 0, Armor.LIGHT), kit("Draconic Bow - Focus, Draconic Leather", bowFocus, 0, Armor.LIGHT), kit("Draconic Bow - Critical Slow, Draconic Leather", bowSlow, 0, Armor.LIGHT));
        final List<Kit> titan = List.of(kit("Heaven's Divider - Haste, Imperial Crusader", dividerHaste, 0, Armor.HEAVY), kit("Dragon Hunter Axe - Health, Imperial Crusader", axeHealth, 0, Armor.HEAVY), kit("Heaven's Divider - Focus, Draconic Leather", dividerFocus, 0, Armor.LIGHT));
        final List<Kit> fist = List.of(kit("Demon Splinter - Focus, Imperial Crusader", fistFocus, 0, Armor.HEAVY), kit("Demon Splinter - Critical Stun, Draconic Leather", fistStun, 0, Armor.LIGHT), kit("Demon Splinter - Health, Imperial Crusader", fistHealth, 0, Armor.HEAVY));
        final List<Kit> dwarf = List.of(kit("Basalt Battlehammer - HP Drain, Imperial Crusader", hammerDrain, SHIELD, Armor.HEAVY), kit("Dragon Hunter Axe - HP Drain, Imperial Crusader", axeDrain, 0, Armor.HEAVY), kit("Basalt Battlehammer - Health, Draconic Leather", hammerHealth, 0, Armor.LIGHT));
        final List<Kit> nuker = List.of(kit("Imperial Staff - Empower, Major Arcana", staffEmpower, 0, Armor.ROBE), kit("Arcana Mace - Acumen, Major Arcana", maceAcumen, 0, Armor.ROBE), kit("Imperial Staff - Empower, Draconic Leather", staffEmpower, 0, Armor.LIGHT));
        final List<Kit> healer = List.of(kit("Arcana Mace - Acumen, Major Arcana", maceAcumen, 0, Armor.ROBE), kit("Arcana Mace - Mana Up, Major Arcana", maceMana, 0, Armor.ROBE), kit("Imperial Staff - MP Regeneration, Major Arcana", staffMp, 0, Armor.ROBE));
        final List<Kit> duelistDual = List.of(kit("Tallum Blade*Dark Legion's Edge, Imperial Crusader", duals, 0, Armor.HEAVY), kit("Tallum Blade*Dark Legion's Edge, Draconic Leather", duals, 0, Armor.LIGHT), kit("Forgotten Blade - Focus, Imperial Crusader", bladeFocus, SHIELD, Armor.HEAVY));

        add(88, "Duelist", Profile.WARRIOR, duelistDual);
        add(89, "Dreadnought", Profile.WARRIOR, spear);
        add(90, "Phoenix Knight", Profile.WARRIOR, tank);
        add(91, "Hell Knight", Profile.WARRIOR, tank);
        add(92, "Sagittarius", Profile.DAGGER_ARCHER, bow);
        add(93, "Adventurer", Profile.DAGGER_ARCHER, dagger);
        add(94, "Archmage", Profile.MAGE, nuker);
        add(95, "Soultaker", Profile.MAGE, nuker);
        add(96, "Arcana Lord", Profile.MAGE, nuker);
        add(97, "Cardinal", Profile.MAGE, healer);
        add(98, "Hierophant", Profile.MAGE, healer);
        add(99, "Eva's Templar", Profile.WARRIOR, tank);
        add(100, "Sword Muse", Profile.WARRIOR, dual);
        add(101, "Wind Rider", Profile.DAGGER_ARCHER, dagger);
        add(102, "Moonlight Sentinel", Profile.DAGGER_ARCHER, bow);
        add(103, "Mystic Muse", Profile.MAGE, nuker);
        add(104, "Elemental Master", Profile.MAGE, nuker);
        add(105, "Eva's Saint", Profile.MAGE, healer);
        add(106, "Shillien Templar", Profile.WARRIOR, tank);
        add(107, "Spectral Dancer", Profile.WARRIOR, dual);
        add(108, "Ghost Hunter", Profile.DAGGER_ARCHER, dagger);
        add(109, "Ghost Sentinel", Profile.DAGGER_ARCHER, bow);
        add(110, "Storm Screamer", Profile.MAGE, nuker);
        add(111, "Spectral Master", Profile.MAGE, nuker);
        add(112, "Shillien Saint", Profile.MAGE, healer);
        add(113, "Titan", Profile.WARRIOR, titan);
        add(114, "Grand Khavatari", Profile.WARRIOR, fist);
        add(115, "Dominator", Profile.MAGE, healer);
        add(116, "Doomcryer", Profile.MAGE, healer);
        add(117, "Fortune Seeker", Profile.WARRIOR, dwarf);
        add(118, "Maestro", Profile.WARRIOR, dwarf);

        RACES.put("HUMAN", range(88, 98));
        RACES.put("ELF", range(99, 105));
        RACES.put("DARK_ELF", range(106, 112));
        RACES.put("ORC", range(113, 116));
        RACES.put("DWARF", range(117, 118));
    }

    private Loadouts() {
    }

    private static Kit kit(String name, int weapon, int shield, Armor armor) {
        return new Kit(name, weapon, shield, armor);
    }

    private static void add(int classId, String name, Profile profile, List<Kit> kits) {
        NAMES.put(classId, name);
        PROFILES.put(classId, profile);
        KITS.put(classId, kits);
    }

    private static List<Integer> range(int from, int to) {
        final List<Integer> out = new ArrayList<>();
        for (int i = from; i <= to; i++) {
            out.add(i);
        }
        return Collections.unmodifiableList(out);
    }

    /** All 3rd professions (31 classes, ids 88..118). */
    public static Set<Integer> classes() {
        return Collections.unmodifiableSet(NAMES.keySet());
    }

    /** 3rd professions a character of this race (Mobius Race enum name) may take; empty for unknown races. */
    public static List<Integer> classesOfRace(String race) {
        return RACES.getOrDefault(race, List.of());
    }

    public static String name(int classId) {
        return NAMES.getOrDefault(classId, String.valueOf(classId));
    }

    public static List<Kit> kits(int classId) {
        return KITS.getOrDefault(classId, List.of());
    }

    public static Profile profile(int classId) {
        return PROFILES.getOrDefault(classId, Profile.WARRIOR);
    }

    public static boolean archer(int classId) {
        return ARCHERS.contains(classId);
    }

    /** Buffs of a profile: common + profile, skill id and level pairs. */
    public static int[][] buffs(Profile profile) {
        final int[][] own = switch (profile) {
            case WARRIOR -> BUFFS_WARRIOR;
            case DAGGER_ARCHER -> BUFFS_DAGGER_ARCHER;
            case MAGE -> BUFFS_MAGE;
        };
        final int[][] out = new int[BUFFS_COMMON.length + own.length][];
        System.arraycopy(BUFFS_COMMON, 0, out, 0, BUFFS_COMMON.length);
        System.arraycopy(own, 0, out, BUFFS_COMMON.length, own.length);
        return out;
    }

    /** Every item id the arena issues (gear of all kits, shots, arrows): these are locked to their owner. */
    public static Set<Integer> issuedItems() {
        final Set<Integer> out = new LinkedHashSet<>();
        for (List<Kit> ks : KITS.values()) {
            for (Kit k : ks) {
                out.addAll(k.items());
            }
        }
        for (int id : SHOTS) {
            out.add(id);
        }
        out.add(SHINING_ARROW);
        return Collections.unmodifiableSet(out);
    }

    /** Gear ids only (what a set swap removes). */
    public static Set<Integer> gearItems() {
        final Set<Integer> out = new LinkedHashSet<>(issuedItems());
        for (int id : SHOTS) {
            out.remove(id);
        }
        out.remove(SHINING_ARROW);
        return Collections.unmodifiableSet(out);
    }
}
