package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.util.math.Vec3;

public final class Vertical extends PredictionSubCheck {
    public Vertical(final NavroPlayer player, MovementState sample) {
        super(player, sample, "Vertical");
    }

    void check(final float offset, final Vec3 actual, final Vec3 predicted) {
        if (!canCheck(offset)) {
            return;
        }
        final float error = verticalError(actual, predicted);
        if (error > sample.getMaxOffset()) {
            failCheck("o: " + error);
        }
    }
}
