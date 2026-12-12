package ac.navro.anticheat.prediction.input;

import ac.navro.anticheat.collision.HistoricalPositionState;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.PredictionState;
import ac.navro.anticheat.prediction.data.OmittedEndState;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;






public final class EndVelocityUncertainty {
    private EndVelocityUncertainty() {}

    public record Range(OmittedEndState min, OmittedEndState max, boolean xAxis) {
        public boolean contains(Vec3 value) {
            Vec3 a = min.velocity(), b = max.velocity();
            return value.y == a.y
                    && (xAxis
                            ? value.z == a.z && value.x >= a.x && value.x <= b.x
                            : value.x == a.x && value.z >= a.z && value.z <= b.z);
        }

        boolean covers(OmittedEndState state) {
            return compatible(min, state, xAxis) && contains(state.velocity());
        }

        Vec3 at(float fraction) {
            return interpolate(min.velocity(), max.velocity(), fraction);
        }

        Vec3 afterCollisionAt(float fraction) {
            return interpolate(min.afterCollision(), max.afterCollision(), fraction);
        }

        private Vec3 interpolate(Vec3 a, Vec3 b, float fraction) {
            float low = xAxis ? a.x : a.z, high = xAxis ? b.x : b.z;
            float value = Math.max(low, Math.min(high, low + (high - low) * fraction));
            return xAxis ? new Vec3(value, a.y, a.z) : new Vec3(a.x, a.y, value);
        }
    }

    public static List<Range> ranges(List<OmittedEndState> states) {
        var result = new ArrayList<Range>();
        var used = new boolean[states.size()];
        for (int i = 0; i < states.size(); i++) {
            if (used[i]) continue;
            var first = states.get(i);
            if (!finite(first.velocity())) continue;
            boolean xAxis =
                    states.stream()
                            .anyMatch(
                                    other ->
                                            other.velocity().x != first.velocity().x
                                                    && compatible(first, other, true));
            var min = first;
            var max = first;
            for (int j = i + 1; j < states.size(); j++) {
                var other = states.get(j);
                if (used[j] || !finite(other.velocity()) || !compatible(first, other, xAxis))
                    continue;
                used[j] = true;
                if (coordinate(other, xAxis) < coordinate(min, xAxis)) min = other;
                if (coordinate(other, xAxis) > coordinate(max, xAxis)) max = other;
            }
            if (coordinate(min, xAxis) < coordinate(max, xAxis))
                result.add(new Range(min, max, xAxis));
        }
        return List.copyOf(result);
    }

    private static float coordinate(OmittedEndState state, boolean xAxis) {
        return xAxis ? state.velocity().x : state.velocity().z;
    }

    private static boolean compatible(OmittedEndState a, OmittedEndState b, boolean xAxis) {
        return samePhase(a, b)
                && (xAxis ? a.velocity().z == b.velocity().z : a.velocity().x == b.velocity().x);
    }

    static boolean sameState(OmittedEndState a, OmittedEndState b) {
        return samePhase(a, b)
                && sameVector(a.velocity(), b.velocity())
                && sameVector(a.afterCollision(), b.afterCollision());
    }

    static boolean samePhase(OmittedEndState a, OmittedEndState b) {
        return a.velocity().y == b.velocity().y
                && a.horizontal() == b.horizontal()
                && a.vertical() == b.vertical()
                && a.ground() == b.ground()
                && a.collision().collidedPreviousTick() == b.collision().collidedPreviousTick()
                && samePositionPhase(
                        a.collision().frame().position(), b.collision().frame().position())
                && a.collision().frame().historical().equals(b.collision().frame().historical());
    }

    private static boolean sameVector(Vec3 a, Vec3 b) {
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }

    private static boolean finite(Vec3 value) {
        return Float.isFinite(value.x) && Float.isFinite(value.y) && Float.isFinite(value.z);
    }

    private static boolean samePositionPhase(
            HistoricalPositionState.Snapshot a, HistoricalPositionState.Snapshot b) {
        return a.known() == b.known()
                && a.heightOffset() == b.heightOffset()
                && a.persistentStepOffset() == b.persistentStepOffset()
                && a.reconstructedPosition() == b.reconstructedPosition()
                && a.lastReconstructionStepOffset() == b.lastReconstructionStepOffset()
                && (a.physicalBox() == null
                        ? b.physicalBox() == null
                        : a.physicalBox().equals(b.physicalBox()))
                && (a.nativePosition() == null
                        ? b.nativePosition() == null
                        : b.nativePosition() != null
                                && a.nativePosition().x == b.nativePosition().x
                                && a.nativePosition().y == b.nativePosition().y
                                && a.nativePosition().z == b.nativePosition().z);
    }

    record Fit(PredictionState start, PredictionState end, float error) {}

    private record Sample(float fraction, Vec3 residual, Fit fit) {}

    static Fit fit(
            PlayerSimulation p,
            long tick,
            PredictionState initial,
            Range range,
            Vec3 direction,
            float yaw,
            float pitch,
            Set<PlayerAuthInputData> actions,
            MissingInputPrediction.Trial trial,
            HiddenRotationPrediction.Budget budget) {
        Sample left =
                sample(p, tick, initial, range, direction, yaw, pitch, actions, trial, budget, 0);
        Sample right =
                sample(p, tick, initial, range, direction, yaw, pitch, actions, trial, budget, 1);
        if (left == null || right == null) return null;
        Fit best = left.fit.error <= right.fit.error ? left.fit : right.fit;
        for (int attempt = 0; attempt < 4 && best.error != 0; attempt++) {
            Vec3 span = right.residual.subtract(left.residual);
            double length = dot(span, span);
            if (!(length > 0)) break;
            double fraction = -dot(left.residual, span) / length;
            if (!(fraction > 0 && fraction < 1)) break;
            float middle = (float) (left.fraction + (right.fraction - left.fraction) * fraction);
            if (!(middle > left.fraction && middle < right.fraction)) break;
            Sample sample =
                    sample(
                            p, tick, initial, range, direction, yaw, pitch, actions, trial, budget,
                            middle);
            if (sample == null) break;
            if (sample.fit.error < best.error) best = sample.fit;
            if (dot(sample.residual, span) < 0) left = sample;
            else right = sample;
        }
        return best;
    }

    private static double dot(Vec3 a, Vec3 b) {
        return (double) a.x * b.x + (double) a.y * b.y + (double) a.z * b.z;
    }

    private static Sample sample(
            PlayerSimulation p,
            long tick,
            PredictionState initial,
            Range range,
            Vec3 direction,
            float yaw,
            float pitch,
            Set<PlayerAuthInputData> actions,
            MissingInputPrediction.Trial trial,
            HiddenRotationPrediction.Budget budget,
            float fraction) {
        if (!budget.take(1)) return null;
        initial.restore(p);
        var state = range.min;
        p.velocity = range.at(fraction);
        p.lastTickFinalVelocity = p.velocity.clone();
        p.afterCollision = range.afterCollisionAt(fraction);
        p.horizontalCollision = state.horizontal();
        p.verticalCollision = state.vertical();
        p.onGround = state.ground();
        p.livePlayer.setVelocity(p.velocity);
        p.livePlayer.setAfterCollision(p.afterCollision);
        p.livePlayer.setCollisionResult(p.horizontalCollision, p.verticalCollision, p.onGround);
        p.collisionPhysics.restoreRuntimeSnapshot(state.collision());
        var start = PredictionState.capture(p);
        MissingInputPrediction.prepare(p, direction, yaw, pitch, actions);
        trial.run(tick, null, false);
        Vec3 residual = p.inputPositionResidual(p.position);
        return new Sample(
                fraction, residual, new Fit(start, PredictionState.capture(p), residual.length()));
    }
}
