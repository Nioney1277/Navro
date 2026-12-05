package ac.navro.proxy.common.data.input;

import ac.navro.anticheat.data.MovementAabbSnapshot;
import ac.navro.proxy.common.data.ItemUseTracker;
import ac.navro.proxy.player.PlayerSnapshot;
import ac.navro.proxy.prediction.physics.RiptidePhysics;
import ac.navro.proxy.network.session.SessionState;
import java.util.Set;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public record TickData(PlayerAuthInputPacket packet, PlayerSnapshot state,
                       Set<Integer> itemUseFlags, ItemUseTracker.Snapshot<ItemData> itemUseSnapshot,
                       float fallDistance, float swimSpeedMultiplier, float waterDrag,
                       RiptidePhysics.Snapshot riptideStartState, RiptidePhysics.Snapshot riptideEndState,
                       MovementAabbSnapshot inputAabb, MovementAabbSnapshot endAabb) {
    public TickData {
        packet = snapshotPacket(packet);
        itemUseFlags = Set.copyOf(itemUseFlags);
    }

    public static TickData capture(SessionState session, PlayerAuthInputPacket packet) {
        var wire = session.player();
        var context = session.authInputPackets().context();
        var tracker = session.authInputPackets().itemUse().getItemUseTracker();
        var state = wire.snapshot(session.fluidState());
        return new TickData(packet, state, tracker.snapshotPredictionFlags(wire.tick()), tracker.snapshot(),
                context.fallDistance, context.fluidPrediction.swimSpeedMultiplier, context.fluidPrediction.waterDrag,
                context.riptideTickStartState, RiptidePhysics.snapshot(context),
                state.inputAabb() == null ? wire.snapshotAabb() : state.inputAabb(), wire.snapshotAabb());
    }


    public static PlayerAuthInputPacket snapshotPacket(PlayerAuthInputPacket source) {
        PlayerAuthInputPacket copy = source instanceof ac.navro.proxy.network.packets.input.legacy.LegacyMovePlayerInput
                ? new ac.navro.proxy.network.packets.input.legacy.LegacyMovePlayerInput() : new PlayerAuthInputPacket();
        copy.setRotation(source.getRotation());
        copy.setTick(source.getTick());
        copy.setPosition(source.getPosition());
        copy.setDelta(source.getDelta());
        copy.setMotion(source.getMotion());
        copy.getInputData().addAll(source.getInputData());
        copy.setInputMode(source.getInputMode());
        copy.setInputInteractionModel(source.getInputInteractionModel());
        copy.setPlayMode(source.getPlayMode());
        copy.setPredictedVehicle(source.getPredictedVehicle());
        if (source.getVehicleRotation() != null) copy.setVehicleRotation(source.getVehicleRotation());
        if (source.getAnalogMoveVector() != null) copy.setAnalogMoveVector(source.getAnalogMoveVector());
        if (source.getCameraOrientation() != null) copy.setCameraOrientation(source.getCameraOrientation());
        if (source.getRawMoveVector() != null) copy.setRawMoveVector(source.getRawMoveVector());
        if (source.getInteractRotation() != null) copy.setInteractRotation(source.getInteractRotation());
        return copy;
    }
}
