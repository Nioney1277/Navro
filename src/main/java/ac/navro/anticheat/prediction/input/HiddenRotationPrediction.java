package ac.navro.anticheat.prediction.input;

import ac.navro.anticheat.collision.CollisionPhysicsState;
import ac.navro.anticheat.data.input.PacketVector3;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.PredictionState;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

import java.util.Set;


final class HiddenRotationPrediction {
    private static final int MAX_PHYSICAL_TRIALS = 96;
    private static final int MAX_REFINEMENTS = 6;

    static final class Budget {
        int trials;
        boolean limited;
        private final int maximum;

        Budget() {
            this(MAX_PHYSICAL_TRIALS);
        }

        Budget(int maximum) {
            this.maximum = maximum;
        }

        boolean take(int steps) {
            if (trials + steps > maximum) {
                limited = true;
                return false;
            }
            trials += steps;
            return true;
        }
    }

    record Candidate(PredictionState hidden, PredictionState observed, float error) {}

    private record Sample(float delta, Vec3 residual, Candidate candidate, boolean legal) {}

    record Bounds(float min, float max) {}





    record HeldModel(
            boolean xAxis,
            float velocity,
            float target,
            float initialOffset,
            float accelerationMin,
            float accelerationMax,
            float observedAcceleration,
            Bounds bounds) {}

    static HeldModel heldModel(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            Vec3 direction,
            Vec3 finalDirection,
            Vec3 lastSent,
            PacketVector3 last,
            PacketVector3 observed,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial hiddenTrial,
            MissingInputPrediction.Trial trial,
            Budget budget) {
        if (!budget.take(3)) return null;
        start.restore(p);
        Vec3 velocity = p.velocity.clone();
        Vec3 target = p.inputPositionResidual(p.position);
        Vec3 offset = MovePlayerSendPolicy.spatialPosition(p).subtract(lastSent);
        Bounds bounds = bounds(last);
        Vec3[] moves = new Vec3[3];
        for (int i = 0; i < 3; i++) {
            start.restore(p);
            var rotation = i == 2 ? observed : turned(last, i == 0 ? bounds.min : bounds.max);
            MissingInputPrediction.prepare(
                    p,
                    i == 2 ? finalDirection : direction,
                    rotation.y(),
                    rotation.x(),
                    i == 2 ? observedActions : hiddenActions);
            (i == 2 ? trial : hiddenTrial).run(tick, replay, false);
            if (p.collisionAirSlipperiness != .6F
                    || p.collisionStartSlowed
                    || p.collisionStartVelocity == null) return null;
            moves[i] = p.afterCollision.clone();
        }
        boolean xAxis = Math.abs(moves[1].x - moves[0].x) > Math.abs(moves[1].z - moves[0].z);
        float v = xAxis ? velocity.x : velocity.z;
        float a = (xAxis ? moves[0].x : moves[0].z) - v;
        float b = (xAxis ? moves[1].x : moves[1].z) - v;
        if (a == b) return null;
        return new HeldModel(
                xAxis,
                v,
                xAxis ? target.x : target.z,
                xAxis ? offset.x : offset.z,
                a,
                b,
                (xAxis ? moves[2].x : moves[2].z) - v,
                bounds);
    }

    static Candidate refineHeld(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            Vec3 direction,
            Vec3 finalDirection,
            Vec3 lastSent,
            PacketVector3 last,
            PacketVector3 observed,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial hiddenTrial,
            MissingInputPrediction.Trial trial,
            Budget budget,
            int steps,
            HeldModel model) {
        if (model == null) return null;
        final double drag = .6F * .91F;
        double velocity = model.velocity, derivative = 0, displacement = 0, span = 0;
        for (int i = 0; i < steps; i++) {
            displacement += velocity;
            span += derivative + 1;
            velocity *= drag;
            derivative = (derivative + 1) * drag;
        }
        displacement += velocity + model.observedAcceleration;
        span += derivative;
        double acceleration = (model.target - displacement) / span;
        double fraction =
                (acceleration - model.accelerationMin)
                        / (model.accelerationMax - model.accelerationMin);
        if (!(fraction >= 0 && fraction <= 1)) return null;
        double position = model.initialOffset;
        velocity = model.velocity;
        for (int i = 0; i < steps; i++) {
            position += velocity + acceleration;
            velocity = (velocity + acceleration) * drag;


            if (Math.abs(position) > .0101) return null;
        }
        float delta = (float) (model.bounds.min + (model.bounds.max - model.bounds.min) * fraction);
        double slope =
                span
                        * (model.accelerationMax - model.accelerationMin)
                        / (model.bounds.max - model.bounds.min);
        Candidate best = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            Sample result =
                    sample(
                            p,
                            tick,
                            start,
                            replay,
                            false,
                            direction,
                            finalDirection,
                            lastSent,
                            last,
                            observed,
                            hiddenActions,
                            observedActions,
                            hiddenTrial,
                            trial,
                            budget,
                            delta,
                            steps,
                            true);
            if (result == null) break;
            best = better(best, result);
            if (best != null && best.error == 0) break;
            float next =
                    (float) (delta + (model.xAxis ? result.residual.x : result.residual.z) / slope);
            if (next == delta || next < model.bounds.min || next > model.bounds.max) break;
            delta = next;
        }
        return best;
    }

    private HiddenRotationPrediction() {}

    static PacketVector3 turned(PacketVector3 last, float delta) {


        return new PacketVector3(
                last.x(),
                MathUtil.wrapDegrees(last.y() + delta),
                MathUtil.wrapDegrees(last.z() + delta));
    }

    static Bounds bounds(PacketVector3 last) {
        return new Bounds(bound(last, -4.21875F), bound(last, 4.21875F));
    }

    private static float bound(PacketVector3 last, float outside) {
        float inside = 0;



        for (int i = 0; i < 26; i++) {
            float middle = (inside + outside) * .5F;
            if (middle == inside || middle == outside) break;
            if (MovePlayerSendPolicy.rotationWouldSend(turned(last, middle), last))
                outside = middle;
            else inside = middle;
        }
        return inside;
    }

    static Candidate refine(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            boolean continuation,
            Vec3 direction,
            Vec3 finalDirection,
            Vec3 lastSent,
            PacketVector3 last,
            PacketVector3 observed,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial hiddenTrial,
            MissingInputPrediction.Trial trial,
            Budget budget) {
        return refine(
                p,
                tick,
                start,
                replay,
                continuation,
                direction,
                finalDirection,
                lastSent,
                last,
                observed,
                hiddenActions,
                observedActions,
                hiddenTrial,
                trial,
                budget,
                1);
    }

    static Candidate refine(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            boolean continuation,
            Vec3 direction,
            Vec3 finalDirection,
            Vec3 lastSent,
            PacketVector3 last,
            PacketVector3 observed,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial hiddenTrial,
            MissingInputPrediction.Trial trial,
            Budget budget,
            int steps) {
        if (direction.horizontalLengthSquared() == 0) return null;
        Bounds bounds = bounds(last);
        Sample left =
                sample(
                        p,
                        tick,
                        start,
                        replay,
                        continuation,
                        direction,
                        finalDirection,
                        lastSent,
                        last,
                        observed,
                        hiddenActions,
                        observedActions,
                        hiddenTrial,
                        trial,
                        budget,
                        bounds.min,
                        steps);
        Sample right =
                sample(
                        p,
                        tick,
                        start,
                        replay,
                        continuation,
                        direction,
                        finalDirection,
                        lastSent,
                        last,
                        observed,
                        hiddenActions,
                        observedActions,
                        hiddenTrial,
                        trial,
                        budget,
                        bounds.max,
                        steps);
        Candidate best = better(null, left);
        best = better(best, right);
        if (left == null || right == null) return best;
        for (int i = 0; i < MAX_REFINEMENTS && (best == null || best.error != 0); i++) {
            Vec3 span = right.residual.subtract(left.residual);
            double norm = dot(span, span);
            if (!(norm > 0) || !Double.isFinite(norm)) break;
            double fraction = -dot(left.residual, span) / norm;
            if (!(fraction > 0 && fraction < 1)) break;
            float delta = (float) (left.delta + (right.delta - left.delta) * fraction);
            if (!(delta > left.delta && delta < right.delta)) break;
            Sample sample =
                    sample(
                            p,
                            tick,
                            start,
                            replay,
                            continuation,
                            direction,
                            finalDirection,
                            lastSent,
                            last,
                            observed,
                            hiddenActions,
                            observedActions,
                            hiddenTrial,
                            trial,
                            budget,
                            delta,
                            steps);
            if (sample == null) break;
            best = better(best, sample);
            if (dot(sample.residual, span) < 0) left = sample;
            else right = sample;
        }
        return best;
    }

    private static double dot(Vec3 a, Vec3 b) {
        return (double) a.x * b.x + (double) a.y * b.y + (double) a.z * b.z;
    }

    private static Candidate better(Candidate best, Sample sample) {
        return sample != null
                        && sample.legal
                        && Float.isFinite(sample.candidate.error)
                        && (best == null || sample.candidate.error < best.error)
                ? sample.candidate
                : best;
    }

    private static Sample sample(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            boolean continuation,
            Vec3 direction,
            Vec3 finalDirection,
            Vec3 lastSent,
            PacketVector3 last,
            PacketVector3 observed,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial hiddenTrial,
            MissingInputPrediction.Trial trial,
            Budget budget,
            float delta,
            int steps) {
        return sample(
                p,
                tick,
                start,
                replay,
                continuation,
                direction,
                finalDirection,
                lastSent,
                last,
                observed,
                hiddenActions,
                observedActions,
                hiddenTrial,
                trial,
                budget,
                delta,
                steps,
                false);
    }

    private static Sample sample(
            PlayerSimulation p,
            long tick,
            PredictionState start,
            CollisionPhysicsState.Snapshot replay,
            boolean continuation,
            Vec3 direction,
            Vec3 finalDirection,
            Vec3 lastSent,
            PacketVector3 last,
            PacketVector3 observed,
            Set<PlayerAuthInputData> hiddenActions,
            Set<PlayerAuthInputData> observedActions,
            MissingInputPrediction.Trial hiddenTrial,
            MissingInputPrediction.Trial trial,
            Budget budget,
            float delta,
            int steps,
            boolean abortOnSend) {
        if (!budget.take(steps + 1)) return null;
        start.restore(p);
        PacketVector3 rotation = turned(last, delta);
        boolean legal = true;
        for (int step = 0; step < steps; step++) {
            MissingInputPrediction.prepare(
                    p, direction, rotation.y(), rotation.x(), step == 0 ? hiddenActions : Set.of());
            hiddenTrial.run(tick, step == 0 ? replay : null, continuation || step != 0);
            legal &=
                    !MovePlayerSendPolicy.wouldSend(
                            MovePlayerSendPolicy.spatialPosition(p),
                            lastSent,
                            p.velocity,
                            rotation,
                            last);
            if (!legal && abortOnSend) return null;
        }
        var hidden = PredictionState.capture(p);
        MissingInputPrediction.prepare(
                p, finalDirection, observed.y(), observed.x(), observedActions);
        trial.run(tick, null, true);
        legal &=
                MovePlayerSendPolicy.wouldSend(
                        MovePlayerSendPolicy.spatialPosition(p),
                        lastSent,
                        p.velocity,
                        observed,
                        last);
        Vec3 residual = p.inputPositionResidual(p.position);
        return new Sample(
                delta,
                residual,
                new Candidate(hidden, PredictionState.capture(p), residual.length()),
                legal);
    }
}
