package ac.navro.proxy.prediction.collision;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.engine.VelocityType;
import ac.navro.proxy.prediction.state.PredictionContext;
import java.util.Set;

public final class ScaffoldingCollision {

    public static final int DESCEND_THROUGH_BLOCK_FLAG = 71;
    private ScaffoldingCollision() { }


    public static void prepareInput(PredictionContext player) {
        if (player.wire.protocolVersion() == 313) {
            prepareHistoricalInput(player);
            return;
        }
        player.scaffoldingSneakDown = player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAK_DOWN);
        player.scaffoldingSneaking = player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAKING);
        final int oldTicks = player.scaffoldingSneakHoldTicks;
        if (player.inputMode == org.cloudburstmc.protocol.bedrock.data.InputMode.GAMEPAD
                && player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAK_TOGGLE_DOWN)) {
            player.scaffoldingSneakHoldTicks = oldTicks + 1;
            if (oldTicks >= 5) {
                player.scaffoldingSneakDown = true;
                player.scaffoldingSneaking = true;
            }
        } else {
            if (oldTicks >= 6) {
                player.scaffoldingSneakDown = false;
                player.scaffoldingSneaking = false;
            }
            player.scaffoldingSneakHoldTicks = 0;
        }
        player.scaffoldDescend = shouldDescend(
                player.getFlagTracker().has("OVER_DESCENDABLE_BLOCK"),
                player.inputMode, player.scaffoldingSneaking,
                player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.DESCEND_BLOCK),
                player.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAK_TOGGLE_DOWN),
                player.scaffoldingSneakDown);
        player.getFlagTracker().set(DESCEND_THROUGH_BLOCK_FLAG, player.scaffoldDescend);
    }

    private static void prepareHistoricalInput(PredictionContext player) {
        player.scaffoldingSneakDown = player.hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAK_DOWN);
        player.scaffoldingSneaking = player.getFlagTracker().has("SNEAKING")
                || player.hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAKING);
        player.scaffoldDescend = false;


        if (player.getFlagTracker().isFlying() || player.isPredictionSwimming()) {
            player.getFlagTracker().set(DESCEND_THROUGH_BLOCK_FLAG, true);
            player.scaffoldingSneakHoldTicks = 0;
            return;
        }
        final boolean over = player.getFlagTracker().has("OVER_SCAFFOLDING");
        if (player.inputMode == org.cloudburstmc.protocol.bedrock.data.InputMode.MOUSE) {
            player.scaffoldDescend = over && player.scaffoldingSneaking;
        } else if (player.inputMode == org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH) {
            player.scaffoldDescend = over
                    && player.hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.DESCEND_BLOCK);
        } else {


            return;
        }
        player.getFlagTracker().set(DESCEND_THROUGH_BLOCK_FLAG, player.scaffoldDescend);
        if (player.scaffoldDescend) player.fallDistance = 0;
    }

    public static Vec3 applyAcceptedDescend(PredictionContext player, Vec3 velocity) {
        if (player.wire.protocolVersion() == 313) {
            if (!player.scaffoldDescend) return velocity;
            return new Vec3(velocity.x, -0.15F, velocity.z);
        }
        if (!player.getFlagTracker().has(DESCEND_THROUGH_BLOCK_FLAG)) return velocity;
        return new Vec3(velocity.x, -0.15F, velocity.z);
    }

    public static boolean shouldDescend(final PredictionContext player) {
        return player.getFlagTracker().has(DESCEND_THROUGH_BLOCK_FLAG);
    }

    static boolean shouldDescend(boolean overDescendable, org.cloudburstmc.protocol.bedrock.data.InputMode mode,
                                 boolean sneaking, Set<org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData> actions) {
        return shouldDescend(overDescendable, mode, sneaking,
                actions.contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.DESCEND_BLOCK),
                actions.contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAK_TOGGLE_DOWN),
                actions.contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.SNEAK_DOWN));
    }

    private static boolean shouldDescend(boolean overDescendable, org.cloudburstmc.protocol.bedrock.data.InputMode mode,
                                         boolean sneaking, boolean descendBlock,
                                         boolean sneakToggle, boolean sneakDown) {
        if (!overDescendable) return false;
        if (mode == org.cloudburstmc.protocol.bedrock.data.InputMode.MOUSE) return sneaking;

        if (mode == org.cloudburstmc.protocol.bedrock.data.InputMode.TOUCH) return descendBlock;
        if (mode == org.cloudburstmc.protocol.bedrock.data.InputMode.GAMEPAD) return sneaking && sneakToggle && sneakDown;
        return false;
    }
}
