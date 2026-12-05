package ac.navro.proxy.prediction.engine;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.common.data.NativeIds;
import ac.navro.proxy.prediction.environment.FluidMovement;
import ac.navro.proxy.prediction.physics.SneakInputPhysics;
import ac.navro.proxy.prediction.state.PredictionContext;
import ac.navro.proxy.prediction.state.GlidingState;
import ac.navro.proxy.prediction.physics.MovementPhysics;
import ac.navro.proxy.prediction.physics.FlightPhysics;
import java.util.Map;

public class PlayerTicker extends LivingTicker {
    public PlayerTicker(PredictionContext player) {
        super(player);
    }

    @Override
    public void applyInput() {
        player.swimDebug.stage("MOVEMENT_INPUT_SCALE_BEFORE","movementInput",
                player.input.toVector3f(),
                "slowdownTicks",player.ticksSinceCanSlowdown);
        player.lavaSampler.stage("beforeInputScaling");
        player.ceilingSampler.stage("beforeInputScaling");
        player.itemUseDebug.stage("INPUT_SCALE_BEFORE");
        player.input = scaleMovementInput(player, player.input, true);
        player.itemUseDebug.stage("INPUT_SCALE_AFTER");
        player.lavaSampler.stage("afterInputScaling");
        player.ceilingSampler.stage("afterInputScaling");
        player.swimDebug.stage("MOVEMENT_INPUT_SCALE_AFTER","movementInput",
                player.input.toVector3f(),
                "slowdownTicks",player.ticksSinceCanSlowdown);
    }


    public static Vec3 scaleMovementInput(final PredictionContext player, final Vec3 rawInput, final boolean commit) {
        Vec3 input = rawInput;
        boolean swiftSneak = false;
        if (SneakInputPhysics.shouldScale(player) && player.ticksSinceCanSlowdown >= 2) {
            final Map<Integer, Integer> enchantments = ac.navro.proxy.prediction.compensated.CompensatedInventory.getEnchantments(
                    player.nativeItem(player.compensatedInventory.armorContainer.get(2).getData()));
            final Integer enchantment = NativeIds.Enchantment.getEnchantment(NativeIds.Enchantment.ID_SWIFT_SNEAK);
            swiftSneak = enchantment != null && enchantments.containsKey(enchantment);
        }
        float sneakFactor = SneakInputPhysics.factor(player, swiftSneak, commit);
        float itemFactor = player.getItemUseTracker().hasPredictionItemSlowdown()
                ? player.getItemUseTracker().getPredictionItemSlowdownFactor() : 1F;
        if (MovementPhysics.usesLegacyMovement(player.wire.protocolVersion())
                && player.wire.movementInputSource() != InputMath.Source.MOTION) {



            return input.multiply(sneakFactor).multiply(itemFactor).multiply(.98F);
        }
        input = input.multiply(0.98F);
        if (player.wire.movementInputSource() == InputMath.Source.MOTION) {


            float allowed = .98F * sneakFactor * itemFactor;
            float length = input.horizontalLength();
            if (length > allowed) input = input.multiply(allowed / length);
        } else {
            input = input.multiply(sneakFactor);
            input = input.multiply(itemFactor);
        }
        return input;
    }

    @Override
    public void aiStep() {

        player.lavaSampler.stage("beforeFluidPush");
        player.ceilingSampler.stage("beforeFluidPush");
        player.velocity = FlightPhysics.applyInput(player, player.velocity, player.input);
        player.velocity = FluidMovement.prepareVelocity(player, player.velocity);
        player.lavaSampler.stage("afterFluidPush");
        player.ceilingSampler.stage("afterFluidPush");

        super.aiStep();
    }

    @Override
    protected void travel() {
        final boolean historicalFlight = FlightPhysics.usesHistoricalFlight(player.wire.protocolVersion());
        final boolean historicalGliding = historicalFlight;
        final boolean wasGliding = historicalGliding && player.getFlagTracker().has("GLIDING");
        final boolean wasFlying = historicalFlight && player.getFlagTracker().isFlying();
        final boolean glidingClearedByFlight = historicalGliding && player.getFlagTracker().isFlying();
        player.swimDebug.stage("SWIM_CONTROL_BEFORE");
        player.velocity = FluidMovement.swimControl(player, player.velocity);
        player.swimDebug.stage("SWIM_CONTROL_AFTER");

        final float entryY = player.velocity.y;
        super.travel();

        if (wasFlying) {
            player.velocity = MovementPhysics.finishFlyingMovement(player.wire.protocolVersion(),
                    player.velocity, entryY, true);
            player.fallDistance = 0;
        }
        if (historicalGliding) GlidingState.finishTravel(player, wasGliding, glidingClearedByFlight);

    }
}
