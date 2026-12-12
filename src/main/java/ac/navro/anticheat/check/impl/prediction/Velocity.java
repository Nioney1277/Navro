package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;

public final class Velocity extends PredictionSubCheck {
    public Velocity(final NavroPlayer player, MovementState sample) {
        super(player, sample, "Velocity");
    }

    boolean check(final float offset) {
        if (!canCheckState(offset)
                || sample.bestPossibility.getType() != ac.navro.anticheat.prediction.data.VelocityType.VELOCITY) {

            return false;
        }

        failCheck("o: " + offset);
        return true;
    }
}
