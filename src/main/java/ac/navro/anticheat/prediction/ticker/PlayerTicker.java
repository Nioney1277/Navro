package ac.navro.anticheat.prediction.ticker;

import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.fluid.FluidMovement;
import ac.navro.anticheat.prediction.input.InputMath;
import ac.navro.anticheat.prediction.physics.FlightPhysics;
import ac.navro.anticheat.prediction.physics.GlidingMovement;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.prediction.physics.SneakInputPhysics;
import ac.navro.anticheat.util.math.Vec3;

import java.util.Map;

public class PlayerTicker extends LivingTicker {
    public PlayerTicker(PlayerSimulation player) {
        super(player);
    }

    @Override
    public void applyInput() {

        player.input = scaleMovementInput(player, player.input, true);
    }

    public static Vec3 scaleMovementInput(
            final PlayerSimulation player, final Vec3 rawInput, final boolean commit) {
        Vec3 input = rawInput;
        boolean swiftSneak = false;
        if (SneakInputPhysics.shouldScale(player) && player.ticksSinceCanSlowdown >= 2) {
            final Map<Integer, Integer> enchantments =
                    ac.navro.anticheat.compensated.CompensatedInventory.getEnchantments(
                            player.nativeItem(
                                    player.compensatedInventory.armorContainer.get(2).getData()));
            final Integer enchantment =
                    NativeIds.Enchantment.getEnchantment(NativeIds.Enchantment.ID_SWIFT_SNEAK);
            swiftSneak = enchantment != null && enchantments.containsKey(enchantment);
        }
        float sneakFactor = SneakInputPhysics.factor(player, swiftSneak, commit);
        float itemFactor =
                player.getItemUseTracker().hasPredictionItemSlowdown()
                        ? player.getItemUseTracker().getPredictionItemSlowdownFactor()
                        : 1F;
        final var itemUse = player.session.authInputPackets().itemUse().tracker();
        if (itemUse.usesAcknowledgedItemUse()) {
            var motion = player.livePlayer.rawInputMotion();
            float clientLength = motion == null ? 0F
                    : (float) Math.sqrt(motion.x() * motion.x() + motion.y() * motion.y());
            float processedLength = input.multiply(.98F).multiply(sneakFactor).horizontalLength();
            itemFactor = itemUse.movementFactor(clientLength, processedLength);
            if (commit) {
                player.usingItem.snapshot(itemFactor);
                itemUse.snapshotMovementFactor(itemFactor);
            }
        }
        if (MovementPhysics.usesLegacyMovement(player.livePlayer.protocolVersion())
                && player.livePlayer.movementInputSource() != InputMath.Source.MOTION) {



            return input.multiply(sneakFactor).multiply(itemFactor).multiply(.98F);
        }
        input = input.multiply(0.98F);
        if (player.livePlayer.movementInputSource() == InputMath.Source.MOTION) {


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

        player.velocity = FlightPhysics.applyInput(player, player.velocity, player.input);
        player.velocity = FluidMovement.prepareVelocity(player, player.velocity);

        super.aiStep();
    }

    @Override
    protected void travel() {
        final boolean historicalFlight =
                FlightPhysics.usesHistoricalFlight(player.livePlayer.protocolVersion());
        final boolean historicalGliding = historicalFlight;
        final boolean wasGliding = historicalGliding && player.getFlagTracker().has("GLIDING");
        final boolean wasFlying = historicalFlight && player.getFlagTracker().isFlying();
        final boolean glidingClearedByFlight =
                historicalGliding && player.getFlagTracker().isFlying();

        player.velocity = FluidMovement.swimControl(player, player.velocity);

        final float entryY = player.velocity.y;
        super.travel();

        if (wasFlying) {
            player.velocity =
                    MovementPhysics.finishFlyingMovement(
                            player.livePlayer.protocolVersion(), player.velocity, entryY, true);
            player.fallDistance = 0;
        }
        if (historicalGliding)
            GlidingMovement.finishTravel(player, wasGliding, glidingClearedByFlight);
    }
}
