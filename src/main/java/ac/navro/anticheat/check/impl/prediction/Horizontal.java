package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.util.math.Vec3;

public final class Horizontal extends PredictionSubCheck {
    public Horizontal(final NavroPlayer player, MovementState sample) {

        super(player, sample, "Horizonal");
    }

    void check(final float offset, final Vec3 actual, final Vec3 predicted) {
        if (!canCheck(offset)) {
            return;
        }
        final float error = horizontalError(actual, predicted);
        if (error > sample.getMaxOffset()) {
            failCheck(
                    "o: "
                            + error
                            + ", expected: "
                            + predicted.horizontalLengthSquared()
                            + ", actual: "
                            + actual.horizontalLengthSquared());
        }
    }
}
