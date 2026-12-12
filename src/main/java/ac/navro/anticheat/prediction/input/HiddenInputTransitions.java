package ac.navro.anticheat.prediction.input;

import ac.navro.anticheat.collision.CollisionPhysicsState;
import ac.navro.anticheat.data.input.PacketVector3;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.PredictionState;
import ac.navro.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

import java.util.Set;


final class HiddenInputTransitions {
    private static final int MAX_HIDDEN_STEPS = 2;

    private HiddenInputTransitions() {}

    record Candidate(float error, PredictionState state, int hidden) {}

    static Candidate search(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            Vec3 lastSent,
            PacketVector3 lastRotation,
            PacketVector3 observedRotation,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial trial,
            HiddenRotationPrediction.Budget budget,
            Runnable rememberEnd) {
        return searchStep(p, tick, start, replay, lastSent, lastRotation, observedRotation,
                hiddenActions, observedActions, trial, budget, rememberEnd, 0, null);
    }

    private static Candidate searchStep(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            Vec3 lastSent,
            PacketVector3 lastRotation,
            PacketVector3 observedRotation,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial trial,
            HiddenRotationPrediction.Budget budget,
            Runnable rememberEnd,
            int hidden,
            Candidate best) {
        var directions = MissingInputPrediction.directions(p.livePlayer.protocolVersion());
        if (hidden > 0) {
            for (var direction : directions) {
                if (!budget.take(1)) return best;
                start.restore(p);
                MissingInputPrediction.prepare(p, direction, observedRotation.y(),
                        observedRotation.x(), observedActions);
                trial.run(tick, null, true);
                if (!MovePlayerSendPolicy.wouldSend(MovePlayerSendPolicy.spatialPosition(p),
                        lastSent, p.velocity, observedRotation, lastRotation)) continue;
                float error = p.inputPositionResidual(p.position).length();
                if (!Float.isFinite(error)) continue;
                if (error == 0) rememberEnd.run();
                if (best == null || error < best.error())
                    best = new Candidate(error, PredictionState.capture(p), hidden);
            }
        }
        if (hidden == MAX_HIDDEN_STEPS) return best;
        for (var direction : directions) {
            if (!budget.take(1)) return best;
            start.restore(p);
            MissingInputPrediction.prepare(p, direction, lastRotation.y(), lastRotation.x(),
                    hidden == 0 ? hiddenActions : Set.of());
            trial.run(tick, hidden == 0 ? replay : null, hidden != 0);
            if (MovePlayerSendPolicy.wouldSend(MovePlayerSendPolicy.spatialPosition(p),
                    lastSent, p.velocity, lastRotation, lastRotation)) continue;
            best = searchStep(p, tick, PredictionState.capture(p), null, lastSent,
                    lastRotation, observedRotation, hiddenActions, observedActions, trial,
                    budget, rememberEnd, hidden + 1, best);
            if (budget.limited) return best;
        }
        return best;
    }
}
