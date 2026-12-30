package org.l2start.modules.arena;

import java.util.List;
import java.util.Map;

/**
 * Hostile bot packs that join mid-wave: spawn timing, class lineups, and the bridge approach route.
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
     * Bridge approach route — same points as {@code ArenaDefense.ANCHORS[0..BRIDGE_LAST]}.
     * 0 spawn approach (south of the outer gates), 1 bridge entry, 2 outer gate / bridge exit.
     */
    static final int[][] BRIDGE = {
        { 86276, -19588, -1912 },
        { 86228, -19300, -1896 },
        { 85420, -18294, -1792 }
    };
    /** Same as {@code ArenaDefense.ANCHORS[0]} / {@link #BRIDGE}[0]. */
    static final int[] SPAWN = BRIDGE[0];
    /** Last bridge anchor index before the yard. */
    static final int BRIDGE_LAST = 2;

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
     * The last route point sits on this half-plane boundary. Lateral pack spread can leave a raider
     * slightly on the spawn side even after arriving at that point — use {@link #approachDone} to
     * end the approach, not {@code onBridge} alone.
     */
    static boolean onBridge(int x, int y) {
        final long dx = (long) x - BRIDGE[BRIDGE_LAST][0];
        final long dy = (long) y - BRIDGE[BRIDGE_LAST][1];
        return ((dx * (BRIDGE[0][0] - BRIDGE[BRIDGE_LAST][0])) + (dy * (BRIDGE[0][1] - BRIDGE[BRIDGE_LAST][1]))) > 0;
    }

    /**
     * Next bridge-route anchor index for a raider at ({@code x},{@code y}).
     * Returns {@code BRIDGE.length} when past the last bridge point (ready to fight).
     */
    static int nextBridgeAnchor(int x, int y, int prevIdx) {
        final int cap = BRIDGE.length;
        int idx = Math.max(1, Math.min(prevIdx, cap));
        while (idx < cap) {
            final long dx = (long) BRIDGE[idx][0] - x;
            final long dy = (long) BRIDGE[idx][1] - y;
            if (((dx * dx) + (dy * dy)) > (130L * 130L)) {
                break;
            }
            idx++;
        }
        return idx;
    }

    /**
     * True when this raider has finished the bridge approach and may hunt defenders.
     * Arrival at the last anchor ({@code marchedIdx >= BRIDGE.length}) counts even if lateral
     * spread still leaves the bot on the spawn side of {@link #onBridge} — otherwise the pack
     * never unlocks and stalls the wave at the outer gate.
     */
    static boolean approachDone(int x, int y, int marchedIdx) {
        return (marchedIdx >= BRIDGE.length) || !onBridge(x, y);
    }
}
