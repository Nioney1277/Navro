package ac.navro.anticheat.prediction.physics;

import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;

public final class SneakInputPhysics {
    private SneakInputPhysics() { }

    public static boolean isSneaking(int protocol, boolean currentState, boolean stopping) {
        return currentState
                || stopping && protocol != 282 && protocol != 291 && protocol != 313 && protocol != 332 && protocol != 340;
    }

    public static boolean shouldScale(final PlayerSimulation player) {

        if (FlightPhysics.usesHistoricalFlight(player.livePlayer.protocolVersion())
                && player.getFlagTracker().isFlying()) return false;
        final boolean sneaking = isSneaking(player.livePlayer.protocolVersion(),
                player.getFlagTracker().has("SNEAKING"),
                player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.STOP_SNEAKING));


        final boolean crawling = player.fluidPrediction.inputActive ? player.fluidPrediction.wasCrawling
                : player.getFlagTracker().has("CRAWLING");

        return (sneaking || crawling
                || player.getFlagTracker().has("GLIDING")) && !player.fluidPrediction.waterTravel;
    }

    public static Vec3 scale(final PlayerSimulation player, final Vec3 input,
                             final boolean swiftSneak, final boolean commit) {
        return input.multiply(factor(player, swiftSneak, commit));
    }

    public static float factor(final PlayerSimulation player, final boolean swiftSneak, final boolean commit) {
        final int ticks = shouldScale(player) ? player.ticksSinceCanSlowdown + 1 : 0;
        if (commit) player.ticksSinceCanSlowdown = ticks;
        if (ticks == 0) return 1;
        final float multiplier = 0.3F + (ticks > 2 && swiftSneak ? player.sneakingAttributeModifier : 0);
        return MathUtil.clamp(multiplier, 0, 1);
    }
}
