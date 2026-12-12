package ac.navro.anticheat.prediction.engine.impl.fluid;

import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.block.StickyBlockPhysics;
import ac.navro.anticheat.prediction.engine.base.PredictionEngine;
import ac.navro.anticheat.prediction.fluid.FluidMovement;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.util.math.Vec3;

import java.util.Map;

public class WaterPredictionEngine extends PredictionEngine {
    private float depthRatio;
    private float horizontalDrag;

    public WaterPredictionEngine(PlayerSimulation player) {
        super(player);
    }

    @Override
    public Vec3 travel(Vec3 velocity) {
        final org.cloudburstmc.protocol.bedrock.data.inventory.ItemData boots =
                player.compensatedInventory.armorContainer.get(3).getData();
        final Map<Integer, Integer> enchantments =
                ac.navro.anticheat.compensated.CompensatedInventory.getEnchantments(
                        player.nativeItem(boots));
        final Integer depthType =
                NativeIds.Enchantment.getEnchantment(NativeIds.Enchantment.ID_WATER_WALKER);
        int level = depthType == null ? 0 : Math.max(0, enchantments.getOrDefault(depthType, 0));

        if (player.livePlayer.protocolVersion() == 361 && depthType != null) {
            for (int slot = 0;
                    slot < player.compensatedInventory.armorContainer.getContainerSize();
                    slot++) {
                final var armor = player.compensatedInventory.armorContainer.get(slot).getData();
                final var values =
                        ac.navro.anticheat.compensated.CompensatedInventory.getEnchantments(
                                player.nativeItem(armor));
                level = Math.max(level, values.getOrDefault(depthType, 0));
            }
        }
        if (MovementPhysics.usesNativeFluidArithmetic(player.livePlayer.protocolVersion())) {
            final var parameters =
                    MovementPhysics.waterParameters(
                            player.livePlayer.protocolVersion(),
                            level,
                            player.onGround,
                            player.getSpeed(),
                            player.getUnderwaterSpeed(),
                            player.fluidPrediction.swimSpeedMultiplier,
                            player.isPredictionSprinting(),
                            player.fluidPrediction.waterDrag);
            depthRatio = parameters.depthRatio();
            horizontalDrag = parameters.horizontalDrag();
            player.hasDepthStrider = depthRatio > 0;
            return MovementPhysics.moveRelative(
                    player.livePlayer.protocolVersion(),
                    velocity,
                    player.input,
                    parameters.strength(),
                    player.yaw);
        }
        final var parameters =
                FluidMovement.waterParameters(
                        level,
                        player.onGround,
                        player.getSpeed(),
                        player.getUnderwaterSpeed(),
                        player.fluidPrediction.swimSpeedMultiplier,
                        player.isPredictionSprinting(),
                        player.fluidPrediction.waterDrag);
        depthRatio = parameters.depthRatio();
        player.hasDepthStrider = depthRatio > 0;
        return FluidMovement.moveRelative(
                velocity, player.input, parameters.strength(), player.yaw);
    }

    @Override
    public void finalizeMovement() {
        if (MovementPhysics.usesNativeFluidArithmetic(player.livePlayer.protocolVersion())) {
            player.velocity =
                    MovementPhysics.finalizeWater(
                            player.livePlayer.protocolVersion(),
                            player.velocity,
                            horizontalDrag,
                            player.isPredictionSwimming());
            player.bounceGravityCorrection = null;
            return;
        }
        final float base =
                player.isPredictionSprinting()
                        ? 0.9F
                        : Float.isFinite(player.fluidPrediction.waterDrag)
                                ? player.fluidPrediction.waterDrag
                                : 0.8F;
        final float drag =
                player.fluidPrediction.swimSpeedMultiplier > 1
                        ? base
                        : base + (0.54600006F - base) * depthRatio;
        player.velocity = player.velocity.multiply(drag, 0.8F, drag);
        if (player.hasEffect(NativeIds.Effect.LEVITATION)) {
            final float target =
                    (player.getEffect(NativeIds.Effect.LEVITATION).amplifier() + 1) * 0.05F;
            player.velocity.y += (target - player.velocity.y) * 0.2F;
        } else {
            final float gravity = player.getEffectiveGravity();
            if (gravity != 0 && !player.isPredictionSwimming()) {
                player.velocity.y +=
                        StickyBlockPhysics.resolveGravityDelta(player, -gravity / 16.0F);
            }
        }
        player.bounceGravityCorrection = null;
    }
}
