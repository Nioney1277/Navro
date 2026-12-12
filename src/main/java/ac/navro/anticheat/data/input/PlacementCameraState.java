package ac.navro.anticheat.data.input;

import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.ClientPlayMode;
import org.cloudburstmc.protocol.bedrock.data.InputInteractionModel;
import org.cloudburstmc.protocol.bedrock.data.InputMode;

public record PlacementCameraState(
        long tick,
        long previousTick,
        InputMode inputMode,
        InputInteractionModel interactionModel,
        ClientPlayMode playMode,
        Vec3 forward,
        Vec3 previousForward) {}
