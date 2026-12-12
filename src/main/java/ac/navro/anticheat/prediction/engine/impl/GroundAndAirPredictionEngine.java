package ac.navro.anticheat.prediction.engine.impl;

import ac.navro.anticheat.collision.ScaffoldingCollision;
import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.data.vanilla.StatusEffect;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.block.StickyBlockPhysics;
import ac.navro.anticheat.prediction.engine.base.PredictionEngine;
import ac.navro.anticheat.prediction.physics.GroundAirMovement;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.util.math.Vec3;

public class GroundAndAirPredictionEngine extends PredictionEngine {
    private float prevSlipperiness = 0.6F;

    public GroundAndAirPredictionEngine(PlayerSimulation player) {
        super(player);
    }

    @Override
    public Vec3 travel(Vec3 vec3) {
        org.cloudburstmc.math.vector.Vector3i blockPos =
                player.getBlockPosBelowThatAffectsMyMovement();
        var surface = player.compensatedWorld.getBlockState(blockPos, 0);

        this.prevSlipperiness =
                player.onGround
                        ? surface.isAir()
                                        && surface.getNetworkState().declaredSlipperiness() == null
                                ? 0.6F
                                : surface.getFriction()
                        : 1.0F;

        player.collisionAirSlipperiness = this.prevSlipperiness;
        final Vec3 result = this.halfRelativeMovementCalculate(vec3, this.prevSlipperiness);

        return result;
    }

    @Override
    public void finalizeMovement() {

        final StatusEffect effect = player.getEffect(NativeIds.Effect.LEVITATION);
        if (MovementPhysics.usesLegacyMovement(player.livePlayer.protocolVersion())) {

            ClimbableBlockPhysics.applyAutoClimb(player);



            boolean hasGravity = !Boolean.FALSE.equals(player.livePlayer.gravityState());
            boolean slowFalling =
                    !(player.velocity.y >= 0) && player.hasEffect(NativeIds.Effect.SLOW_FALLING);
            if (effect == null && hasGravity && slowFalling) player.fallDistance = 0;
            player.velocity =
                    GroundAirMovement.finalizeMovement(
                            player.velocity,
                            effect == null ? null : effect.amplifier(),
                            StickyBlockPhysics.resolveGravityDelta(
                                    player, slowFalling ? -.01F : -.08F),
                            this.prevSlipperiness,
                            hasGravity,
                            false,
                            player.legacyFlightFrictionModifier);
            player.bounceGravityCorrection = null;
            return;
        }
        final boolean historicalClimbing =
                ClimbableBlockPhysics.usesHistoricalClimbing(player.livePlayer.protocolVersion());
        if (historicalClimbing) ClimbableBlockPhysics.applyAutoClimb(player);
        if (MovementPhysics.usesNativeGroundFinalization(player.livePlayer.protocolVersion())
                && ((player.livePlayer.protocolVersion() != 340
                                && player.livePlayer.protocolVersion() != 354
                                && player.livePlayer.protocolVersion() != 361)
                        || !player.livePlayer.flying())) {


            boolean hasGravity = !Boolean.FALSE.equals(player.livePlayer.gravityState());
            boolean fallThrough =
                    player.getFlagTracker().has(ScaffoldingCollision.DESCEND_THROUGH_BLOCK_FLAG);

            if (player.livePlayer.protocolVersion() == 340
                    || player.livePlayer.protocolVersion() == 354
                    || player.livePlayer.protocolVersion() == 361)
                fallThrough &=
                        player.getFlagTracker().has("IN_SCAFFOLDING")
                                || player.getFlagTracker().has("OVER_SCAFFOLDING");


            boolean slowFalling =
                    !(player.velocity.y >= 0) && player.hasEffect(NativeIds.Effect.SLOW_FALLING);
            if (effect == null && hasGravity && !fallThrough && slowFalling)
                player.fallDistance = 0;
            player.velocity =
                    GroundAirMovement.finalizeMovement(
                            player.velocity,
                            effect == null ? null : effect.amplifier(),
                            StickyBlockPhysics.resolveGravityDelta(
                                    player, slowFalling ? -.01F : -.08F),
                            this.prevSlipperiness,
                            hasGravity,
                            fallThrough,
                            player.legacyFlightFrictionModifier);
            player.bounceGravityCorrection = null;
            return;
        }
        if (effect != null) {
            player.velocity.y += (0.05f * (effect.amplifier() + 1) - player.velocity.y) * 0.2f;
        } else if (!(player.getFlagTracker().has(ScaffoldingCollision.DESCEND_THROUGH_BLOCK_FLAG)
                && (player.getFlagTracker().has("IN_SCAFFOLDING")
                        || player.getFlagTracker().has("OVER_SCAFFOLDING")))) {
            player.velocity.y +=
                    StickyBlockPhysics.resolveGravityDelta(player, -player.getEffectiveGravity());
        }

        player.bounceGravityCorrection = null;
        player.velocity.y *= 0.98F;

        if (!historicalClimbing) ClimbableBlockPhysics.applyAutoClimb(player);

        float g = this.prevSlipperiness * 0.91F;
        player.velocity = player.velocity.multiply(g, 1, g);
    }

    private Vec3 halfRelativeMovementCalculate(Vec3 vec3, float f) {
        vec3 = this.moveRelative(vec3, player.getFrictionInfluencedSpeed(f));
        return this.applyClimbingSpeed(vec3);
    }
}
