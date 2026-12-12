package ac.navro.anticheat.check.impl.sprint;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.physics.SneakInputPhysics;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

@CheckInfo(name = "Sprint", type = "B", setback = 5)
public final class SprintB extends OffsetHandlerCheck {
    private final PlayerSimulation prediction;

    public SprintB(NavroPlayer player, PlayerSimulation prediction) {
        super(player, prediction);
        this.prediction = prediction;
    }

    @Override
    public void onPredictionComplete(float offset) {
        if (!isPredictionChecked()) return;
        final boolean sneaking = SneakInputPhysics.isSneaking(player.protocolVersion(),
                player.predictionFlag(EntityFlag.SNEAKING),
                prediction.getInputData().contains(PlayerAuthInputData.STOP_SNEAKING));
        final var pose = player.fluidPrediction();
        final boolean crawling = pose.inputActive ? pose.wasCrawling
                : player.predictionFlag(EntityFlag.CRAWLING);
        final float multiplier = 0.3F + (prediction.ticksSinceCanSlowdown > 2 ? prediction.sneakingAttributeModifier : 0F);
        if (!(sneaking || crawling) || multiplier >= 0.8F) return;
        if (player.predictionSprinting()) flagWithSetback();
        else reward();
    }
}
