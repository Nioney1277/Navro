package ac.navro.anticheat.player.item;

import ac.navro.anticheat.player.data.MovementState;


public final class ItemSlowdownState implements MovementState.UsingItem {
    private float factor = 1F;

    public void snapshot(float value) {
        factor = value;
    }

    public boolean hasPredictionItemSlowdown() {
        return factor != 1F;
    }

    public float getPredictionItemSlowdownFactor() {
        return factor;
    }
}
