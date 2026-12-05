package ac.navro.proxy.prediction.physics;

import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.common.data.NativeIds;
import ac.navro.proxy.prediction.environment.StickyBlockPhysics;
import ac.navro.proxy.prediction.state.PredictionContext;
import java.util.List;

public final class GroundAirCollisionReplay {
    public record Finish(Vec3 velocity, boolean horizontal, boolean vertical, boolean grounded) { }
    private GroundAirCollisionReplay() { }

    public static Finish finish(PredictionContext player, Box body, Vec3 submitted,
                                Vec3 resolved, List<CollisionShapeEntry> entries) {
        return finish(player, body, submitted, resolved, entries, player.collisionStartVelocity);
    }

    public static Finish finish(PredictionContext player, Box body, Vec3 submitted,
                                Vec3 resolved, List<CollisionShapeEntry> entries, Vec3 startVelocity) {
        if (startVelocity == null || player.fluidPrediction.liquids == null
                || body == null || !body.isValid() || !Float.isFinite(player.collisionAirSlipperiness)
                || player.collisionStartSlowed || player.noClip() || player.wire.flying()
                || player.isInLava() || player.fluidPrediction.waterTravel
                || player.getFlagTracker().has("GLIDING") || player.getFlagTracker().has("IN_SCAFFOLDING")
                || player.getFlagTracker().has("OVER_SCAFFOLDING")
                || player.thisTickSpinAttack || player.autoSpinAttackTicks > 0
                || !ordinaryBlocks(player, player.predictionStartBoundingBox.union(body))) return null;

        boolean exactContact = MovementPhysics.usesLegacyMovement(player.wire.protocolVersion())
                || player.wire.protocolVersion() == 354;
        boolean x = exactContact ? submitted.x != resolved.x : !MathUtil.equal(submitted.x, resolved.x);
        boolean z = exactContact ? submitted.z != resolved.z : !MathUtil.equal(submitted.z, resolved.z);
        boolean y = submitted.y != resolved.y;
        boolean ground = y ? submitted.y < 0 : submitted.y == 0 && player.collisionStartOnGround;
        var restitution = StickyBlockPhysics.restitute(body, entries, startVelocity,
                submitted, resolved, x, y, z, player.getFlagTracker().has("SNEAKING"));
        var velocity = restitution.velocity();
        var levitation = player.getEffect(NativeIds.Effect.LEVITATION);
        float gravity = StickyBlockPhysics.resolveGravityDelta(restitution.gravityCorrection(),
                -player.getEffectiveGravity(velocity));

        velocity = (MovementPhysics.usesLegacyMovement(player.wire.protocolVersion())
                || player.wire.protocolVersion() == 354 || player.wire.protocolVersion() == 361)
                ? GroundAirMovement.finalizeMovement(velocity, levitation == null ? null : levitation.amplifier(),
                        gravity, player.collisionAirSlipperiness,
                        !Boolean.FALSE.equals(player.wire.gravityState()), false, 1F)
                : GroundAirMovement.finalizeMovement(velocity,
                        levitation == null ? null : levitation.amplifier(), gravity, player.collisionAirSlipperiness);
        return new Finish(velocity, x || z, y, ground);
    }

    private static boolean ordinaryBlocks(PredictionContext player, Box query) {
        for (int x = (int) Math.floor(query.minX); x <= (int) Math.floor(query.maxX); x++)
            for (int y = (int) Math.floor(query.minY - .2F); y <= (int) Math.floor(query.maxY); y++)
                for (int z = (int) Math.floor(query.minZ); z <= (int) Math.floor(query.maxZ); z++) {
                    var block = player.compensatedWorld.getBlockState(x, y, z, 0);
                    int id = block.nativeId();
                    if (block.isHoneyBlock() || block.isSlimeBlock() || block.isScaffolding()
                            || MovementPhysics.usesLegacyMovement(player.wire.protocolVersion()) && id == NativeIds.BlockID.SOUL_SAND
                            || block.hasClimbableProperty() || id == NativeIds.BlockID.COBWEB
                            || id == NativeIds.BlockID.SWEET_BERRY_BUSH || id == NativeIds.BlockID.POWDER_SNOW
                            || block.getNetworkState().is("minecraft:bubble_column")) return false;
                }
        return true;
    }
}
