package io.github.finkkk.unboundtweaks.space.physics;

import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

final class PhysicsArrivalMotion {
    // Sable's rigid bodies use blocks per second. Minecraft entity motion is in blocks per tick.
    static final double MAX_ORBIT_SPEED = 20.0;
    static final double MAX_PASSENGER_SPEED = 1.0;

    private PhysicsArrivalMotion() {}

    static double groupScale(Iterable<ServerSubLevel> group) {
        double fastest = MAX_ORBIT_SPEED;
        for (ServerSubLevel member : group) {
            var handle = RigidBodyHandle.of(member);
            if (handle != null && handle.isValid()) {
                double speed = handle.getLinearVelocity().length();
                if (Double.isFinite(speed)) {
                    fastest = Math.max(fastest, speed);
                }
            }
        }
        // Scaling every body equally preserves the proportions of a connected ship's motion.
        return MAX_ORBIT_SPEED / fastest;
    }

    static Vector3d limitBody(Vector3d velocity, double scale) {
        return velocity.isFinite() ? velocity.mul(scale) : velocity.zero();
    }

    static Vec3 limitPassenger(Vec3 velocity) {
        if (!Double.isFinite(velocity.x) || !Double.isFinite(velocity.y) || !Double.isFinite(velocity.z)) {
            return Vec3.ZERO;
        }
        double speed = velocity.length();
        return speed > MAX_PASSENGER_SPEED ? velocity.scale(MAX_PASSENGER_SPEED / speed) : velocity;
    }
}
