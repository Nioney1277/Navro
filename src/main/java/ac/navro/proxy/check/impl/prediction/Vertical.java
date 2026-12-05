package ac.navro.proxy.check.impl.prediction;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.state.PredictionState;

public final class Vertical extends PredictionSubCheck {
    public Vertical(final PlayerState player, PredictionState sample) {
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
