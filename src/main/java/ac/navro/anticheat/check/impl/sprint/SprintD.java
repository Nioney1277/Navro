package ac.navro.anticheat.check.impl.sprint;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;

@CheckInfo(name = "Sprint", type = "D", setback = 5)
public final class SprintD extends OffsetHandlerCheck {
    public SprintD(NavroPlayer player, MovementState sample) {
        super(player, sample);
    }

    @Override
    public void onPredictionComplete(float offset) {
        if (!isPredictionChecked()) return;
        if (!player.hasEffect(NativeIds.Effect.BLINDNESS)) return;
        if (player.predictionSprinting()) flagWithSetback();
        else reward();
    }
}
