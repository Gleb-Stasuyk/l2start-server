package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Stage E6: pure bot rules (classes, team composition, hesitation). Unit tested. */
final class BotRules {
    /** Healers and the Hierophant: the olympiad fight AI does not heal or buff allies, so they are not used by default. */
    static final Set<Integer> SUPPORT = Set.of(97, 98, 105, 112);
    /** Tanks: Phoenix Knight, Hell Knight, Eva's Templar, Shillien Templar. */
    static final Set<Integer> TANKS = Set.of(90, 91, 99, 106);
    /** Mages and summoners. */
    static final Set<Integer> CASTERS = Set.of(94, 95, 96, 103, 104, 110, 111);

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
