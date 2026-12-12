package ac.navro.anticheat.check.impl.multiactions;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.InventoryCheck;
import ac.navro.anticheat.player.NavroPlayer;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

@CheckInfo(name = "MultiActions", type = "B")
public final class MultiActionsB extends InventoryCheck {
    public MultiActionsB(NavroPlayer player) {
        super(player);
    }

    @Override
    public boolean onInventoryClick() {
        var motion = player.rawInputMotion();
        boolean moving = motion != null && motion.finite() && (motion.x() != 0 || motion.y() != 0);
        for (PlayerAuthInputData input : player.inputData()) {
            moving |= switch (input) {
                case UP, DOWN, LEFT, RIGHT, UP_LEFT, UP_RIGHT, DOWN_LEFT, DOWN_RIGHT -> true;
                default -> false;
            };
        }
        if (moving) fail("input=true");
        return moving;
    }
}
