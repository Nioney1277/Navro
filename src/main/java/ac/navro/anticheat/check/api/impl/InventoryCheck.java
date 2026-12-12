package ac.navro.anticheat.check.api.impl;

import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.player.NavroPlayer;

public abstract class InventoryCheck extends Check {
    protected InventoryCheck(NavroPlayer player) {
        super(player);
    }

    public abstract boolean onInventoryClick();
}
