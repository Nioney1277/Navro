package ac.navro.proxy.check.impl.prediction;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.state.PredictionState;

public final class NoSlow extends PredictionSubCheck {
    public NoSlow(final PlayerState player, PredictionState sample) {
        super(player, sample, "NoSlow");
    }

    boolean check(final float offset, final Vec3 actual, final Vec3 predicted) {
        if (!canCheck(offset) || !isNoSlowSample()) {
            return false;
        }

        final float error = horizontalError(actual, predicted);
        if (error > sample.getMaxOffset()) {
            failCheck("o: " + error + ", expected: " + predicted.horizontalLengthSquared()
                    + ", actual: " + actual.horizontalLengthSquared());
        }


        return true;
    }

    private boolean isNoSlowSample() {
        return sample.getItemUseTracker().hasPredictionItemSlowdown();
    }
}
