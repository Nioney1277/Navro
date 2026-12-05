package ac.navro.proxy.check.impl.prediction;

import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.state.PredictionState;

public final class Collisions extends PredictionSubCheck {
    public Collisions(final PlayerState player, PredictionState sample) {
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
