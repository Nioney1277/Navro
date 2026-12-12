package ac.navro.anticheat.check.api.impl;

import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;

public class OffsetHandlerCheck extends Check {
    protected final MovementState sample;
    private boolean predictionChecked;
    public OffsetHandlerCheck(NavroPlayer player,MovementState sample){super(player);this.sample=sample;}
    public void onPredictionComplete(float offset){ }
    public final void onPredictionComplete(float offset,boolean checked){predictionChecked=checked;onPredictionComplete(offset);}
    protected final boolean isPredictionChecked(){return predictionChecked;}
}
