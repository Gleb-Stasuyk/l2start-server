package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure rules of the defense run (no Mobius types): who may enter, and whether a point is inside the stronghold.
 */
final class DefenseRules {
    enum Verdict {
        OK,
        OFF,
        NOT_LEADER,
        TOO_MANY,
        NOT_LOBBY,
        BUSY,
        FULL
    }

    /** One real player about to enter. {@code leader} is the starter, and only when he leads the party. */
    record Mate(String name, boolean leader, boolean lobby, boolean busy) {
    }

    /** Siege grounds of the stronghold: a polygon and a Z band. */
    record Zone(int[] xs, int[] ys, int minZ, int maxZ) {
        boolean contains(int x, int y, int z) {
            return (z >= minZ) && (z <= maxZ) && inside(x, y, xs, ys);
        }
    }

    private DefenseRules() {
    }

    /**
     * @param running runs already going
     * @param maxRuns cap from config
     * @param maxParty cap from config (1..9)
     */
    static Verdict check(boolean enabled, int running, int maxRuns, int maxParty, List<Mate> mates) {
        if (!enabled) {
            return Verdict.OFF;
        }
        if ((mates == null) || mates.isEmpty()) {
            return Verdict.NOT_LOBBY;
        }
        if (mates.size() > maxParty) {
            return Verdict.TOO_MANY;
        }
        boolean leader = false;
        for (Mate m : mates) {
            if (m.leader()) {
                leader = true;
            }
        }
        if (!leader) {
            return Verdict.NOT_LEADER;
        }
        for (Mate m : mates) {
            if (m.busy()) {
                return Verdict.BUSY;
            }
            if (!m.lobby()) {
                return Verdict.NOT_LOBBY;
            }
        }
        if (running >= maxRuns) {
            return Verdict.FULL;
        }
        return Verdict.OK;
    }

    /** Name to put in the refusal, when the verdict names a person. */
    static String problem(Verdict verdict, List<Mate> mates) {
        if (mates == null) {
            return "";
        }
        for (Mate m : mates) {
            if ((verdict == Verdict.BUSY) && m.busy()) {
                return m.name();
            }
            if ((verdict == Verdict.NOT_LOBBY) && !m.lobby()) {
                return m.name();
            }
        }
        return "";
    }

    /** "x,y;x,y;..." — the siege polygon. At least 3 corners. */
    static Zone zone(String text, int minZ, int maxZ) {
        if ((text == null) || text.isBlank()) {
            throw new IllegalArgumentException("defense zone is empty");
        }
        final List<Integer> xs = new ArrayList<>();
        final List<Integer> ys = new ArrayList<>();
        for (String corner : text.split(";")) {
            final String[] xy = corner.trim().split("\\s*,\\s*");
            if (xy.length != 2) {
                throw new IllegalArgumentException("defense zone corner must be x,y: '" + corner + "'");
            }
            xs.add(Integer.parseInt(xy[0].trim()));
            ys.add(Integer.parseInt(xy[1].trim()));
        }
        if (xs.size() < 3) {
            throw new IllegalArgumentException("defense zone needs at least 3 corners");
        }
        if (minZ > maxZ) {
            throw new IllegalArgumentException("defense zone minZ above maxZ");
        }
        final int[] xa = new int[xs.size()];
        final int[] ya = new int[ys.size()];
        for (int i = 0; i < xs.size(); i++) {
            xa[i] = xs.get(i);
            ya[i] = ys.get(i);
        }
        return new Zone(xa, ya, minZ, maxZ);
    }

    /** Even-odd ray cast. Points on a horizontal edge follow the strict inequality, so tests use interior points. */
    static boolean inside(int x, int y, int[] xs, int[] ys) {
        boolean in = false;
        for (int i = 0, j = xs.length - 1; i < xs.length; j = i++) {
            final int yi = ys[i];
            final int yj = ys[j];
            if ((yi > y) != (yj > y)) {
                final long xCross = ((long) (xs[j] - xs[i]) * (y - yi)) / (yj - yi) + xs[i];
                if (x < xCross) {
                    in = !in;
                }
            }
        }
        return in;
    }

    /** Solo wave size, then +stepPercent for every player past the first, then the cap. Rounded up. */
    static int mobCount(int wave, int base, int perWave, int players, int stepPercent, int cap) {
        final int solo = Math.min(cap, base + (Math.max(1, wave) - 1) * Math.max(0, perWave));
        final int extra = Math.max(0, players - 1);
        final double scaled = solo * (1.0 + (stepPercent / 100.0) * extra);
        return Math.min(cap, (int) Math.ceil(scaled));
    }

    /** 1.0 for one player. Each further player adds stepPercent. */
    static double playerScale(int players, int stepPercent) {
        return 1.0 + (stepPercent / 100.0) * Math.max(0, players - 1);
    }

    /**
     * Combined mob HP multiplier: per-member HP step, then {@code hpMulPercent} (DefenseMobHpMul).
     * Example: 9 players, step 25, mul 65 → 3.0 × 0.65 = 1.95.
     */
    static double mobHpScale(int players, int hpStepPercent, int hpMulPercent) {
        return playerScale(players, hpStepPercent) * (Math.max(0, hpMulPercent) / 100.0);
    }

    /** Early mobs turn on a player who stands close. Runners ignore players and go for the gate, then the crystal. */
    static boolean hitPlayer(boolean runner, boolean playerNear) {
        return !runner && playerNear;
    }

    /** 0 = outer gates still stand, 1 = only the inner gates, -1 = both lines are down, go for the crystal. */
    static int obstacle(boolean outerUp, boolean innerUp) {
        if (outerUp) {
            return 0;
        }
        if (innerUp) {
            return 1;
        }
        return -1;
    }

    enum Slot {
        MELEE,
        ARCHER,
        MAGE,
        RUNNER,
        MINI,
        BOSS
    }

    /**
     * {@code count} body slots, plus one mini-boss and one final boss when those flags are set. From
     * {@code runnerFrom}, {@code runnerPercent} of the body are runners. Archers and mages join the mix from their waves.
     */
    static List<Slot> roster(int wave, int count, int archerFrom, int mageFrom, int runnerFrom, int runnerPercent, boolean mini, boolean boss) {
        final List<Slot> out = new ArrayList<>();
        int body = Math.max(0, count);
        if (mini) {
            out.add(Slot.MINI);
        }
        if (boss) {
            out.add(Slot.BOSS);
        }
        final List<Slot> pool = new ArrayList<>();
        pool.add(Slot.MELEE);
        if (wave >= archerFrom) {
            pool.add(Slot.ARCHER);
        }
        if (wave >= mageFrom) {
            pool.add(Slot.MAGE);
        }
        int runners = 0;
        if (wave >= runnerFrom) {
            runners = (body * Math.max(0, Math.min(100, runnerPercent))) / 100;
        }
        final int rest = body - runners;
        for (int i = 0; i < rest; i++) {
            out.add(pool.get(i % pool.size()));
        }
        for (int i = 0; i < runners; i++) {
            out.add(Slot.RUNNER);
        }
        return out;
    }
}
