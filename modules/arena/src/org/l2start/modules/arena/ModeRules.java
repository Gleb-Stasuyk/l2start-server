package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** Pure rules of the arena missions (no Mobius types: unit tested): "Волны" (solo PvE) and "Каждый сам за себя" (FFA). */
public final class ModeRules {
    private ModeRules() {
    }

    // ---------- waves ----------

    /** Mobs in wave n (1-based): base + (n-1)*step, at most max. */
    public static int waveCount(int wave, int base, int step, int max) {
        final long n = (long) Math.max(1, base) + ((long) Math.max(0, wave - 1) * Math.max(0, step));
        return (int) Math.max(1, Math.min(Math.max(1, max), n));
    }

    /** Stat multiplier of wave n: 1 + (n-1)*stepPercent/100 (HP, P./M. Atk, P./M. Def). */
    public static double waveMultiplier(int wave, int stepPercent) {
        return 1.0 + ((Math.max(0, wave - 1) * (double) Math.max(0, stepPercent)) / 100.0);
    }

    /** NPC template of mob i in wave n: the list rotates by wave, then by mob. */
    public static int waveNpc(List<Integer> npcs, int wave, int i) {
        if (npcs.isEmpty()) {
            throw new IllegalArgumentException("WavesNpcs is empty");
        }
        return npcs.get(Math.floorMod((wave - 1) + i, npcs.size()));
    }

    /** Mobs of a wave for a group: the solo count plus extraPercent % per extra participant, at most max. */
    public static int groupWaveCount(int soloCount, int participants, int extraPercent, int max) {
        final double f = 1.0 + ((Math.max(1, participants) - 1) * Math.max(0, extraPercent) / 100.0);
        return (int) Math.max(1, Math.min(Math.max(1, max), Math.round(soloCount * f)));
    }

    /**
     * One wave's mob ids in mix order: for every melee+archer+mage slots, meleeM melee, then archerA archers, then mageG mages
     * (a kind whose list is empty or whose share is 0 is left out). Lists rotate with the wave.
     */
    public static List<Integer> mixOrder(List<Integer> melee, List<Integer> archers, List<Integer> mages, int meleeShare, int archerShare, int mageShare, int wave) {
        final int m = melee.isEmpty() ? 0 : Math.max(0, meleeShare);
        final int a = archers.isEmpty() ? 0 : Math.max(0, archerShare);
        final int g = mages.isEmpty() ? 0 : Math.max(0, mageShare);
        final List<Integer> out = new ArrayList<>();
        if ((m + a + g) == 0) {
            return out;
        }
        final int period = m + a + g;
        for (int k = 0; k < period * 3; k++) {
            final int slot = k % period;
            if (slot < m) {
                out.add(melee.get(Math.floorMod((wave - 1) + k, melee.size())));
            } else if (slot < (m + a)) {
                out.add(archers.get(Math.floorMod((wave - 1) + k, archers.size())));
            } else {
                out.add(mages.get(Math.floorMod((wave - 1) + k, mages.size())));
            }
        }
        return out;
    }

    /** Best wave of a run: the last wave fully cleared (the current one if it was cleared, else the one before). */
    public static int clearedWave(int wave, boolean currentCleared) {
        return Math.max(0, currentCleared ? wave : wave - 1);
    }

    // ---------- FFA ----------

    /** One FFA fighter's score. */
    public record Score(int id, String name, int kills, int deaths) {
    }

    /** Ranking: more kills first, then fewer deaths, then name (stable display). */
    public static List<Score> rank(List<Score> scores) {
        final List<Score> out = new ArrayList<>(scores);
        out.sort(Comparator.comparingInt(Score::kills).reversed().thenComparingInt(Score::deaths).thenComparing(Score::name));
        return out;
    }

    /** Winner id: best kills, tie broken by fewer deaths; still tied (or nobody killed anyone) = draw (-1). */
    public static int winner(List<Score> scores) {
        final List<Score> r = rank(scores);
        if (r.isEmpty() || (r.get(0).kills() == 0)) {
            return -1;
        }
        if ((r.size() > 1) && (r.get(0).kills() == r.get(1).kills()) && (r.get(0).deaths() == r.get(1).deaths())) {
            return -1;
        }
        return r.get(0).id();
    }

    /** A kill counts unless killer and victim share an IP / HWID (when that anti-feed check is on) or it is a suicide. */
    public static boolean killCounts(boolean sameIpCheck, boolean sameHwidCheck, Elo.Identity killer, Elo.Identity victim, boolean self) {
        if (self) {
            return false;
        }
        if (sameIpCheck && same(killer.ip(), victim.ip())) {
            return false;
        }
        return !(sameHwidCheck && same(killer.hwid(), victim.hwid()));
    }

    private static boolean same(String a, String b) {
        return (a != null) && !a.isEmpty() && a.equals(b);
    }

    /** What the FFA queue does now. */
    public enum Start {
        WAIT,
        START,
        FILL_BOTS
    }

    /**
     * @param queued real players waiting
     * @param waitedMs how long the first one waits
     * @return START when the queue is full (max) or, after the fill time, has at least min; FILL_BOTS when after the fill time
     *         there are fewer than min (bots make up the rest); else WAIT
     */
    public static Start ffaStart(int queued, long waitedMs, int min, int max, int fillSeconds) {
        if (queued <= 0) {
            return Start.WAIT;
        }
        if (queued >= max) {
            return Start.START;
        }
        if (waitedMs < (fillSeconds * 1000L)) {
            return Start.WAIT;
        }
        return queued >= min ? Start.START : Start.FILL_BOTS;
    }

    /** Bots to add: up to min fighters, never above the free bot slots (BotMaxInWorld - bots in the world). */
    public static int botsToAdd(int players, int min, int botsInWorld, int botCap) {
        return Math.max(0, Math.min(min - players, botCap - botsInWorld));
    }

    /** A random point inside the map bounds, margin away from the edges, at the floor height of start a. */
    public static ArenaRules.Point randomPoint(ArenaMaps.ArenaMap m, int margin, Random rnd) {
        final int xMin = Math.min(m.xMin() + margin, (m.xMin() + m.xMax()) / 2);
        final int xMax = Math.max(m.xMax() - margin, xMin);
        final int yMin = Math.min(m.yMin() + margin, (m.yMin() + m.yMax()) / 2);
        final int yMax = Math.max(m.yMax() - margin, yMin);
        final int x = xMin + rnd.nextInt((xMax - xMin) + 1);
        final int y = yMin + rnd.nextInt((yMax - yMin) + 1);
        return new ArenaRules.Point(x, y, m.a().z(), rnd.nextInt(65536));
    }
}
