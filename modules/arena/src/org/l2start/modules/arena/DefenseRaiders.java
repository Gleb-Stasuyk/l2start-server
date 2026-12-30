package org.l2start.modules.arena;

import java.util.List;
import java.util.Map;

/**
 * Hostile bot packs that join mid-wave: spawn timing, class lineups, and the inbound approach route.
 * Spawn and combat are applied by {@link ArenaDefense}.
 */
final class DefenseRaiders {
    /** Wave 3: Sagittarius, Moonlight Sentinel, Phoenix Knight, Fortune Seeker. */
    static final List<Integer> WAVE3 = List.of(92, 102, 90, 117);
    /** Wave 8: five dwarves (Fortune Seeker / Maestro). */
    static final List<Integer> WAVE8 = List.of(117, 118, 117, 118, 117);
    /** Wave 12: six archers. */
    static final List<Integer> WAVE12 = List.of(92, 102, 109, 92, 102, 109);
    /** Wave 18: 2 mages, 2 tanks, 2 daggers, 2 archers (no summoners). */
    static final List<Integer> WAVE18 = List.of(94, 103, 90, 91, 93, 108, 92, 102);

    /** Alias of {@link #WAVE3} for older call sites. */
    static final List<Integer> CLASSES = WAVE3;
    /** First pack wave (historical). Prefer {@link #hasPack(int)}. */
    static final int WAVE = 3;

    private static final Map<Integer, List<Integer>> PACKS = Map.of(
        3, WAVE3,
        8, WAVE8,
        12, WAVE12,
        18, WAVE18);

    /**
     * Full inbound route — same points as {@code ArenaDefense.ANCHORS}.
     * 0 spawn approach, 1 bridge entry, 2 outer gate, 3 yard crystal, 4 inner gate, 5 hall crystal.
     * Raiders keep marching this path after the outer gate until a defender is in {@link #ENGAGE_RANGE}
     * (olympiad AI only sees rivals within ~2200; the court is ~3800 from the gate).
     */
    static final int[][] INBOUND = {
        { 86276, -19588, -1912 },
        { 86228, -19300, -1896 },
        { 85420, -18294, -1792 },
        { 82800, -16000, -1888 },
        { 81344, -15440, -1824 },
        { 80150, -15440, -1800 }
    };
    /**
     * Bridge segment only (spawn → outer gate). Kept for {@link #onBridge} geometry and older tests.
     */
    static final int[][] BRIDGE = {
        INBOUND[0],
        INBOUND[1],
        INBOUND[2]
    };
    /** Same as {@code ArenaDefense.ANCHORS[0]} / {@link #BRIDGE}[0]. */
    static final int[] SPAWN = BRIDGE[0];
    /** Last bridge anchor index before the yard. */
    static final int BRIDGE_LAST = 2;
    /** Soft arrive radius — 130 left one laterally-offset raider stuck and froze the pack unlock. */
    static final int ARRIVE_RANGE = 200;
    /** Unlock olympiad hunt once a defender is this close (inside stronghold, including inner hall). */
    static final int ENGAGE_RANGE = 1200;

    private DefenseRaiders() {
    }

    /** Class lineup for a mid-wave pack, or empty when this wave has none. */
    static List<Integer> classes(int wave) {
        return PACKS.getOrDefault(wave, List.of());
    }

    static boolean hasPack(int wave) {
        return PACKS.containsKey(wave);
    }

    /**
     * Mid-wave threshold: at least half of the planned mobs have already entered the field
     * (spawned count, including those already dead — not the current living mob list).
     */
    static int midCount(int planned) {
        if (planned <= 0) {
            return 1;
        }
        return (planned + 1) / 2;
    }

    /**
     * True once on a pack wave when enough mobs have entered ({@code spawned} = cumulative
     * entries this wave, not {@code living}) and the pack was not started yet.
     */
    static boolean shouldSpawn(int wave, int spawned, int planned, boolean already) {
        return !already && hasPack(wave) && (planned > 0) && (spawned >= midCount(planned));
    }

    /** Level of the pack: strongest living defender, clamped to a fightable band for this wave. */
    static int level(int partyMaxLevel) {
        return Math.max(20, Math.min(80, partyMaxLevel));
    }

    /**
     * Still on the spawn side of the outer gate (same geometry as {@code ArenaDefense.onBridge}).
     * Unit vector points from the bridge exit back toward the spawn approach.
     * <p>
     * The last bridge point sits on this half-plane boundary. Lateral pack spread can leave a raider
     * slightly on the spawn side even after arriving at that point — inbound march continues into
     * the yard regardless; use {@link #inboundDone} to unlock fighting.
     */
    static boolean onBridge(int x, int y) {
        final long dx = (long) x - BRIDGE[BRIDGE_LAST][0];
        final long dy = (long) y - BRIDGE[BRIDGE_LAST][1];
        return ((dx * (BRIDGE[0][0] - BRIDGE[BRIDGE_LAST][0])) + (dy * (BRIDGE[0][1] - BRIDGE[BRIDGE_LAST][1]))) > 0;
    }

    /**
     * Next inbound-route anchor index for a raider at ({@code x},{@code y}).
     * Returns {@code INBOUND.length} when past the last point.
     */
    static int nextInboundAnchor(int x, int y, int prevIdx) {
        final int cap = INBOUND.length;
        int idx = Math.max(1, Math.min(prevIdx, cap));
        final long arrive2 = (long) ARRIVE_RANGE * ARRIVE_RANGE;
        while (idx < cap) {
            final long dx = (long) INBOUND[idx][0] - x;
            final long dy = (long) INBOUND[idx][1] - y;
            if (((dx * dx) + (dy * dy)) > arrive2) {
                break;
            }
            idx++;
        }
        return idx;
    }

    /** @deprecated use {@link #nextInboundAnchor}; kept for call sites / tests that still say bridge. */
    @Deprecated
    static int nextBridgeAnchor(int x, int y, int prevIdx) {
        return nextInboundAnchor(x, y, prevIdx);
    }

    /**
     * True when this raider may hunt defenders: a defender is in {@link #ENGAGE_RANGE}, or the inbound
     * route is finished (hall crystal). One raider still short of an intermediate anchor must not block
     * the others — unlock is per-raider.
     */
    static boolean inboundDone(int marchedIdx, boolean defenderInEngage) {
        return defenderInEngage || (marchedIdx >= INBOUND.length);
    }

    /**
     * Bridge-only arrival (outer gate). Prefer {@link #inboundDone} for live unlock.
     */
    static boolean approachDone(int x, int y, int marchedIdx) {
        return (marchedIdx >= BRIDGE.length) || !onBridge(x, y);
    }
}
