package org.l2start.modules.arena;

/**
 * Pure capture / scoring for Dominion control points A, B, C.
 * Standing uncontested (or with a numerical advantage) fills a 0..1 progress bar over {@code captureSeconds}.
 * Held points tick victory score and passive adena for the owning side.
 */
final class DominionCapture {
    enum Owner {
        NEUTRAL,
        BLUE,
        RED
    }

    enum PointId {
        A(1),
        B(2),
        C(1);

        private final int weight;

        PointId(int weight) {
            this.weight = weight;
        }

        int weight() {
            return weight;
        }
    }

    /** Mutable state of one altar. Progress is 0..1 toward {@link #capturing}. */
    static final class Point {
        final PointId id;
        Owner owner = Owner.NEUTRAL;
        /** Side currently filling the bar; NEUTRAL when idle or contested. */
        Owner capturing = Owner.NEUTRAL;
        double progress;

        Point(PointId id) {
            this.id = id;
        }
    }

    private DominionCapture() {
    }

    /** Who has numerical advantage in the radius. Equal non-zero = contested (NEUTRAL). */
    static Owner advantage(int blue, int red) {
        if ((blue <= 0) && (red <= 0)) {
            return Owner.NEUTRAL;
        }
        if (blue == red) {
            return Owner.NEUTRAL;
        }
        return blue > red ? Owner.BLUE : Owner.RED;
    }

    /**
     * Advance capture for {@code dtMs}. Contested or empty → progress decays toward 0.
     * Advantage matching the owner with a full bar keeps the owner; opposing advantage flips via progress.
     *
     * @return true when ownership just changed
     */
    static boolean tick(Point point, Owner adv, long dtMs, int captureSeconds) {
        if ((point == null) || (dtMs <= 0) || (captureSeconds <= 0)) {
            return false;
        }
        final double step = dtMs / (captureSeconds * 1000.0);
        if (adv == Owner.NEUTRAL) {
            point.capturing = Owner.NEUTRAL;
            point.progress = Math.max(0, point.progress - step);
            return false;
        }
        if (adv == point.owner) {
            point.capturing = Owner.NEUTRAL;
            point.progress = 0;
            return false;
        }
        if (point.capturing != adv) {
            point.capturing = adv;
            point.progress = 0;
        }
        point.progress = Math.min(1.0, point.progress + step);
        if (point.progress >= 1.0 - 1e-9) {
            point.owner = adv;
            point.capturing = Owner.NEUTRAL;
            point.progress = 0;
            return true;
        }
        return false;
    }

    /** Victory points for one hold tick of this point (B uses {@code centerMul}, default 2). */
    static int holdScore(Point point, int baseScore, int centerMul) {
        if ((point == null) || (point.owner == Owner.NEUTRAL) || (baseScore <= 0)) {
            return 0;
        }
        final int mul = (point.id == PointId.B) ? Math.max(1, centerMul) : 1;
        return baseScore * point.id.weight() * mul / Math.max(1, point.id.weight());
    }

    /**
     * Hold score for point B is {@code baseScore * centerMul}; A and C are {@code baseScore}.
     * Kept explicit so tests do not depend on weight quirks.
     */
    static int scoreFor(PointId id, int baseScore, int centerMul) {
        if ((id == null) || (baseScore <= 0)) {
            return 0;
        }
        if (id == PointId.B) {
            return baseScore * Math.max(1, centerMul);
        }
        return baseScore;
    }

    /** Passive adena paid to each living owner-side member per hold tick. */
    static long holdAdena(Point point, long baseAdena, int centerMul) {
        if ((point == null) || (point.owner == Owner.NEUTRAL) || (baseAdena <= 0)) {
            return 0;
        }
        return scoreFor(point.id, (int) Math.min(Integer.MAX_VALUE, baseAdena), centerMul);
    }

    /** Inside capture radius (horizontal distance, Z ignored for the pure rule). */
    static boolean inRadius(int px, int py, int cx, int cy, int radius) {
        if (radius <= 0) {
            return false;
        }
        final long dx = (long) px - cx;
        final long dy = (long) py - cy;
        return (dx * dx) + (dy * dy) <= (long) radius * radius;
    }

    /** Title text key suffix for an altar: neutral / blue / red. */
    static String ownerKey(Owner owner) {
        if (owner == Owner.BLUE) {
            return "blue";
        }
        if (owner == Owner.RED) {
            return "red";
        }
        return "neutral";
    }
}
