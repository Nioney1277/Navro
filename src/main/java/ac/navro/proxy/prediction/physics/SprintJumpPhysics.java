package ac.navro.proxy.prediction.physics;

import ac.navro.anticheat.util.VanillaTrigMath;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.prediction.engine.VelocityType;

public final class SprintJumpPhysics {
    private SprintJumpPhysics() { }

    public static Vec3 apply(final Vec3 velocity, final float yaw) {
        final float radians = yaw * MathUtil.DEGREE_TO_RAD;
        return velocity.add(-VanillaTrigMath.sin(radians) * 0.2F, 0,
                VanillaTrigMath.cos(radians) * 0.2F);
    }
}
