package ac.navro.anticheat.prediction.physics;

import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.VanillaTrigMath;

import ac.navro.anticheat.collision.PlayerCollisionWorld;
import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.fluid.FluidMovement;
import ac.navro.anticheat.util.math.*;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.*;

import java.util.*;


public final class JumpPhysics {
    private JumpPhysics() {}

    public static Vec3 jump(PlayerSimulation player, Vec3 vec3) {
        if (player.getFlagTracker().isFlying()) return vec3;
        if (MovementPhysics.usesNativeGroundFinalization(player.livePlayer.protocolVersion())
                && (player.vehicleData != null || player.flags.has("RIDING"))) return vec3;


        boolean nativeSwimmingJump =
                MovementPhysics.usesNativeSwimmingJump(player.livePlayer.protocolVersion());
        if (player.livePlayer.protocolVersion() == 332
                        || player.livePlayer.protocolVersion() == 340
                        || player.livePlayer.protocolVersion() == 354
                        || player.livePlayer.protocolVersion() == 361
                ? player.hasInput(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING)
                        || player.hasInput(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                        .START_JUMPING)
                : MovementPhysics.usesNativeFluidTravel(player.livePlayer.protocolVersion())
                        ? FluidMovement.jumpingInLiquid(player)
                        : ClimbableBlockPhysics.isJumping(player)) {
            final Vec3 swimmingJump =
                    nativeSwimmingJump
                            ? ac.navro.anticheat.prediction.fluid.FluidPrediction
                                    .legacySwimmingJump(
                                            vec3,
                                            player.isPredictionSwimming(),
                                            FluidMovement.legacySwimmingSamples(player)
                                                    .jumpSampleAir(),
                                            player.fluidPrediction.swimAmount)
                            : FluidMovement.swimmingJump(
                                    vec3,
                                    player.fluidPrediction.wasInWater,
                                    player.isPredictionSwimming(),
                                    player.fluidPrediction.headInWater,
                                    player.fluidPrediction.swimAmount);
            if (swimmingJump != null) {

                return swimmingJump;
            }
        }
        final Vec3 blockJump =
                ClimbableBlockPhysics.applyBlockJump(player, vec3, player.onClimbable());
        if (blockJump != null) return blockJump;

        boolean autoJumping =
                player.getInputData()
                        .contains(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                        .AUTO_JUMPING_IN_WATER);
        boolean jumping =
                player.getInputData()
                                .contains(
                                        org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                                .JUMPING)
                        || MovementPhysics.usesNativeFluidTravel(
                                        player.livePlayer.protocolVersion())
                                && player.getInputData()
                                        .contains(
                                                org.cloudburstmc.protocol.bedrock.data
                                                        .PlayerAuthInputData.START_JUMPING);

        boolean canJumpInWater = player.fluidPrediction.wasInWater,
                canJumpInLava = player.isInLava();
        if ((jumping || autoJumping) && (canJumpInWater || canJumpInLava)) {

            final Vec3 liquidJump =
                    FluidMovement.liquidJump(vec3, canJumpInWater, canJumpInLava, true, false);

            vec3 = liquidJump;

        } else if (player.climbJumpDelay == 0
                && player.onGround
                && player.getInputData()
                        .contains(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                        .START_JUMPING)) {
            vec3 = jumpFromGround(player, vec3);
        }

        return vec3;
    }

    private static Vec3 jumpFromGround(PlayerSimulation player, Vec3 vec3) {
        if (player.livePlayer.protocolVersion() == 313
                && (player.flags.has("IN_SCAFFOLDING") || player.flags.has("OVER_SCAFFOLDING"))
                && player.flags.has(
                        ac.navro.anticheat.collision.ScaffoldingCollision
                                .DESCEND_THROUGH_BLOCK_FLAG)) return vec3;
        if (MovementPhysics.usesNativeGroundArithmetic(player.livePlayer.protocolVersion())) {
            var effect = player.getEffect(NativeIds.Effect.JUMP_BOOST);
            return MovementPhysics.jumpFromGround(
                    player.livePlayer.protocolVersion(),
                    vec3,
                    effect == null ? null : effect.amplifier(),
                    player.isPredictionSprinting(),
                    player.yaw);
        }
        float f = player.getJumpPower();
        if (f <= 1.0E-5f) {
            return vec3;
        }
        vec3 = new Vec3(vec3.x, Math.max(f, vec3.y), vec3.z);
        if (player.isPredictionSprinting()) {
            vec3 = applySprintJump(vec3, player.yaw);
        }

        return vec3;
    }

    public static float blockJumpFactor(PlayerSimulation player) {
        float f =
                player.compensatedWorld
                        .getBlockState(PlayerCollisionWorld.blockPosition(player.position), 0)
                        .getJumpFactor();
        float g =
                player.compensatedWorld
                        .getBlockState(player.getBlockPosBelowThatAffectsMyMovement(), 0)
                        .getJumpFactor();
        return f == 1.0 ? g : f;
    }
    public static Vec3 applySprintJump(Vec3 velocity, float yaw) {
        float radians = yaw * MathUtil.DEGREE_TO_RAD;
        return velocity.add(-VanillaTrigMath.sin(radians) * 0.2F, 0,
                VanillaTrigMath.cos(radians) * 0.2F);
    }

}
