package ac.navro.anticheat.check.impl.sprint;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;

@CheckInfo(name = "Sprint", type = "A", setback = 0)
public final class SprintA extends OffsetHandlerCheck {
    public SprintA(NavroPlayer player, MovementState sample) {
        super(player, sample);
    }

    @Override
    public void onPredictionComplete(float offset) {
        if (!isPredictionChecked()) return;
        final var hunger = player.attributes().get("minecraft:player.hunger");
        if (hunger == null || !Float.isFinite(hunger.getValue()) || hunger.getValue() > 6F) return;
        if (player.predictionSprinting()) flagWithSetback();
        else reward();
    }
}
