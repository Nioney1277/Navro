package ac.navro.proxy.check.impl.prediction;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.check.api.Check;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.engine.VelocityType;
import ac.navro.proxy.prediction.state.PredictionState;

abstract class PredictionSubCheck extends Check {
    protected final PredictionState sample;
    private final String checkName;

    PredictionSubCheck(final PlayerState player, PredictionState sample, final String checkName) {
        super(player, checkName, "", false);
        this.checkName = checkName;
        this.sample=sample;
    }

    final boolean canCheck(final float offset) {
        return canCheckState(offset)
                && sample.bestPossibility.getType() != VelocityType.VELOCITY;
    }

    final boolean canCheckState(final float offset) {
        return sample.tick >= 10
                && Float.isFinite(offset)
                && offset >= sample.getMaxOffset()
                && sample.tickSinceBlockResync <= 0
                && !sample.insideUnloadedChunk
                && !sample.getTeleportUtil().isTeleporting()
                && sample.sinceLoadingScreen > 5
                && sample.compensatedWorld.isChunkLoadedAt(sample.position.x, sample.position.z);
    }

    final void failCheck(final String verbose) {
        if (sample.disabledChecks.contains(checkName)) {
            return;
        }

        fail(verbose);
    }

    static float horizontalError(final Vec3 actual, final Vec3 predicted) {
        return actual.subtract(predicted).horizontalLength();
    }

    static float verticalError(final Vec3 actual, final Vec3 predicted) {
        return Math.abs(actual.y - predicted.y);
    }
}
