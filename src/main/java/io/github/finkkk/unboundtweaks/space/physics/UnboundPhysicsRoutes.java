package io.github.finkkk.unboundtweaks.space.physics;

import io.github.finkkk.unboundtweaks.ServerAccess;
import io.github.finkkk.unboundtweaks.TweaksConfig.PhysicsSpaceflightOptions;
import java.util.Collection;
import java.util.List;
import me.moltea.unbound.progress.ProgressManager;
import me.moltea.unbound.rocket.World;
import me.moltea.unbound.space.Orbit;
import me.moltea.unbound.space.ShipTravel;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.small.Wanderer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

final class UnboundPhysicsRoutes {
    static final String MESSAGE = "message.unboundtweaks.physics.";

    private UnboundPhysicsRoutes() {}

    static Route departure(ServerLevel source, double x, double z) {
        SpaceMap.Body body = SpaceMap.bodyOf(source.dimension());
        var target = source.getServer().getLevel(SpaceMap.spaceOf(body));
        if (target == null) {
            return null;
        }
        Vec3 radial = Orbit.frame(Wanderer.localX(body, x), z, Orbit.span(body)).up();
        double radius = Math.max(body.exit(), body.entry()) + 32;
        Vec3 orbit = body.center().add(radial.scale(radius));
        double floor = target.getMinBuildHeight() + 64;
        // High bodies can be intentionally placed above build height. Keep their arrival band near the body's orbit.
        double ceiling = Math.max(target.getMaxBuildHeight() - 16, body.center().y + 64);
        double arrivalY = Mth.clamp(orbit.y, Math.min(floor, ceiling), ceiling);
        if (arrivalY != orbit.y) {
            double dy = arrivalY - body.center().y;
            double distance = Math.sqrt(Math.max(0, radius * radius - dy * dy));
            Vec3 horizontal = new Vec3(radial.x, 0, radial.z).normalize();
            if (horizontal.lengthSqr() == 0) {
                horizontal = new Vec3(1, 0, 0);
            }
            orbit = body.center().add(horizontal.scale(distance)).add(0, dy, 0);
        }
        return new Route(target, orbit, body, false);
    }

    static Route reentry(ServerLevel source, Collection<SpaceMap.Body> bodies, Vec3 previous, Vec3 current) {
        SpaceMap.Body first = null;
        ServerLevel target = null;
        double firstHit = Double.POSITIVE_INFINITY;
        for (SpaceMap.Body body : bodies) {
            if (body.world() == null || !body.open() || body.star()) {
                continue;
            }
            double fraction = entryFraction(previous, current, body.center(), body.entry());
            if (fraction >= firstHit) {
                continue;
            }
            var candidate = source.getServer().getLevel(body.world().dimension());
            if (candidate == null || candidate == source) {
                continue;
            }
            first = body;
            target = candidate;
            firstHit = fraction;
        }
        if (first == null) {
            return null;
        }
        Vec3 radial = previous.lerp(current, firstHit).subtract(first.center());
        double[] surface = Orbit.world(radial.lengthSqr() > 1e-8 ? radial : new Vec3(0, 1, 0), Orbit.span(first));
        var border = target.getWorldBorder();
        double margin = Math.min(32, border.getSize() / 4);
        double x = Mth.clamp(Wanderer.worldX(first, surface[0]), border.getMinX() + margin, border.getMaxX() - margin);
        double z = Mth.clamp(surface[1], border.getMinZ() + margin, border.getMaxZ() - margin);
        int y = Math.min(target.getMaxBuildHeight() - 16, ShipTravel.exitHeight(target) - 24);
        return new Route(target, new Vec3(x, y, z), first, true);
    }

    static double entryFraction(Vec3 from, Vec3 to, Vec3 center, double radius) {
        // Most crossings miss every body. Test the segment without allocating intermediate vectors.
        double offsetX = from.x - center.x;
        double offsetY = from.y - center.y;
        double offsetZ = from.z - center.z;
        double distance = offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ - radius * radius;
        if (distance <= 0) {
            return 0;
        }
        double travelX = to.x - from.x;
        double travelY = to.y - from.y;
        double travelZ = to.z - from.z;
        double lengthSquared = travelX * travelX + travelY * travelY + travelZ * travelZ;
        double projection = offsetX * travelX + offsetY * travelY + offsetZ * travelZ;
        double discriminant = projection * projection - lengthSquared * distance;
        if (lengthSquared == 0 || projection >= 0 || discriminant < 0) {
            return Double.POSITIVE_INFINITY;
        }
        double fraction = (-projection - Math.sqrt(discriminant)) / lengthSquared;
        return fraction <= 1 ? fraction : Double.POSITIVE_INFINITY;
    }

    record Route(ServerLevel target, Vec3 arrival, SpaceMap.Body body, boolean reentry) {
        Vector3d targetPosition() {
            return new Vector3d(arrival.x, arrival.y, arrival.z);
        }

        Component denial(List<ServerPlayer> crew, PhysicsSpaceflightOptions options) {
            if (!options.enabled()) {
                return Component.translatable(MESSAGE + "disabled");
            }
            if (reentry && options.requirePlanetUnlock()
                    && crew.stream().noneMatch(player -> ServerAccess.isOperator(player) || SpaceMap.landable(body, player))) {
                return Component.translatable(MESSAGE + "locked", SpaceMap.name(body));
            }
            int required = options.minVisitedPlanets();
            if (!reentry && required > 0) {
                int mostVisited = crew.stream().mapToInt(Route::visitedPlanets).max().orElse(0);
                if (mostVisited < required) {
                    return Component.translatable(MESSAGE + "min_planets", required, mostVisited);
                }
            }
            return null;
        }

        private static int visitedPlanets(ServerPlayer player) {
            var progress = ProgressManager.of(player);
            return (int) SpaceMap.spaces().stream().flatMap(space -> SpaceMap.bodies(space).stream())
                    .filter(body -> !body.star()).map(SpaceMap.Body::world).filter(world -> world != null)
                    .filter(world -> SpaceMap.visited(world, progress)).map(World::dimension).distinct().count();
        }
    }
}
