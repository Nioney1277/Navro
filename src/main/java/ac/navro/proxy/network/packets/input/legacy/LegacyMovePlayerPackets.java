package ac.navro.proxy.network.packets.input.legacy;

import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.network.session.SessionState;
import ac.navro.proxy.network.protocol.BedrockProtocolCapabilities;
import java.util.EnumSet;
import java.util.function.Predicate;
import org.cloudburstmc.protocol.bedrock.data.*;
import org.cloudburstmc.protocol.bedrock.packet.*;


public final class LegacyMovePlayerPackets {
    private final SessionState session;
    private final EnumSet<PlayerAuthInputData> actions = EnumSet.noneOf(PlayerAuthInputData.class);
    private long abilityGeneration = -1;

    private void synchronizeGeneration() {
        if (!BedrockProtocolCapabilities.hasLegacyFlightSettings(session.player().protocolVersion())) return;
        long current = session.player().legacyAbilityGeneration();
        if (abilityGeneration != current) {
            actions.clear();
            abilityGeneration = current;
        }
    }

    public LegacyMovePlayerPackets(SessionState session) { this.session = session; }
    public static boolean supportsObservations(int protocol) { return ac.navro.proxy.network.protocol.SupportedCodecs.forProtocol(protocol) != null; }

    private boolean clientAuthority() {
        var profile = session.backendProfile();
        return profile != null && (profile.authoritativeMovement() == AuthoritativeMovementMode.CLIENT
                || BedrockProtocolCapabilities.hasImplicitClientAuthority(session.player().protocolVersion())
                    && profile.authoritativeMovement() == null);
    }

    public void action(PlayerActionPacket packet) {
        synchronizeGeneration();
        if (!clientAuthority()) return;
        if (packet.getRuntimeEntityId() != session.player().runtimeId()) return;
        switch (packet.getAction()) {
            case JUMP -> actions.add(PlayerAuthInputData.START_JUMPING);
            case START_SPRINT -> session.player().setPredictionSprintingAction(true);
            case STOP_SPRINT -> session.player().setPredictionSprintingAction(false);
            case START_SNEAK -> { actions.remove(PlayerAuthInputData.STOP_SNEAKING); actions.add(PlayerAuthInputData.START_SNEAKING); }
            case STOP_SNEAK -> { actions.remove(PlayerAuthInputData.START_SNEAKING); actions.add(PlayerAuthInputData.STOP_SNEAKING); }
            case START_SWIMMING -> { actions.remove(PlayerAuthInputData.STOP_SWIMMING); actions.add(PlayerAuthInputData.START_SWIMMING); }
            case STOP_SWIMMING -> { actions.remove(PlayerAuthInputData.START_SWIMMING); actions.add(PlayerAuthInputData.STOP_SWIMMING); }
            case START_GLIDE -> { actions.remove(PlayerAuthInputData.STOP_GLIDING); actions.add(PlayerAuthInputData.START_GLIDING); }
            case STOP_GLIDE -> { actions.remove(PlayerAuthInputData.START_GLIDING); actions.add(PlayerAuthInputData.STOP_GLIDING); }
            default -> { }
        }
    }

    public void adventureSettings(AdventureSettingsPacket packet) {
        synchronizeGeneration();
        if (!BedrockProtocolCapabilities.hasLegacyFlightSettings(session.player().protocolVersion()) || !clientAuthority()
                || session.player().legacyAbilityGeneration() == 0
                || packet.getUniqueEntityId() != session.player().uniqueId()) return;

        boolean flying = packet.getSettings().contains(AdventureSetting.FLYING);
        session.player().observeLegacyFlightRequest(flying);
        actions.remove(PlayerAuthInputData.START_FLYING);
        actions.remove(PlayerAuthInputData.STOP_FLYING);
        actions.add(flying ? PlayerAuthInputData.START_FLYING : PlayerAuthInputData.STOP_FLYING);
    }

    public boolean receive(MovePlayerPacket packet, Predicate<PlayerAuthInputPacket> process) {
        synchronizeGeneration();
        if (!clientAuthority()) return reject(packet, "MovePlayer requires negotiated client authority");
        final boolean deferStateChecks = session.player().deferClientStateChecks();
        if (packet.getRuntimeEntityId() != session.player().runtimeId()
                || packet.getPosition() == null || packet.getRotation() == null
                || !MathUtil.isValid(packet.getPosition()) || !MathUtil.isValid(packet.getRotation())
                || packet.getMode() == null || packet.getTick() < 0) return reject(packet, "invalid observation");
        if (packet.getMode() == MovePlayerPacket.Mode.HEAD_ROTATION) {

            if (!deferStateChecks) {
                packet.setPosition(session.player().movementPacketPosition(session.playerYOffset()).toVector3f());
                packet.setOnGround(session.player().onGround());
            }
            return true;
        }
        var queued = session.teleports().getQueuedTeleports().peek();
        boolean confirmsTeleport = queued != null && queued.matchesConfirmation(new Vec3(packet.getPosition()), true);
        if (!deferStateChecks && packet.getMode() != MovePlayerPacket.Mode.NORMAL && !confirmsTeleport)
            return reject(packet, "client reset without a matching server teleport");
        if (!deferStateChecks && packet.getRidingRuntimeEntityId() != 0 && session.player().vehicleData == null)
            return reject(packet, "riding an entity without a server mount");
        var input = new LegacyMovePlayerInput();



        input.setTick(session.player().simulationFrame() + 1);
        input.setPosition(packet.getPosition());
        input.setRotation(packet.getRotation());
        input.setPredictedVehicle(packet.getRidingRuntimeEntityId());
        input.setInputMode(InputMode.UNDEFINED);
        input.setPlayMode(ClientPlayMode.NORMAL);
        input.setInputInteractionModel(InputInteractionModel.CROSSHAIR);
        if (BedrockProtocolCapabilities.hasLegacyFlightSettings(session.player().protocolVersion())
                && !session.player().hasPendingLegacyFlightRequest()) {

            actions.remove(PlayerAuthInputData.START_FLYING);
            actions.remove(PlayerAuthInputData.STOP_FLYING);
        }
        long queuedGeneration = session.player().legacyAbilityGeneration();
        long queuedRevision = session.player().legacyFlightRevision();
        long previousFrame = session.player().simulationFrame();
        input.getInputData().addAll(actions);
        actions.clear();
        if (confirmsTeleport) input.getInputData().add(PlayerAuthInputData.HANDLE_TELEPORT);
        boolean forward = process.test(input);
        if (!forward && BedrockProtocolCapabilities.hasLegacyFlightSettings(session.player().protocolVersion())
                && session.player().simulationFrame() == previousFrame
                && session.player().legacyAbilityGeneration() == queuedGeneration
                && session.player().legacyFlightRevision() == queuedRevision
                && session.player().hasPendingLegacyFlightRequest()) {


            for (var action : input.getInputData()) {
                if (action == PlayerAuthInputData.START_FLYING || action == PlayerAuthInputData.STOP_FLYING)
                    actions.add(action);
            }
        }
        if (forward && !deferStateChecks) {
            packet.setPosition(input.getPosition());
            packet.setOnGround(session.player().onGround());
        }
        return forward;
    }

    private boolean reject(MovePlayerPacket packet, String reason) {
        session.observeRejectedClient(packet, "legacyMovementObservation", reason);
        return false;
    }
}
