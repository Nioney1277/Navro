package ac.navro.proxy.prediction.teleport;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.collision.Collider;
import ac.navro.proxy.prediction.collision.ProtocolEntityTolerance;
import ac.navro.proxy.common.data.input.TickData;
import ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics;
import ac.navro.proxy.prediction.engine.PredictionRunner;
import ac.navro.proxy.prediction.physics.RiptidePhysics;
import ac.navro.proxy.network.protocol.BackendType;
import ac.navro.proxy.network.session.SessionState;
import ac.navro.proxy.prediction.teleport.data.RewindData;

public final class PredictionRewind {
    private PredictionRewind() { }

    public static void process(SessionState session, RewindData correction) {
        var wire = session.player();
        if (session.teleports().isTeleporting() || wire.vehicleData != null) return;
        long liveTick = wire.tick();
        if (correction.inputTick() >= liveTick) return;
        if (wire.isMovementExempted()) {
            session.authInputPackets().processExemptedMovement();
            return;
        }
        var history = session.teleports().getAuthInputHistory();
        TickData source = history.get(correction.inputTick());
        long distance = liveTick - correction.inputTick();
        if (source == null || distance > session.rewindHistorySize()
                || history.subMap(correction.inputTick(), false, liveTick, false).size() != distance - 1) {
            trace(session, "prediction_rewind_missing_history", correction, 0);
            session.teleports().teleport(correction.getPosition());
            return;
        }

        var prediction = session.authInputPackets();
        var context = prediction.context();
        var liveInput = wire.snapshot(session.fluidState());
        var liveItemUse = prediction.itemUse().getItemUseTracker().snapshot();
        var liveRiptide = RiptidePhysics.snapshot(context);

        boolean transactional = wire.protocolVersion() == 313;
        var livePrediction = transactional ? ac.navro.proxy.prediction.state.PredictionSnapshot.capture(context) : null;
        java.util.List<ac.navro.proxy.prediction.teleport.data.RewindHistory> staged = transactional
                ? new java.util.ArrayList<>() : null;
        if (!transactional) prediction.velocityPackets().consumeBdsCorrectedExternalMotion(
                correction.externalMotionSequence(), correction.tick());
        long precedingResize = wire.aabbResizeRevision();
        int replayed = 0;
        boolean failed = false;
        try {
            if (transactional) {
                requireHistoricalFluid(source);


                prediction.velocityPackets().excludeBdsCorrectedCandidates(
                        correction.externalMotionSequence(), correction.tick());
            }
            restoreBaseline(session, correction, source, staged);
            precedingResize = wire.aabbResizeRevision();
            for (long tick = correction.inputTick() + 1; tick < liveTick; tick++) {
                var input = history.get(tick);
                if (transactional) requireHistoricalFluid(input);
                wire.restoreReplayInput(input.state(), precedingResize);
                prediction.itemUse().getItemUseTracker().restore(input.itemUseSnapshot());
                RiptidePhysics.restore(context, input.riptideStartState());
                context.begin();


                new PredictionRunner(context).run(tick, input.state().collisionState());
                context.syncWire();
                acceptHistoricalPrediction(session, tick, staged);
                wire.completePredictionInput();
                precedingResize = input.endAabb() == null
                        ? wire.aabbResizeRevision() : input.endAabb().resizeRevision();
                replayed++;
            }
        } catch (ac.navro.proxy.prediction.environment.FluidModelUnavailable unknown) {
            failed = true;
            if (livePrediction != null) livePrediction.restore(context);
            session.fluidState().markUnavailable(unknown.result());
            context.fluidPrediction.load(session.fluidState());
            trace(session, "prediction_rewind_fluid_unavailable", correction, replayed);
            return;
        } finally {


            if (!failed) wire.restoreReplayInput(liveInput, precedingResize);
            prediction.itemUse().getItemUseTracker().restore(liveItemUse);


            if (!failed) RiptidePhysics.restore(context, liveRiptide);
        }
        if (transactional) {
            prediction.velocityPackets().consumeBdsCorrectedExternalMotion(
                    correction.externalMotionSequence(), correction.tick());
            session.commitRewindBaselines(staged);
        }
        if (session.backendType() == BackendType.BDS) session.teleports().startCorrectionCooldown();

        trace(session, "prediction_rewind_applied", correction, replayed);
    }

    private static void requireHistoricalFluid(TickData frame) {
        var fluid = frame == null || frame.state() == null ? null : frame.state().fluidState();
        ac.navro.proxy.prediction.environment.LiquidPhysics.requireModel(313,
                fluid == null ? null : fluid.liquids());
    }

    private static void restoreBaseline(SessionState session, RewindData correction, TickData source,
            java.util.List<ac.navro.proxy.prediction.teleport.data.RewindHistory> staged) {
        var wire = session.player();
        var context = session.authInputPackets().context();
        wire.collisionPhysics.restore(source.state().collisionState());
        wire.setCollisionPenetratingFrames(source.state().collisionPenetratingFrames());
        session.fluidState().restore(source.state().fluidState());
        context.fallDistance = source.fallDistance();
        context.fluidPrediction.swimSpeedMultiplier = source.swimSpeedMultiplier();
        context.fluidPrediction.waterDrag = source.waterDrag();
        context.bounceGravityCorrection = null;
        RiptidePhysics.restore(context, source.riptideEndState());
        float sourceOffset = source.state().observedPosition() == null
                ? session.playerYOffset() : source.state().observedPosition().yOffset();
        correction.restoreAabb(wire, source.endAabb(), sourceOffset);
        wire.setVelocity(correction.tickEnd());
        wire.setCollisionResult(false, false, correction.isOnGround());
        wire.resetCorrectionObservation();
        cacheBaseline(session, correction.inputTick(), correction.yOffset(sourceOffset),source.state().simulationFrame(), staged);
    }

    private static void acceptHistoricalPrediction(SessionState session, long tick,
            java.util.List<ac.navro.proxy.prediction.teleport.data.RewindHistory> staged) {
        var wire = session.player();
        var context = session.authInputPackets().context();
        var tolerance = session.sampleEntityTolerance().tolerance();
        if (tolerance.collided() && !context.collisionPhysics.pushedByBlock()) {
            Vec3 target = ProtocolEntityTolerance.clampAccepted(
                    context.position, context.unvalidatedPosition, tolerance);
            Vec3 motion = wire.hasClientVelocity() ? ProtocolEntityTolerance.clampAccepted(
                    context.velocity, context.unvalidatedTickEnd, tolerance) : context.velocity.clone();
            wire.rebasePosition(target, false);
            wire.setVelocity(motion);
            wire.collisionPhysics.acceptClientPosition();
            cacheBaseline(session, tick, session.playerYOffset(), wire.simulationFrame(), staged);
        } else if (!tolerance.collided()) {
            if (wire.hasClientVelocity() && context.velocity.distanceTo(context.unvalidatedTickEnd) < context.maxOffset)
                wire.setVelocity(context.unvalidatedTickEnd);
            if (wire.inputPositionDistance(wire.position()) < context.maxOffset)
                Collider.acceptInputPosition(wire, session.collisionWorld(), wire.inputPositionTarget());
        }
        if (wire.inputPositionDistance(wire.position()) > context.maxOffset) wire.resetCorrectionObservation();
    }

    private static void cacheBaseline(SessionState session, long tick, float yOffset, long simulationFrame,
            java.util.List<ac.navro.proxy.prediction.teleport.data.RewindHistory> staged) {
        if (staged == null) {
            session.cacheRewindBaseline(tick, yOffset, simulationFrame);
            return;
        }
        var wire = session.player();
        staged.add(new ac.navro.proxy.prediction.teleport.data.RewindHistory(tick, wire.position().up(yOffset),
                new ac.navro.proxy.common.data.input.PredictionData(Vec3.ZERO.clone(), Vec3.ZERO.clone(), wire.velocity().clone()),
                wire.snapshotAabb(), yOffset, wire.onGround(), simulationFrame));
    }

    private static void trace(SessionState session, String event, RewindData correction, int replayed) {
        var diagnostics = session.player().worldDiagnostics();
        if (diagnostics != null) diagnostics.event(event, WorldCollisionDiagnostics.fields(
                "sourceTick", correction.tick(), "replayedInputs", replayed,
                "backendType", session.backendType().name(),
                "includedMotionSequence", correction.externalMotionSequence(),
                "position", session.player().position().toVector3f(),
                "velocity", session.player().velocity().toVector3f()));
    }
}
