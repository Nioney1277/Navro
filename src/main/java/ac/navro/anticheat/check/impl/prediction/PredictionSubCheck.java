package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.prediction.data.VelocityType;
import ac.navro.anticheat.util.math.Vec3;

abstract class PredictionSubCheck extends Check {
    protected final MovementState sample;

    PredictionSubCheck(final NavroPlayer player, MovementState sample, final String checkName) {
        super(player, checkName, "", false);
        this.sample=sample;
    }

    final boolean canCheck(final float offset) {
        return canCheckState(offset)
                && sample.bestPossibility.getType() != VelocityType.VELOCITY;
    }

    final boolean canCheckState(final float offset) {
        return isEnabled() && sample.tick >= 10
                && Float.isFinite(offset)
                && offset >= sample.getMaxOffset()
                && sample.tickSinceBlockResync <= 0
                && !sample.insideUnloadedChunk
                && !sample.getTeleportUtil().isTeleporting()
                && sample.sinceLoadingScreen > 5
                && sample.compensatedWorld.isChunkLoadedAt(sample.position.x, sample.position.z);
    }

    final void failCheck(final String verbose) {
        fail(verbose);
    }

    static float horizontalError(final Vec3 actual, final Vec3 predicted) {
        return actual.subtract(predicted).horizontalLength();
    }

    static float verticalError(final Vec3 actual, final Vec3 predicted) {
        return Math.abs(actual.y - predicted.y);
    }
}
