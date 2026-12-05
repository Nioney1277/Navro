package ac.navro.proxy.network.packets.input.teleport;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.network.session.SessionState;
import ac.navro.proxy.prediction.teleport.PredictionRewind;
import ac.navro.proxy.prediction.teleport.ProtocolTeleportMotion;
import ac.navro.proxy.prediction.teleport.data.CorrectionResetData;
import ac.navro.proxy.prediction.teleport.data.RewindData;
import ac.navro.proxy.prediction.teleport.data.TeleportData;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public final class TeleportHandler {
    private final SessionState session;

    public TeleportHandler(SessionState session) {
        this.session = session;
    }

    public boolean processTeleport(PlayerAuthInputPacket input) {
        var teleports = session.teleports();
        var log = session.player().worldDiagnostics();
        if (log != null && teleports.isTeleporting()) {
            var head = teleports.getQueuedTeleports().peek();
            log.event("pendingTeleportInput", ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields(
                    "inputTick", input.getTick(), "handleTeleport", input.getInputData().contains(PlayerAuthInputData.HANDLE_TELEPORT),
                    "wirePosition", String.valueOf(input.getPosition()), "pendingTeleports", teleports.getQueuedTeleports().size(),
                    "headType", head == null ? null : head.getClass().getSimpleName(),
                    "headAccepted", head != null && head.isAccepted(), "headTarget", head == null ? null : head.getPosition().toVector3f()));
        }
        boolean[] skipTravel = {false};
        TeleportData[] lastApplied = {null};
        for(var queued:teleports.getQueuedTeleports()) {
            if(queued instanceof RewindData rewind)
                rewind.observeInputFrame(session.player().tick(),session.player().simulationFrame());
        }
        teleports.drainReadyTeleports(input, session.player().vehicleData == null, session.player().tick(), hasHandledTeleport(input), data -> {
            lastApplied[0] = data;
            if (data instanceof RewindData rewind) PredictionRewind.process(session, rewind);
            else if (data instanceof CorrectionResetData reset) {
                applyHardCorrection(reset, input, true);
                skipTravel[0] = true;
            } else if (applyTeleport(data)) skipTravel[0] = true;
        });
        var player = session.player();
        var applied = lastApplied[0];
        if (applied != null && !(applied instanceof CorrectionResetData) && !(applied instanceof RewindData)
                && applied.getMode() == MovePlayerPacket.Mode.RESPAWN.ordinal()) {



            boolean immobile = !skipTravel[0] && session.detectionEnabled() && player.vehicleData == null
                    && input.getDelta() != null && input.getDelta().lengthSquared() == 0
                    && input.getPosition() != null
                    && new Vec3(input.getPosition()).distanceTo(applied.getPosition()) < 1.0E-4F
                    && session.authInputPackets().context().certainVelocity == null
                    && !session.teleports().hasPendingCorrection();
            String phase = skipTravel[0] ? "teleport_skip" : immobile ? "immobile" : "travel";
            if (immobile) skipTravel[0] = true;
            if (log != null) log.event("respawn_input_phase",
                    ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields(
                            "inputTick", input.getTick(), "phase", phase, "rawDelta", String.valueOf(input.getDelta()),
                            "rawPosition", String.valueOf(input.getPosition()), "target", applied.getPosition().toVector3f(),
                            "loading", player.inLoadingScreen, "sinceLoading", player.sinceLoadingScreen));
        }
        if (player.vehicleData == null) {
            float offset = session.playerYOffset();
            Vec3 step = teleports.stepInterpolation(player.position().up(offset));
            if (step != null) {
                player.rebasePosition(step.down(offset), true);
                player.setVelocity(Vec3.ZERO.clone());
                teleports.setLastKnowValid(step);
            }
        }
        return skipTravel[0];
    }

    public boolean processRejectedInput(PlayerAuthInputPacket input) {
        if (!session.spawned() || session.awaitingBackendSpawnPosition() || session.player().awaitingRespawnHealth()) return false;
        var pending = session.teleports().getQueuedTeleports();
        if (pending.peek() instanceof CorrectionResetData reset && reset.confirmedBy(input, hasHandledTeleport(input)) && pending.remove(reset)) {
            applyHardCorrection(reset, input, false);
            return true;
        }
        return false;
    }

    private boolean hasHandledTeleport(PlayerAuthInputPacket input) {
        int protocol = session.player().protocolVersion();
        return ac.navro.proxy.network.protocol.BedrockProtocolCapabilities.requiresHandledTeleport(protocol,
                input instanceof ac.navro.proxy.network.packets.input.legacy.LegacyMovePlayerInput);
    }

    private boolean applyTeleport(TeleportData data) {
        var player = session.player();
        var teleports = session.teleports();
        float offset = session.playerYOffset();
        Vec3 target = data.getPosition();
        boolean normal = data.getMode() == MovePlayerPacket.Mode.NORMAL.ordinal();
        boolean interpolate = normal && session.world().isChunkLoaded((int) Math.floor(target.x), (int) Math.floor(target.z));
        Vec3 origin = player.position().clone();
        if (interpolate) teleports.startInterpolation(target);
        else teleports.clearInterpolation();
        var prediction = session.detectionEnabled() ? session.authInputPackets() : null;
        var external = prediction == null ? null : prediction.context().certainVelocity;
        player.acceptTeleport(interpolate ? origin : target.down(offset), data.isOnGround());
        if (normal && !interpolate) player.setVelocity(target.subtract(origin.up(offset)));
        if (prediction != null) {
            prediction.reset();
            prediction.context().certainVelocity = external;
        }
        session.resetMovementHistory();
        teleports.setLastKnowValid(player.position().up(offset));
        return data.getMode() == MovePlayerPacket.Mode.TELEPORT.ordinal();
    }

    private void applyHardCorrection(CorrectionResetData reset, PlayerAuthInputPacket input, boolean acceptedInput) {
        if(reset.vehicle()!=null) {
            if(session.authInputPackets().vehicles().applyHardCorrection(reset)) {
                session.resetMovementHistory();
                session.teleports().setLastKnowValid(reset.getPosition().clone());
            }
            return;
        }
        var player = session.player();
        var teleports = session.teleports();
        float offset = session.playerYOffset();
        var prediction = session.authInputPackets();
        var external = prediction.context().certainVelocity;
        if (external == reset.includedExternalImpulse()) external = null;
        player.acceptTeleport(reset.nativeTargetFoot(), reset.isOnGround());
        if (reset.deliveredVelocity() != null) player.setVelocity(reset.deliveredVelocity());
        player.acceptInputPosition(reset.confirmedFoot(input, hasHandledTeleport(input)), java.util.List.of());
        player.resetCorrectionObservation();
        prediction.reset();
        prediction.context().certainVelocity = external;
        prediction.velocityPackets().consumeSetbackExternalMotion(reset);
        session.resetMovementHistory();
        teleports.setLastKnowValid(player.position().up(offset));
        if (acceptedInput && !teleports.isTeleporting() && reset.deliveredVelocity() == null && input.getDelta() != null) {
            Vec3 expected = reset.isOnGround() && input.getInputData().contains(PlayerAuthInputData.START_JUMPING)
                    && player.predictionSprinting() && !player.flying()
                    ? ProtocolTeleportMotion.sprintJumpImpulse(input.getRotation().getY()) : null;
            var seed = ProtocolTeleportMotion.fromConfirmation(player.tick(), new Vec3(input.getDelta()), expected);
            if (seed != null) session.rememberTeleportMotion(seed);
        }
    }
}
