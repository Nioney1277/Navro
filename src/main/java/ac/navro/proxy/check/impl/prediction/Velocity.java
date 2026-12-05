package ac.navro.proxy.check.impl.prediction;

import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.state.PredictionState;

public final class Velocity extends PredictionSubCheck {
    public Velocity(final PlayerState player, PredictionState sample) {
        super(player, sample, "Velocity");
    }

    boolean check(final float offset) {
        if (!canCheckState(offset)
                || sample.bestPossibility.getType() != ac.navro.proxy.prediction.engine.VelocityType.VELOCITY) {

            return false;
        }

        failCheck("o: " + offset);
        return true;
    }
}
