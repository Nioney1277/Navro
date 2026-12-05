package ac.navro.proxy.prediction.engine;

import ac.navro.proxy.prediction.physics.MovementPhysics;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.prediction.environment.ClimbableBlockPhysics;
import ac.navro.proxy.prediction.state.PredictionContext;

public abstract class PredictionEngine {
    protected final PredictionContext player;
    protected PredictionEngine(PredictionContext player){this.player=player;}

    public abstract Vec3 travel(Vec3 vec3);
    public abstract void finalizeMovement();

    protected final Vec3 moveRelative(Vec3 delta, float f) {
        return MovementPhysics.moveRelative(player.wire.protocolVersion(), delta, player.input, f, player.yaw);
    }

    protected final Vec3 applyClimbingSpeed(final Vec3 motion) {
        return ClimbableBlockPhysics.clampDownwardMovement(player, motion);
    }
}
