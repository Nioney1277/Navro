package ac.navro.proxy.check.api.impl;

import ac.navro.proxy.check.api.Check;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.state.PredictionState;

public class OffsetHandlerCheck extends Check {
    protected final PredictionState sample;
    private boolean predictionChecked;
    public OffsetHandlerCheck(PlayerState player,PredictionState sample){super(player);this.sample=sample;}
    public void onPredictionComplete(float offset){ }
    public final void onPredictionComplete(float offset,boolean checked){predictionChecked=checked;onPredictionComplete(offset);}
    protected final boolean isPredictionChecked(){return predictionChecked;}
}
