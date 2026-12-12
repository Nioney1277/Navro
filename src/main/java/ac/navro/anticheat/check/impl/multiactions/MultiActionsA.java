package ac.navro.anticheat.check.impl.multiactions;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.InventoryCheck;
import ac.navro.anticheat.player.NavroPlayer;

@CheckInfo(name = "MultiActions", type = "A")
public final class MultiActionsA extends InventoryCheck {
    public MultiActionsA(NavroPlayer player) {
        super(player);
    }

    @Override
    public boolean onInventoryClick() {
        if (!player.predictionSprinting()) return false;
        fail("sprinting=true");
        return true;
    }
}
