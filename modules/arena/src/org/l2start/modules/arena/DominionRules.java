package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure rules of a Dominion match (no Mobius types): queue entry, team sides, match zone, victory.
 */
final class DominionRules {
    enum Side {
        BLUE,
        RED
    }

    enum Verdict {
        OK,
        OFF,
        BUSY,
        NOT_LOBBY,
        FULL,
        BAD_TEAM,
        SUBCLASS
    }

    enum Winner {
        BLUE,
        RED,
        DRAW,
        NONE
    }

    /** One queued or entering fighter. */
    record Mate(String name, Side side, boolean lobby, boolean busy, boolean subclass) {
    }

    /** Match grounds: polygon + Z band (same even-odd cast as Defense). */
    record Zone(int[] xs, int[] ys, int minZ, int maxZ) {
        boolean contains(int x, int y, int z) {
            return (z >= minZ) && (z <= maxZ) && DefenseRules.inside(x, y, xs, ys);
        }
    }

    private DominionRules() {
    }

    static int clampTeamSize(int size) {
        return Math.max(5, Math.min(9, size));
    }

    /** May this player join {@code side} of a not-yet-started lobby queue. */
    static Verdict join(boolean enabled, Side side, int blueCount, int redCount, int teamSize, boolean lobby, boolean busy, boolean subclass) {
        if (!enabled) {
            return Verdict.OFF;
        }
        if (side == null) {
            return Verdict.BAD_TEAM;
        }
        if (subclass) {
            return Verdict.SUBCLASS;
        }
        if (busy) {
            return Verdict.BUSY;
        }
        if (!lobby) {
            return Verdict.NOT_LOBBY;
        }
        final int cap = clampTeamSize(teamSize);
        if (side == Side.BLUE) {
            return blueCount >= cap ? Verdict.FULL : Verdict.OK;
        }
        return redCount >= cap ? Verdict.FULL : Verdict.OK;
    }

    /**
     * May a match start with these real players already seated. Needs at least one living player;
     * both sides will be filled to {@code teamSize} with bots later.
     */
    static Verdict start(boolean enabled, int running, int maxMatches, List<Mate> mates) {
        if (!enabled) {
            return Verdict.OFF;
        }
        if ((mates == null) || mates.isEmpty()) {
            return Verdict.NOT_LOBBY;
        }
        for (Mate m : mates) {
            if (m.busy()) {
                return Verdict.BUSY;
            }
            if (!m.lobby()) {
                return Verdict.NOT_LOBBY;
            }
            if (m.subclass()) {
                return Verdict.SUBCLASS;
            }
        }
        if (running >= maxMatches) {
            return Verdict.FULL;
        }
        return Verdict.OK;
    }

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
            if ((verdict == Verdict.SUBCLASS) && m.subclass()) {
                return m.name();
            }
        }
        return "";
    }

    /**
     * Same as {@link #problem(Verdict, List)}, but when no mate matches (e.g. join of a player
     * who is not yet in the queue) return {@code selfName} so i18n placeholders like {@code {0}}
     * are not empty.
     */
    static String problem(Verdict verdict, List<Mate> mates, String selfName) {
        final String who = problem(verdict, mates);
        if (!who.isEmpty()) {
            return who;
        }
        return selfName == null ? "" : selfName;
    }

    /** "x,y;x,y;..." — at least 3 corners. */
    static Zone zone(String text, int minZ, int maxZ) {
        if ((text == null) || text.isBlank()) {
            throw new IllegalArgumentException("dominion zone is empty");
        }
        final List<Integer> xs = new ArrayList<>();
        final List<Integer> ys = new ArrayList<>();
        for (String corner : text.split(";")) {
            final String[] xy = corner.trim().split("\\s*,\\s*");
            if (xy.length != 2) {
                throw new IllegalArgumentException("dominion zone corner must be x,y: '" + corner + "'");
            }
            xs.add(Integer.parseInt(xy[0].trim()));
            ys.add(Integer.parseInt(xy[1].trim()));
        }
        if (xs.size() < 3) {
            throw new IllegalArgumentException("dominion zone needs at least 3 corners");
        }
        if (minZ > maxZ) {
            throw new IllegalArgumentException("dominion zone minZ above maxZ");
        }
        final int[] xa = new int[xs.size()];
        final int[] ya = new int[ys.size()];
        for (int i = 0; i < xs.size(); i++) {
            xa[i] = xs.get(i);
            ya[i] = ys.get(i);
        }
        return new Zone(xa, ya, minZ, maxZ);
    }

    /** Empty seats on a side after seating {@code seated} real players. */
    static int botSlots(int teamSize, int seated) {
        return Math.max(0, clampTeamSize(teamSize) - Math.max(0, seated));
    }

    /**
     * Winner after the clock or a score race. {@code scoreToWin} ≤ 0 disables the race.
     * Equal scores → DRAW; neither reached win and time left → NONE.
     */
    static Winner winner(int blue, int red, int scoreToWin, boolean timeUp) {
        if ((scoreToWin > 0) && (blue >= scoreToWin) && (blue > red)) {
            return Winner.BLUE;
        }
        if ((scoreToWin > 0) && (red >= scoreToWin) && (red > blue)) {
            return Winner.RED;
        }
        if (!timeUp) {
            return Winner.NONE;
        }
        if (blue > red) {
            return Winner.BLUE;
        }
        if (red > blue) {
            return Winner.RED;
        }
        return Winner.DRAW;
    }

    /** Balance hint: put the next solo joiner on the thinner side (Blue on a tie). */
    static Side thinner(int blueCount, int redCount) {
        return blueCount <= redCount ? Side.BLUE : Side.RED;
    }
}
