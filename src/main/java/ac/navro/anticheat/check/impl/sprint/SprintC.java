package ac.navro.anticheat.check.impl.sprint;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;

@CheckInfo(name = "Sprint", type = "C", setback = 5)
public final class SprintC extends OffsetHandlerCheck {
    public SprintC(NavroPlayer player, MovementState sample) {
        super(player, sample);
    }

    @Override
    public void onPredictionComplete(float offset) {
        if (!isPredictionChecked() || !sample.getItemUseTracker().hasPredictionItemSlowdown()) return;


        if (player.protocolVersion() >= 428 && !player.trackedFlags().has(-1)) return;
        if (player.predictionSprinting()) flagWithSetback();
        else reward();
    }
}
