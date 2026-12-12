package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;

public final class Collisions extends PredictionSubCheck {
    public Collisions(final NavroPlayer player, MovementState sample) {
        super(player, sample, "Collisions");
    }

    void check(final float offset) {
        if (!player.hasClientVelocity() || !canCheck(offset)) {
            return;
        }
        if (sample.unvalidatedTickEnd.distanceTo(sample.velocity) < sample.getMaxOffset()) {
            failCheck("o: " + offset);
        }
    }
}
