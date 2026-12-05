package ac.navro.proxy.prediction.engine;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.prediction.environment.ClimbableBlockPhysics;
import ac.navro.proxy.prediction.environment.FluidMovement;
import ac.navro.proxy.prediction.physics.MovementPhysics;
import ac.navro.proxy.prediction.environment.StickyBlockPhysics;
import ac.navro.proxy.prediction.state.PredictionContext;

public class LavaEngine extends PredictionEngine {
    public LavaEngine(PredictionContext player) { super(player); }

    @Override public Vec3 travel(Vec3 velocity) {
        if (MovementPhysics.usesNativeFluidArithmetic(player.wire.protocolVersion())) {
            return MovementPhysics.moveRelative(player.wire.protocolVersion(), velocity, player.input, MovementPhysics.lavaSpeed(player.wire.protocolVersion(), 0.02F), player.yaw);
        }
        final Vec3 moved = FluidMovement.moveRelative(velocity, player.input, player.getLavaSpeed(), player.yaw);
        final boolean halt = ClimbableBlockPhysics.hasClimbHaltAtFeet(player);
        return new Vec3(moved.x, FluidMovement.lavaClimbVelocity(moved.y, FluidMovement.isClimbing(player),
                player.getFlagTracker().has("SNEAKING"), halt), moved.z);
    }

    @Override public void finalizeMovement() {
        if (MovementPhysics.usesNativeFluidArithmetic(player.wire.protocolVersion())) {
            player.velocity = MovementPhysics.finalizeLava(player.wire.protocolVersion(), player.velocity);
            player.bounceGravityCorrection = null;
            player.fallDistance = 0;
            return;
        }
        player.velocity = player.velocity.multiply(0.5F);
        final float gravity = player.getEffectiveGravity();
        if (gravity != 0) {
            player.velocity.y += StickyBlockPhysics.resolveGravityDelta(player, -gravity / 4.0F);
        }
        player.bounceGravityCorrection = null;
        player.fallDistance = 0;
    }
}
