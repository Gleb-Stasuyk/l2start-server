package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Stage E6: pure bot rules (classes, team composition, hesitation). Unit tested. */
final class BotRules {
    /** Healers and the Hierophant. Left out of the random pool; a party of 5 or more gets one of {@link #HEALERS}. */
    static final Set<Integer> SUPPORT = Set.of(97, 98, 105, 112);
    /** Cardinal, Hierophant, Shillien Saint. One of these joins a party of 5 or more. */
    static final int[] HEALERS = { 97, 98, 112 };
    /** Cardinal (Bishop line: Cleric 15 → Bishop 16 → Cardinal 97). Defense always seats one when any bot fills. */
    static final int CARDINAL = 97;
    /** Spectral Dancer (BD: Palus Knight 32 → Bladedancer 34 → Spectral Dancer 107). */
    static final int SPECTRAL_DANCER = 107;
    /** Sword Muse (SWS: Elven Knight 19 → Swordsinger 21 → Sword Muse 100). */
    static final int SWORD_MUSE = 100;
    /** Hierophant (PP: Cleric 15 → Prophet 17 → Hierophant 98). */
    static final int HIEROPHANT = 98;
    /**
     * Defense support lineup in seat priority: Cardinal, BD, SWS, PP. When fewer than 4 bot slots remain,
     * earlier entries are kept first.
     */
    static final int[] DEFENSE_SUPPORTS = { CARDINAL, SPECTRAL_DANCER, SWORD_MUSE, HIEROPHANT };
    /** Summoner 3rd professions. Defense never seats them; live players may still play them. */
    static final Set<Integer> SUMMONERS = Set.of(96, 104, 111);
    /** Tanks: Phoenix Knight, Hell Knight, Eva's Templar, Shillien Templar. */
    static final Set<Integer> TANKS = Set.of(90, 91, 99, 106);
    /** Mages and summoners. */
    static final Set<Integer> CASTERS = Set.of(94, 95, 96, 103, 104, 110, 111);
    /** Mages without summoners — used when Defense fills remaining DPS seats. */
    static final Set<Integer> DEFENSE_CASTERS = Set.of(94, 95, 103, 110);

    private BotRules() {
    }

    /** Classes bots may get: the BotClasses list ("" = every arena 3rd profession except healers), kept to arena classes. */
    static List<Integer> pool(String spec, Set<Integer> arenaClasses) {
        final List<Integer> out = new ArrayList<>();
        if ((spec != null) && !spec.isBlank()) {
            for (String s : spec.split("[,; ]+")) {
                try {
                    final int id = Integer.parseInt(s.trim());
                    if (arenaClasses.contains(id) && !out.contains(id)) {
                        out.add(id);
                    }
                } catch (NumberFormatException e) {
                    // skipped
                }
            }
        }
        if (out.isEmpty()) {
            for (int id : arenaClasses) {
                if (!SUPPORT.contains(id)) {
                    out.add(id);
                }
            }
        }
        out.sort(null);
        return out;
    }

    /**
     * Defense DPS pool: {@link #pool} without summoners (Warlock / Arcana Lord, Elemental Summoner / Master,
     * Phantom Summoner / Spectral Master). Supports are still seated explicitly by {@link #defenseBots}.
     */
    static List<Integer> defensePool(String spec, Set<Integer> arenaClasses) {
        final List<Integer> out = new ArrayList<>();
        for (int id : pool(spec, arenaClasses)) {
            if (!SUMMONERS.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    /**
     * Enemy team of {@code size}: from 3 on one tank and one caster when the pool has them, the rest random (repeats allowed when the
     * pool is small).
     */
    static List<Integer> team(int size, List<Integer> pool, Random rnd) {
        final List<Integer> out = new ArrayList<>();
        if (pool.isEmpty()) {
            return out;
        }
        if (size >= 3) {
            addOf(out, pool, TANKS, rnd);
            addOf(out, pool, CASTERS, rnd);
        }
        while (out.size() < size) {
            out.add(pool.get(rnd.nextInt(pool.size())));
        }
        return out;
    }

    /**
     * {@code slots} bots for a side of {@code partySize} (players and bots together). From 3: a tank and a caster, when a
     * slot remains. From 5: the first slot is a healer.
     */
    static List<Integer> partyBots(int slots, int partySize, List<Integer> pool, Random rnd) {
        final List<Integer> out = new ArrayList<>();
        if ((slots < 1) || pool.isEmpty()) {
            return out;
        }
        if (partySize >= 5) {
            out.add(HEALERS[rnd.nextInt(HEALERS.length)]);
        }
        if ((partySize >= 3) && (out.size() < slots)) {
            addOf(out, pool, TANKS, rnd);
        }
        if ((partySize >= 3) && (out.size() < slots)) {
            addOf(out, pool, CASTERS, rnd);
        }
        while (out.size() < slots) {
            out.add(pool.get(rnd.nextInt(pool.size())));
        }
        return out;
    }

    /**
     * Defense party fill: whenever at least one bot is spawned, seats {@link #DEFENSE_SUPPORTS} in priority order
     * (Cardinal, BD, SWS, PP) up to {@code slots}. Remaining seats: a tank and a non-summoner caster when the full
     * party is 3+ and slots remain, then random DPS from the (already summoner-free) pool. Guaranteed supports are
     * not repeated in the random fill.
     */
    static List<Integer> defenseBots(int slots, int partySize, List<Integer> pool, Random rnd) {
        final List<Integer> out = new ArrayList<>();
        if (slots < 1) {
            return out;
        }
        for (int support : DEFENSE_SUPPORTS) {
            if (out.size() >= slots) {
                break;
            }
            out.add(support);
        }
        if (pool.isEmpty()) {
            return out;
        }
        if ((partySize >= 3) && (out.size() < slots)) {
            addOf(out, pool, TANKS, rnd);
        }
        if ((partySize >= 3) && (out.size() < slots)) {
            addOf(out, pool, DEFENSE_CASTERS, rnd);
        }
        while (out.size() < slots) {
            final int pick = pool.get(rnd.nextInt(pool.size()));
            if (isDefenseSupport(pick) && out.contains(pick)) {
                // Prefer not to stack a second copy of a guaranteed support when the pool still has DPS.
                final List<Integer> dps = new ArrayList<>();
                for (int id : pool) {
                    if (!isDefenseSupport(id)) {
                        dps.add(id);
                    }
                }
                if (!dps.isEmpty()) {
                    out.add(dps.get(rnd.nextInt(dps.size())));
                    continue;
                }
            }
            out.add(pick);
        }
        return out;
    }

    static boolean isDefenseSupport(int classId) {
        for (int id : DEFENSE_SUPPORTS) {
            if (id == classId) {
                return true;
            }
        }
        return false;
    }

    private static void addOf(List<Integer> out, List<Integer> pool, Set<Integer> kind, Random rnd) {
        final List<Integer> c = new ArrayList<>();
        for (int id : pool) {
            if (kind.contains(id)) {
                c.add(id);
            }
        }
        if (!c.isEmpty()) {
            out.add(c.get(rnd.nextInt(c.size())));
        }
    }

    /** May the bot act now: the round runs, its reaction time has passed and it is not hesitating. */
    static boolean acts(boolean fighting, long now, long roundStart, int reactionMs, long hesitateUntil) {
        return fighting && (now >= (roundStart + reactionMs)) && (now >= hesitateUntil);
    }
}
