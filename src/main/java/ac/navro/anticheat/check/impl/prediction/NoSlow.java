package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.util.math.Vec3;

public final class NoSlow extends PredictionSubCheck {
    public NoSlow(final NavroPlayer player, MovementState sample) {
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
