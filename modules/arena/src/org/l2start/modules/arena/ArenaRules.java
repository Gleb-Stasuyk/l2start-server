package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Pure rules of the closed arena world (no Mobius types: unit tested). */
public final class ArenaRules {
    /** A point x, y, z, heading. */
    public record Point(int x, int y, int z, int heading) {
        public long distance2dSq(int ox, int oy) {
            final long dx = (long) ox - x;
            final long dy = (long) oy - y;
            return (dx * dx) + (dy * dy);
        }
    }

    /** What to do with a player after a check. */
    public enum Action {
        STAY,
        RETURN_TO_LOBBY
    }

    private ArenaRules() {
    }

    /**
     * "x,y,z" or "x,y,z,heading" (spaces allowed). Heading defaults to 0.
     * @throws IllegalArgumentException when the text is not 3 or 4 integers
     */
    public static Point parsePoint(String text) {
        if (text == null) {
            throw new IllegalArgumentException("lobby point is empty");
        }
        final String[] parts = text.trim().split("\\s*,\\s*");
        if ((parts.length < 3) || (parts.length > 4)) {
            throw new IllegalArgumentException("lobby point must be x,y,z[,heading]: '" + text + "'");
        }
        try {
            final int heading = parts.length == 4 ? Integer.parseInt(parts[3]) : 0;
            if ((heading < 0) || (heading > 65535)) {
                throw new IllegalArgumentException("heading must be 0..65535: '" + text + "'");
            }
            return new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), heading);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("lobby point must be integers x,y,z[,heading]: '" + text + "'", e);
        }
    }

    /** Trimmed, non-empty, de-duplicated (case-insensitive, first spelling kept) zone names in order. */
    public static List<String> zoneNames(List<String> raw) {
        final Set<String> seen = new LinkedHashSet<>();
        final List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String s : raw) {
            final String name = s == null ? "" : s.trim();
            if (!name.isEmpty() && seen.add(name.toLowerCase(Locale.ROOT))) {
                out.add(name);
            }
        }
        return out;
    }

    /**
     * @param arenaMode the module's ArenaMode
     * @param gm the player is a GM
     * @param gmFree GMs may go anywhere
     * @param inside the player is inside the allowed area
     */
    public static Action decide(boolean arenaMode, boolean gm, boolean gmFree, boolean inside) {
        if (!arenaMode || inside || (gm && gmFree)) {
            return Action.STAY;
        }
        return Action.RETURN_TO_LOBBY;
    }

    /** The fallback area (no allowed zone exists): within {@code radius} of the lobby, 2D. */
    public static boolean insideFallback(Point lobby, int radius, int x, int y) {
        return lobby.distance2dSq(x, y) <= ((long) radius * radius);
    }
}
