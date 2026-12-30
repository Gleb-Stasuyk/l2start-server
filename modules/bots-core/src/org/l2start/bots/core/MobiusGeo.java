package org.l2start.bots.core;

import java.util.Optional;
import java.util.Random;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2start.bots.api.Geo;
import org.l2start.bots.api.Pos;

/**
 * {@link Geo} on the stock GeoEngine (without geodata it answers "yes, flat").
 * Door/fence checks use {@link #instanceId}: world = 0; arena/Dominion/Defense matches use the
 * bot's instance so open instance doors are not blocked by closed world copies of the same template.
 */
final class MobiusGeo implements Geo {
    /** World (instance 0) geo — villages, hunting, director scatter. */
    static final MobiusGeo INSTANCE = new MobiusGeo(0);

    private final int instanceId;

    MobiusGeo(int instanceId) {
        this.instanceId = Math.max(0, instanceId);
    }

    @Override
    public boolean canMoveTo(Pos a, Pos b) {
        return GeoEngine.getInstance().canMoveToTarget(a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), instanceId);
    }

    @Override
    public boolean canSee(Pos a, Pos b) {
        return GeoEngine.getInstance().canSeeTarget(a.x(), a.y(), a.z(), b.x(), b.y(), b.z());
    }

    @Override
    public boolean pathfinding() {
        return org.l2jmobius.gameserver.config.GeoEngineConfig.PATHFINDING > 0;
    }

    @Override
    public boolean water(Pos p) {
        return water(p.x(), p.y(), p.z());
    }

    /** Inside a stock water zone (sea, lakes, the canals of Heine): a bot never goes there on its own. */
    static boolean water(int x, int y, int z) {
        return org.l2jmobius.gameserver.managers.ZoneManager.getInstance().getZone(x, y, z, org.l2jmobius.gameserver.entity.zone.type.WaterZone.class) != null;
    }

    @Override
    public int height(Pos p) {
        return GeoEngine.getInstance().getHeight(p.x(), p.y(), p.z());
    }

    @Override
    public Optional<Pos> randomReachablePoint(Pos center, int radius, Random rnd) {
        final GeoEngine geo = GeoEngine.getInstance();
        for (int i = 0; i < 10; i++) {
            final double a = rnd.nextDouble() * Math.PI * 2;
            final double d = Math.sqrt(rnd.nextDouble()) * radius;
            final int x = center.x() + (int) (Math.cos(a) * d);
            final int y = center.y() + (int) (Math.sin(a) * d);
            final int z = geo.getHeight(x, y, center.z());
            if ((Math.abs(z - center.z()) < 500) && !water(x, y, z)
                    && geo.canMoveToTarget(center.x(), center.y(), center.z(), x, y, z, instanceId)) {
                return Optional.of(new Pos(x, y, z));
            }
        }
        return Optional.empty();
    }
}
