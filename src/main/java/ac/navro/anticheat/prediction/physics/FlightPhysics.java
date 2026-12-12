package ac.navro.anticheat.prediction.physics;

import ac.navro.anticheat.data.vanilla.GameType;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.input.InputMath;
import ac.navro.anticheat.util.math.Vec3;


public final class FlightPhysics {
    public static final int UP = 1;
    public static final int UP_SLOW = 2;
    public static final int DOWN = 4;
    public static final int DOWN_SLOW = 8;
    public static final int UNKNOWN_INPUT = -1;

    private FlightPhysics() {}


    public static boolean usesHistoricalFlight(int protocol) {
        return protocol == 291 || protocol == 313;
    }


    public static Vec3 applyInput(PlayerSimulation player, Vec3 velocity, Vec3 preScaledInput) {
        player.legacyFlightFrictionModifier = frictionModifier(player, preScaledInput);
        if (!usesHistoricalFlight(player)) return velocity;
        Vec3 effectiveInput = effectiveInput(player, preScaledInput);
        return applyInput(velocity, effectiveInput.x, effectiveInput.z,
                player.legacyFlightInputMask, player.livePlayer.gameType() == GameType.CREATIVE);
    }

    public static float frictionModifier(PlayerSimulation player, Vec3 preScaledInput) {
        if (!usesHistoricalFlight(player)) return 1.0F;
        Vec3 effectiveInput = effectiveInput(player, preScaledInput);
        return frictionModifier(effectiveInput.x, effectiveInput.z,
                player.livePlayer.gameType() == GameType.CREATIVE);
    }

    private static boolean usesHistoricalFlight(PlayerSimulation player) {
        return usesHistoricalFlight(player.livePlayer.protocolVersion())
                && player.getFlagTracker().isFlying();
    }

    private static Vec3 effectiveInput(PlayerSimulation player, Vec3 input) {


        float itemFactor = player.livePlayer.movementInputSource() == InputMath.Source.MOTION
                ? 1.0F : player.getItemUseTracker().getPredictionItemSlowdownFactor();
        return input.multiply(itemFactor);
    }


    public static float frictionModifier(float side, float forward, boolean creative) {
        float absoluteSide = Math.abs(side);
        float absoluteForward = Math.abs(forward);
        float maximum = absoluteSide > absoluteForward ? absoluteSide : absoluteForward;

        return !(maximum >= 0.01F) ? creative ? 0.375F : 0.75F : 1.0F;
    }


    public static Vec3 applyInput(Vec3 velocity, float side, float forward, int mask, boolean creative) {
        if (mask < 0 || mask > 15) return velocity.clone();
        float y = velocity.y;
        float modifier = frictionModifier(side, forward, creative);
        if (creative && mask == 0 && modifier != 1.0F) y = y * modifier;
        if ((mask & UP) != 0) y = y + 0.15F;
        if ((mask & UP_SLOW) != 0) y = y + 0.05F;
        if ((mask & DOWN) != 0) y = y + -0.22F;
        if ((mask & DOWN_SLOW) != 0) y = y + -0.15F;
        if ((mask & (UP | DOWN)) == (UP | DOWN)) y = 0.0F;
        return new Vec3(velocity.x, y, velocity.z);
    }


    public static Vec3 finalizeMovement(Vec3 velocity, Integer levitation, float gravityDelta,
                                        float slipperiness, float modifier) {
        float y;
        if (levitation != null) {
            float target = (levitation + 1) * 0.05F;
            y = (target - velocity.y) * 0.2F;
            y = y + velocity.y;
        } else {
            y = velocity.y + gravityDelta;
        }
        y = y * 0.98F;
        float baseFriction = slipperiness * 0.91F;
        float horizontal = modifier * baseFriction;
        return new Vec3(velocity.x * horizontal, y, velocity.z * horizontal);
    }
}
