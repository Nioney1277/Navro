package ac.navro.proxy.check.api.impl;

import ac.navro.proxy.check.api.Check;
import ac.navro.proxy.player.PlayerState;

public abstract class InventoryCheck extends Check {
    protected InventoryCheck(PlayerState player) {
        super(player);
    }

    public abstract boolean onInventoryClick();
}
