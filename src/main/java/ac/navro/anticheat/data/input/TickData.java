package ac.navro.anticheat.data.input;
import ac.navro.anticheat.data.ItemUseTracker;
import ac.navro.anticheat.data.MovementBounds;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.player.data.PlayerTickState;
import ac.navro.anticheat.prediction.physics.RiptidePhysics;
import java.util.Set;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public record TickData(PlayerAuthInputPacket packet, PlayerTickState state,
                       Set<Integer> itemUseFlags, ItemUseTracker.Snapshot<ItemData> itemUseSnapshot,
                       float fallDistance, float swimSpeedMultiplier, float waterDrag,
                       RiptidePhysics.Snapshot riptideStartState, RiptidePhysics.Snapshot riptideEndState,
                       MovementBounds inputAabb, MovementBounds endAabb) {
    public TickData {
        packet = snapshotPacket(packet);
        itemUseFlags = Set.copyOf(itemUseFlags);
    }

    public static TickData capture(PlayerSession session, PlayerAuthInputPacket packet) {
        var wire = session.player();
        var context = session.authInputPackets().simulation();
        var tracker = session.authInputPackets().itemUse().getItemUseTracker();
        var state = wire.snapshot(session.fluidState());
        return new TickData(packet, state, tracker.snapshotPredictionFlags(wire.tick()), tracker.snapshot(),
                context.fallDistance, context.fluidPrediction.swimSpeedMultiplier, context.fluidPrediction.waterDrag,
                context.riptideTickStartState, RiptidePhysics.snapshot(context),
                state.inputAabb() == null ? wire.snapshotAabb() : state.inputAabb(), wire.snapshotAabb());
    }


    public static PlayerAuthInputPacket snapshotPacket(PlayerAuthInputPacket source) {
        PlayerAuthInputPacket copy = source instanceof ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerInput
                ? new ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerInput() : new PlayerAuthInputPacket();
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
