package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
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
     * (Cardinal, BD, SWS, PP) up to {@code slots}, skipping classes already taken by live players when possible.
     * Remaining seats: a tank and a non-summoner caster when the full party is 3+ and slots remain, then random DPS
     * from the (already summoner-free) pool. Every bot goal is a distinct 3rd profession — no duplicates among bots,
     * and no reuse of {@code taken} (player goals) when alternatives remain.
     */
    static List<Integer> defenseBots(int slots, int partySize, List<Integer> pool, Random rnd) {
        return defenseBots(slots, partySize, pool, Set.of(), rnd);
    }

    /** @param taken 3rd-class goals already claimed by live players (and any bots already seated) */
    static List<Integer> defenseBots(int slots, int partySize, List<Integer> pool, Collection<Integer> taken, Random rnd) {
        final List<Integer> out = new ArrayList<>();
        if (slots < 1) {
            return out;
        }
        final Set<Integer> used = new HashSet<>();
        if (taken != null) {
            for (int id : taken) {
                if (id > 0) {
                    used.add(id);
                }
            }
        }
        for (int support : DEFENSE_SUPPORTS) {
            if (out.size() >= slots) {
                break;
            }
            if (used.contains(support)) {
                continue;
            }
            out.add(support);
            used.add(support);
        }
        if (pool.isEmpty()) {
            return out;
        }
        if ((partySize >= 3) && (out.size() < slots)) {
            addOfUnique(out, used, pool, TANKS, rnd);
        }
        if ((partySize >= 3) && (out.size() < slots)) {
            addOfUnique(out, used, pool, DEFENSE_CASTERS, rnd);
        }
        while (out.size() < slots) {
            final Integer pick = pickUnique(pool, used, rnd);
            if (pick == null) {
                break; // no unused class left — leave the seat empty rather than duplicate
            }
            out.add(pick);
            used.add(pick);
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

    private static void addOfUnique(List<Integer> out, Set<Integer> used, List<Integer> pool, Set<Integer> kind, Random rnd) {
        final List<Integer> c = new ArrayList<>();
        for (int id : pool) {
            if (kind.contains(id) && !used.contains(id)) {
                c.add(id);
            }
        }
        if (!c.isEmpty()) {
            final int pick = c.get(rnd.nextInt(c.size()));
            out.add(pick);
            used.add(pick);
        }
    }

    /** Next unused class from {@code pool}, preferring non-supports; null when every class is already used. */
    private static Integer pickUnique(List<Integer> pool, Set<Integer> used, Random rnd) {
        final List<Integer> dps = new ArrayList<>();
        final List<Integer> any = new ArrayList<>();
        for (int id : pool) {
            if (used.contains(id)) {
                continue;
            }
            any.add(id);
            if (!isDefenseSupport(id)) {
                dps.add(id);
            }
        }
        final List<Integer> from = !dps.isEmpty() ? dps : any;
        if (from.isEmpty()) {
            return null;
        }
        return from.get(rnd.nextInt(from.size()));
    }

    /** May the bot act now: the round runs, its reaction time has passed and it is not hesitating. */
    static boolean acts(boolean fighting, long now, long roundStart, int reactionMs, long hesitateUntil) {
        return fighting && (now >= (roundStart + reactionMs)) && (now >= hesitateUntil);
    }
}
