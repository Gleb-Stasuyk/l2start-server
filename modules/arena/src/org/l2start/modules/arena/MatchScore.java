package org.l2start.modules.arena;

/**
 * Score of a 1x1 match, best of N rounds (pure logic, unit tested). Side 0 and side 1; a round has a winner side or is a tie.
 * The match ends as soon as a side has more than half of the rounds, or after N rounds (then more wins, or a tie).
 */
public final class MatchScore {
    public static final int TIE = -1;

    private final int bestOf;
    private final int[] wins = new int[2];
    private int played;
    private int forfeitLoser = TIE;

    public MatchScore(int bestOf) {
        if ((bestOf < 1) || ((bestOf % 2) == 0)) {
            throw new IllegalArgumentException("rounds must be odd and >= 1: " + bestOf);
        }
        this.bestOf = bestOf;
    }

    /** Winner of a round decided by the clock: the higher HP share, equal = tie. */
    public static int byHp(double hp0, double maxHp0, double hp1, double maxHp1) {
        final double a = maxHp0 <= 0 ? 0 : hp0 / maxHp0;
        final double b = maxHp1 <= 0 ? 0 : hp1 / maxHp1;
        if (Math.abs(a - b) < 1e-9) {
            return TIE;
        }
        return a > b ? 0 : 1;
    }

    public void round(int winner) {
        if (finished()) {
            throw new IllegalStateException("match is over");
        }
        if ((winner != TIE) && (winner != 0) && (winner != 1)) {
            throw new IllegalArgumentException("winner " + winner);
        }
        played++;
        if (winner != TIE) {
            wins[winner]++;
        }
    }

    /** The side leaves (disconnect, left the zone): the other side wins the match at once. */
    public void forfeit(int loser) {
        if (!finished()) {
            forfeitLoser = loser;
        }
    }

    public boolean finished() {
        return (forfeitLoser != TIE) || (wins[0] > (bestOf / 2)) || (wins[1] > (bestOf / 2)) || (played >= bestOf);
    }

    /** Winner side of a finished match, or TIE. */
    public int winner() {
        if (forfeitLoser != TIE) {
            return 1 - forfeitLoser;
        }
        if (wins[0] == wins[1]) {
            return TIE;
        }
        return wins[0] > wins[1] ? 0 : 1;
    }

    public boolean forfeited() {
        return forfeitLoser != TIE;
    }

    public int wins(int side) {
        return wins[side];
    }

    public int played() {
        return played;
    }

    /** Number of the next round (1-based). */
    public int nextRound() {
        return played + 1;
    }
}
