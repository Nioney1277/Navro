package ac.navro.proxy.prediction.engine;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.network.protocol.BedrockProtocolCapabilities;
import ac.navro.proxy.prediction.collision.CollisionPhysicsState;
import ac.navro.proxy.prediction.state.PredictionContext;
import ac.navro.proxy.prediction.state.PredictionSnapshot;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;


final class MissingInputPrediction {
    private static final Vec3[] DIRECTIONS = {
            new Vec3(0, 0, 0), new Vec3(1, 0, 0), new Vec3(0, 0, 1),
            new Vec3(-1, 0, 0), new Vec3(0, 0, -1),
            InputMath.bounded(new Vec3(1, 0, 1)), InputMath.bounded(new Vec3(1, 0, -1)),
            InputMath.bounded(new Vec3(-1, 0, 1)), InputMath.bounded(new Vec3(-1, 0, -1))};

    private MissingInputPrediction() { }

    static boolean needed(PredictionContext p) {


        return p.wire.rawInputPosition() != null && p.wire.movementInputSource() == InputMath.Source.NONE && p.vehicleData == null
                && (!p.wire.isMovementExempted() || ac.navro.proxy.prediction.physics.FlightPhysics.usesHistoricalFlight(p.wire.protocolVersion())
                    && !p.wire.isExempted()) && !p.doingInventoryAction;
    }

    @FunctionalInterface interface Trial { void run(long tick, CollisionPhysicsState.Snapshot replay); }

    static void run(PredictionContext p, long tick, CollisionPhysicsState.Snapshot replay, Trial trial) {
        if (ac.navro.proxy.prediction.physics.FlightPhysics.usesHistoricalFlight(p.wire.protocolVersion()) && p.wire.flying()) {
            runFlight(p, tick, replay, trial);
            return;
        }
        var solver = new Solver(p, tick, replay, trial);
        if (p.wire.protocolVersion() >= 388 && p.inputMode == InputMode.MOUSE
                && InputMath.trustedDigitalDevice(p.wire.deviceOs())) {
            solver.evaluate(InputMath.legacyDirection(p.inputData));
        } else {
            Result[] axes = new Result[3];
            for (int i = 0; i < DIRECTIONS.length; i++) {
                Result result = solver.evaluate(DIRECTIONS[i]);
                if (i < 3) axes[i] = result;
                if (solver.matches()) break;
            }
            if (!solver.matches()) {
                Vec3 positionSolution = inverse(axes[0].positionError, axes[1].positionError, axes[2].positionError);
                if (positionSolution != null) solver.evaluate(positionSolution);
                if (!solver.matches() && p.wire.hasClientVelocity()) {
                    Vec3 velocitySolution = inverse(axes[0].velocityError, axes[1].velocityError, axes[2].velocityError);
                    if (velocitySolution != null) solver.evaluate(velocitySolution);
                }
            }
            for (int i = 0; i < 4 && !solver.matches(); i++) solver.refine();
        }
        boolean matched = solver.matches();
        (matched ? solver.best : solver.primary).state.restore(p);


        p.missingInputResidual = matched ? 0 : Math.max(solver.best.error,
                solver.best.collisionsMatch ? 0 : p.maxOffset);
    }

    private static void runFlight(PredictionContext p, long tick, CollisionPhysicsState.Snapshot replay, Trial trial) {
        var initial = PredictionSnapshot.capture(p);
        Result best = null, primary = null;
        boolean matched = false;
        for (int mask=0; mask<16; mask++) {
            initial.restore(p);
            p.legacyFlightInputMask = mask;
            var solver = new Solver(p, tick, replay, trial);
            Result[] axes = new Result[3];
            for (int i=0; i<DIRECTIONS.length; i++) {
                Result result = solver.evaluate(DIRECTIONS[i]);
                if (i<3) axes[i] = result;
                if (solver.matches()) break;
            }
            if (!solver.matches()) {
                Vec3 input = inverse(axes[0].positionError, axes[1].positionError, axes[2].positionError);
                if (input != null) solver.evaluate(input);
                if (!solver.matches() && p.wire.hasClientVelocity()) {
                    input = inverse(axes[0].velocityError, axes[1].velocityError, axes[2].velocityError);
                    if (input != null) solver.evaluate(input);
                }
            }
            for (int i=0; i<4 && !solver.matches(); i++) solver.refine();
            replay = solver.replay;
            if (primary == null) primary = solver.primary;
            if (best == null || solver.matches() || solver.best.error < best.error) best = solver.best;
            if (solver.matches()) { matched = true; break; }
        }
        (matched ? best : primary).state.restore(p);
        p.missingInputResidual = matched ? 0 : Math.max(best.error, best.collisionsMatch ? 0 : p.maxOffset);
    }

    private static Vec3 inverse(Vec3 origin, Vec3 xEnd, Vec3 zEnd) {
        Vec3 x = origin.subtract(xEnd), z = origin.subtract(zEnd);
        double xx = dot(x,x), zz = dot(z,z), xz = dot(x,z), trace = xx + zz;
        if (!Double.isFinite(trace) || trace < 1e-24) return null;
        double xo = dot(x,origin), zo = dot(z,origin), determinant = xx * zz - xz * xz;


        float a, b;
        if (determinant > xx * zz * 1e-12) {
            a = (float)((xo * zz - zo * xz) / determinant);
            b = (float)((zo * xx - xo * xz) / determinant);
        } else {
            a = (float)(xo / trace); b = (float)(zo / trace);
        }
        if (!Float.isFinite(a) || !Float.isFinite(b)) return null;
        return new Vec3(a, 0, b);
    }

    private static double dot(Vec3 a, Vec3 b) {
        return (double)a.x*b.x + (double)a.y*b.y + (double)a.z*b.z;
    }

    private record Result(Vec3 input, Vec3 positionError, Vec3 velocityError, float error,
                          boolean collisionsMatch, PredictionSnapshot state) { }

    private static final class Solver {
        final PredictionContext player;
        final long tick;
        final Trial trial;
        final PredictionSnapshot start;
        CollisionPhysicsState.Snapshot replay;
        Result primary, best;

        Solver(PredictionContext player, long tick, CollisionPhysicsState.Snapshot replay, Trial trial) {
            this.player = player; this.tick = tick; this.replay = replay; this.trial = trial;
            start = PredictionSnapshot.capture(player);
        }

        boolean matches() { return best != null && best.error < player.maxOffset && best.collisionsMatch; }

        void refine() {
            Result center = best;
            Result x = evaluate(center.input.add(.05F,0,0));
            if (matches()) return;
            Result z = evaluate(center.input.add(0,0,.05F));
            if (matches()) return;
            boolean velocity = player.wire.hasClientVelocity() && center.positionError.length() < player.maxOffset;
            Vec3 factors = inverse(velocity?center.velocityError:center.positionError,
                    velocity?x.velocityError:x.positionError, velocity?z.velocityError:z.positionError);
            if (factors != null) evaluate(center.input.add(x.input.subtract(center.input).multiply(factors.x))
                    .add(z.input.subtract(center.input).multiply(factors.z)));
        }

        Result evaluate(Vec3 input) {
            input = InputMath.bounded(input);
            start.restore(player);
            player.input = input.clone(); player.wire.acceptPredictionInput(input);
            trial.run(tick, replay);
            if (replay == null) replay = player.collisionPhysics.snapshot();
            Vec3 positionError = player.inputPositionResidual(player.position);
            Vec3 velocityError = player.wire.hasClientVelocity()
                    ? player.unvalidatedTickEnd.subtract(player.velocity) : Vec3.ZERO.clone();
            float error = Math.max(positionError.length(), velocityError.length());
            if (!Float.isFinite(error)) error = Float.POSITIVE_INFINITY;
            boolean collisionMatch = !player.wire.hasClientCollisionFlags()
                    || player.horizontalCollision == player.hasInput(PlayerAuthInputData.HORIZONTAL_COLLISION)
                    && player.verticalCollision == player.hasInput(PlayerAuthInputData.VERTICAL_COLLISION);
            var result = new Result(input.clone(), positionError, velocityError, error, collisionMatch, PredictionSnapshot.capture(player));
            if (primary == null) primary = result;
            boolean valid = result.error < player.maxOffset && result.collisionsMatch;
            boolean bestValid = matches();
            if (best == null || valid && !bestValid
                    || valid == bestValid && (result.error < best.error
                        || result.error == best.error && result.collisionsMatch && !best.collisionsMatch)) best = result;
            return result;
        }
    }
}
