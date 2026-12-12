package ac.navro.anticheat.packets.input.teleport;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.teleport.PredictionRewind;
import ac.navro.anticheat.teleport.ProtocolTeleportMotion;
import ac.navro.anticheat.teleport.data.CorrectionResetData;
import ac.navro.anticheat.teleport.data.RewindData;
import ac.navro.anticheat.teleport.data.TeleportData;
import ac.navro.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public final class TeleportHandler {
    private final PlayerSession session;

    public TeleportHandler(PlayerSession session) {
        this.session = session;
    }

    public boolean processTeleport(PlayerAuthInputPacket input) {
        var teleports = session.teleports();
        teleports.predictWhileLegacyResetPending(false);
        var log = session.player().worldDiagnostics();
        if (log != null && teleports.isTeleporting()) {
            var head = teleports.getQueuedTeleports().peek();
            log.event("pendingTeleportInput", ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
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



        var head = teleports.getQueuedTeleports().peek();
        boolean movingReset = false;
        boolean confirmedReset = false;
        boolean legacyReset = input instanceof ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerInput
                && ac.navro.proxy.network.protocol.BedrockProtocolCapabilities
                        .usesTransactionBlockBreakPrediction(session.player().protocolVersion())
                && session.detectionEnabled() && session.spawned() && !session.player().inLoadingScreen
                && !session.player().awaitingRespawnHealth() && !session.awaitingBackendSpawnPosition()
                && !session.vehicleTransitions().blocked() && !session.vehicleTransitions().skipTravel()
                && !session.player().isMovementExempted() && session.player().vehicleData == null
                && head != null && head.getClass() == TeleportData.class
                && head.getMode() == MovePlayerPacket.Mode.RESPAWN.ordinal();
        if (legacyReset && input.getPosition() != null) {
            TeleportData confirmed = null;
            var tested = new java.util.ArrayList<TeleportData>();
            var phases = new java.util.ArrayList<Integer>();
            for (var queued : teleports.getQueuedTeleports()) {
                if (queued.getClass() != TeleportData.class
                        || queued.getMode() != MovePlayerPacket.Mode.RESPAWN.ordinal()) break;
                int phase = -1;
                for (int i = 0; i < tested.size(); i++)
                    if (sameReset(tested.get(i), queued)) { phase = phases.get(i); break; }
                if (phase == -1) {
                    boolean exact = new Vec3(input.getPosition()).distanceTo(queued.getPosition()) < 1.0E-4F;
                    phase = exact ? 1 : session.authInputPackets().matchesLegacyReset(queued, input) ? 2 : 0;
                    tested.add(queued);phases.add(phase);
                }
                if (phase != 0) {
                    confirmed = queued;
                    movingReset = phase == 2;
                }
            }
            if (confirmed != null) {
                confirmedReset = true;
                input.getInputData().add(PlayerAuthInputData.HANDLE_TELEPORT);
                boolean reached = false;
                for (var queued : teleports.getQueuedTeleports()) {
                    if (reached && !sameReset(confirmed, queued)) break;
                    queued.accept();
                    reached |= queued == confirmed;
                }
                if (log != null) log.event("legacy_reset_motion_confirmed",
                        ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                "inputTick", input.getTick(), "target", confirmed.getPosition().toVector3f(),
                                "moving", movingReset));
            }
        }
        if (input instanceof ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerInput
                && session.player().vehicleData == null
                && head != null && head.getClass() == TeleportData.class
                && (head.getMode() == MovePlayerPacket.Mode.TELEPORT.ordinal()
                    || head.getMode() == MovePlayerPacket.Mode.RESPAWN.ordinal()
                        && input.getPosition() != null
                        && new Vec3(input.getPosition()).distanceTo(head.getPosition()) < 1.0E-4F)
                && input.getInputData().contains(PlayerAuthInputData.HANDLE_TELEPORT)
                && input.getPosition() != null
                && head.matchesConfirmation(new Vec3(input.getPosition()), true)) {
            head.accept();
            if (legacyReset) confirmedReset = true;
            if (log != null) log.event("legacy_teleport_position_confirmed",
                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                            "inputTick", input.getTick(), "target", head.getPosition().toVector3f(),
                            "mode", head.getMode()));
        }
        final boolean preserveResetObservation = movingReset;
        if (legacyReset && !confirmedReset) {



            teleports.predictWhileLegacyResetPending(true);
        } else teleports.drainReadyTeleports(input, session.player().vehicleData == null, session.player().tick(), hasHandledTeleport(input), data -> {
            lastApplied[0] = data;
            if (data instanceof RewindData rewind) PredictionRewind.process(session, rewind);
            else if (data instanceof CorrectionResetData reset) {
                applyHardCorrection(reset, input, true);
                skipTravel[0] = true;
            } else {
                if (applyTeleport(data)) skipTravel[0] = true;
                if (preserveResetObservation && data.getClass() == TeleportData.class
                        && data.getMode() == MovePlayerPacket.Mode.RESPAWN.ordinal())
                    session.player().captureInputPosition(input, session.playerYOffset());
            }
        });
        if (legacyReset) teleports.predictWhileLegacyResetPending(true);
        var player = session.player();
        var applied = lastApplied[0];
        if (applied != null && !(applied instanceof CorrectionResetData) && !(applied instanceof RewindData)
                && applied.getMode() == MovePlayerPacket.Mode.RESPAWN.ordinal()) {



            boolean immobile = !skipTravel[0] && session.detectionEnabled() && player.vehicleData == null
                    && input.getDelta() != null && input.getDelta().lengthSquared() == 0
                    && input.getPosition() != null
                    && new Vec3(input.getPosition()).distanceTo(applied.getPosition()) < 1.0E-4F
                    && session.authInputPackets().simulation().certainVelocity == null
                    && !session.teleports().hasPendingCorrection();
            String phase = skipTravel[0] ? "teleport_skip" : immobile ? "immobile" : "travel";
            if (immobile) skipTravel[0] = true;
            if (log != null) log.event("respawn_input_phase",
                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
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

    private static boolean sameReset(TeleportData first, TeleportData second) {
        return second.getClass() == TeleportData.class && second.getMode() == first.getMode()
                && second.isOnGround() == first.isOnGround()
                && second.getPosition().squaredDistanceTo(first.getPosition()) == 0;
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
                input instanceof ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerInput);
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
        var external = prediction == null ? null : prediction.simulation().certainVelocity;
        if (data.getMode() == MovePlayerPacket.Mode.RESPAWN.ordinal())
            player.applyLegacyResetPrecedingMetadata(data.precedingPoseMetadataRevision());
        player.acceptTeleport(interpolate ? origin : target.down(offset), data.isOnGround());
        if (data.getMode() == MovePlayerPacket.Mode.RESPAWN.ordinal())
            player.resetLegacyRespawnDimensions();
        if (normal && !interpolate) player.setVelocity(target.subtract(origin.up(offset)));
        if (prediction != null) {
            prediction.reset();
            prediction.simulation().certainVelocity = external;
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
        var external = prediction.simulation().certainVelocity;
        if (external == reset.includedExternalImpulse()) external = null;
        player.acceptTeleport(reset.nativeTargetFoot(), reset.isOnGround());
        if (reset.deliveredVelocity() != null) player.setVelocity(reset.deliveredVelocity());
        player.acceptInputPosition(reset.confirmedFoot(input, hasHandledTeleport(input)), java.util.List.of());
        player.resetCorrectionObservation();
        prediction.reset();
        prediction.simulation().certainVelocity = external;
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
