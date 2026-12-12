package ac.navro.anticheat.prediction.engine.impl.fluid;

import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.block.StickyBlockPhysics;
import ac.navro.anticheat.prediction.engine.base.PredictionEngine;
import ac.navro.anticheat.prediction.fluid.FluidMovement;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.util.math.Vec3;

public class LavaPredictionEngine extends PredictionEngine {
    public LavaPredictionEngine(PlayerSimulation player) {
        super(player);
    }

    @Override
    public Vec3 travel(Vec3 velocity) {
        if (MovementPhysics.usesNativeFluidArithmetic(player.livePlayer.protocolVersion())) {
            return MovementPhysics.moveRelative(
                    player.livePlayer.protocolVersion(),
                    velocity,
                    player.input,
                    MovementPhysics.lavaSpeed(player.livePlayer.protocolVersion(), 0.02F),
                    player.yaw);
        }
        final Vec3 moved =
                FluidMovement.moveRelative(
                        velocity, player.input, player.getLavaSpeed(), player.yaw);
        final boolean halt = ClimbableBlockPhysics.hasClimbHaltAtFeet(player);
        return new Vec3(
                moved.x,
                FluidMovement.lavaClimbVelocity(
                        moved.y,
                        FluidMovement.isClimbing(player),
                        player.getFlagTracker().has("SNEAKING"),
                        halt),
                moved.z);
    }

    @Override
    public void finalizeMovement() {
        if (MovementPhysics.usesNativeFluidArithmetic(player.livePlayer.protocolVersion())) {
            player.velocity =
                    MovementPhysics.finalizeLava(
                            player.livePlayer.protocolVersion(), player.velocity);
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
