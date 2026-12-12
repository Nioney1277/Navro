package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;






public final class HistoricalActorCollisionSolver {
    private HistoricalActorCollisionSolver() { }

    public static boolean supports(int protocol) {
        return protocol == 388 || protocol == 389 || protocol == 390 || protocol == 407
                || protocol == 408 || protocol == 419
                || protocol == 422 || protocol == 428 || protocol == 431
                || switch (protocol) {
                    case 440, 448, 465, 471, 475, 486, 503, 527, 534, 544, 545,
                            554, 557, 560, 567, 568, 575, 582, 589 -> true;
                    default -> false;
                };
    }


    public static boolean supportsPreparedClip(int protocol) {
        return supportsPreparedGeometry(protocol) || protocol == 630;
    }


    public static boolean supportsPreparedGeometry(int protocol) {
        return supports(protocol) || protocol == 594 || protocol == 618 || protocol == 622;
    }





    public static Optional<LegacyCollisionSolver.Clip> clipPrepared(int protocol, Box stationary,
            Box moving, Vec3 velocity, Boolean suppressOverlapResolution) {
        if (!supportsPreparedClip(protocol) || suppressOverlapResolution == null
                || !valid(stationary) || !valid(moving) || !finite(velocity)) return Optional.empty();
        var result = LegacyCollisionSolver.clip(stationary, moving, velocity,
                suppressOverlapResolution, contactEpsilon(protocol));
        return finite(result.movement()) && Float.isFinite(result.depth())
                ? Optional.of(result) : Optional.empty();
    }


    public static boolean usesFiniteAxisLimit(int protocol) {
        return supports(protocol);
    }


    public static boolean supportsPreparedOrdinary(int protocol) {
        return protocol == 594 || protocol == 618 || protocol == 622 || protocol == 630;
    }


    public record AxisDepths(float x, float y, float z) {
        public float squaredLength() {
            float ySquared = y * y;
            float xySquared = x * x + ySquared;
            return z * z + xySquared;
        }
    }


    public record PreparedActorMove(ProtocolCollisionSolver.ResolvedMove move, AxisDepths ordinaryDepths) { }


    public record PreparedOrdinaryMove(Box originalActor, Vec3 requested, SweptMovement.MoveResult result,
                                       List<Box> subBoxes, AxisDepths depths) { }





    public static Optional<PreparedOrdinaryMove> solvePreparedOrdinary(int protocol, Vec3 requested,
            Box physicalActor, List<Box> shapes, List<Box> subBoxes, boolean suppressOverlapResolution) {
        if (!supportsPreparedOrdinary(protocol) || !finite(requested) || !valid(physicalActor)
                || !valid(shapes) || !valid(subBoxes)) return Optional.empty();
        Box actor = physicalActor;
        var subsidiary = new ArrayList<>(subBoxes);
        Vec3 total = new Vec3(0F, 0F, 0F);
        float[] depths = new float[3];
        Vec3[] segments = segments(requested);
        for (int axis = 0; axis < segments.length; axis++) {
            Vec3 movement = segments[axis];
            float depth = 0F;
            for (int index = shapes.size() - 1; index >= 0; index--) {
                var clip = clipPrepared(protocol, shapes.get(index), actor, movement, suppressOverlapResolution);
                if (clip.isEmpty()) return Optional.empty();
                var result = clip.get();
                movement = result.movement();
                if (depth < result.depth()) depth = result.depth();
            }
            actor = actor.offset(movement);
            if (!valid(actor)) return Optional.empty();
            for (int index = 0; index < subsidiary.size(); index++) {
                Box moved = subsidiary.get(index).offset(movement);
                if (!valid(moved)) return Optional.empty();
                subsidiary.set(index, moved);
            }
            total = total.add(movement);
            if (!finite(total)) return Optional.empty();
            depths[axis] = depth;
        }

        float aggregate = (depths[0] + depths[1]) + depths[2];
        if (!Float.isFinite(aggregate)) return Optional.empty();
        return Optional.of(new PreparedOrdinaryMove(physicalActor, requested.clone(),
                new SweptMovement.MoveResult(total, aggregate, actor), List.copyOf(subsidiary),
                new AxisDepths(depths[1], depths[0], depths[2])));
    }

    public record OverlapState(boolean latched, boolean previousLarge) { }


    public static Optional<OverlapState> updatePreparedOverlapState(int protocol, AxisDepths depths,
            Boolean latched, Boolean previousLarge) {
        if (!(supports(protocol) && protocol >= 440 || supportsPreparedOrdinary(protocol)
                || HistoricalPlayerCollisionSolver.usesAxisDepthState(protocol))
                || depths == null || latched == null || previousLarge == null
                || !Float.isFinite(depths.x) || !Float.isFinite(depths.y) || !Float.isFinite(depths.z)
                || depths.x < 0 || depths.y < 0 || depths.z < 0) return Optional.empty();
        float squared = depths.squaredLength();
        if (!Float.isFinite(squared)) return Optional.empty();
        boolean large = isLargeOverlap(protocol, squared);
        return Optional.of(new OverlapState(large && (latched || previousLarge), large));
    }


    public static boolean isLargeOverlap(int protocol, float squared) {
        return switch (protocol) {
            case 407, 408, 419, 422 -> (double) squared >= 1e-11;
            default -> squared >= Float.intBitsToFloat(0x2b8cbccc);
        };
    }


    public static Optional<SweptMovement.MoveResult> solvePrepared(int protocol, Vec3 movement,
            Box actor, List<Box> shapes, boolean yxz, Boolean suppressOverlapResolution) {
        if (!supports(protocol) || suppressOverlapResolution == null || !finite(movement) || !valid(actor) || !valid(shapes))
            return Optional.empty();
        Vec3 bounded = LegacyCollisionSolver.bounded(movement);
        return sweep(yxz ? segments(bounded) : new Vec3[]{bounded}, actor, shapes,
                suppressOverlapResolution, true, false, contactEpsilon(protocol));
    }


    public static Optional<ProtocolCollisionSolver.ResolvedMove> solvePrepared(
            int protocol, Vec3 movement, Box actor, List<Box> ordinaryShapes,
            float step, boolean canStep, Boolean suppressOverlapResolution,
            Function<Box, List<Box>> stepShapeQuery, Predicate<Box> hasTerminalCollision) {
        return solvePreparedDetailed(protocol, movement, actor, ordinaryShapes, step, canStep,
                suppressOverlapResolution, stepShapeQuery, hasTerminalCollision).map(PreparedActorMove::move);
    }


    public static Optional<PreparedActorMove> solvePreparedDetailed(
            int protocol, Vec3 movement, Box actor, List<Box> ordinaryShapes,
            float step, boolean canStep, Boolean suppressOverlapResolution,
            Function<Box, List<Box>> stepShapeQuery, Predicate<Box> hasTerminalCollision) {
        if (!supports(protocol) || suppressOverlapResolution == null || !finite(movement)
                || !valid(actor) || !valid(ordinaryShapes) || !Float.isFinite(step) || step < 0)
            return Optional.empty();
        return solvePreparedGeometry(protocol, LegacyCollisionSolver.bounded(movement), actor, ordinaryShapes,
                step, canStep, suppressOverlapResolution, stepShapeQuery, hasTerminalCollision);
    }


    public static Optional<PreparedActorMove> solvePreparedGeometry(
            int protocol, Vec3 movement, Box actor, List<Box> ordinaryShapes,
            float step, boolean canStep, Boolean suppressOverlapResolution,
            Function<Box, List<Box>> stepShapeQuery, Predicate<Box> hasTerminalCollision) {
        if (!supportsPreparedGeometry(protocol) || suppressOverlapResolution == null || !finite(movement)
                || !valid(actor) || !valid(ordinaryShapes) || !Float.isFinite(step) || step < 0)
            return Optional.empty();
        float[] depths = new float[3];
        return resolved(movement, actor, ordinaryShapes, step,
                canStep, suppressOverlapResolution, false, stepShapeQuery, hasTerminalCollision,
                contactEpsilon(protocol), depths).map(move -> new PreparedActorMove(move,
                        new AxisDepths(depths[1], depths[0], depths[2])));
    }






    public static Optional<ProtocolCollisionSolver.ResolvedMove> stepPrepared(
            int protocol, Vec3 requested, Box originalActor, SweptMovement.MoveResult ordinary,
            List<Box> stepShapes, float step, Boolean suppressOverlapResolution,
            Predicate<Box> hasTerminalCollision) {
        if (!supportsPreparedGeometry(protocol) && protocol != 630 || suppressOverlapResolution == null
                || !finite(requested) || !valid(originalActor) || ordinary == null
                || !finite(ordinary.movement) || !valid(ordinary.aabb)
                || !Float.isFinite(ordinary.overlapDepth) || ordinary.overlapDepth < 0
                || !valid(stepShapes) || !Float.isFinite(step) || step < 0 || hasTerminalCollision == null)
            return Optional.empty();
        return stepCandidate(requested, originalActor, ordinary, stepShapes, step,
                suppressOverlapResolution, false, hasTerminalCollision, contactEpsilon(protocol));
    }

    public record PreparedStepMove(ProtocolCollisionSolver.ResolvedMove move, List<Box> subBoxes) { }







    public static Optional<PreparedStepMove> stepPrepared(int protocol, PreparedOrdinaryMove ordinary,
            List<Box> stepShapes, float step, boolean suppressOverlapResolution,
            Predicate<Box> hasTerminalCollision) {
        if (!supportsPreparedOrdinary(protocol) || ordinary == null
                || !finite(ordinary.requested()) || !valid(ordinary.originalActor())
                || ordinary.result() == null || !finite(ordinary.result().movement)
                || !valid(ordinary.result().aabb) || !Float.isFinite(ordinary.result().overlapDepth)
                || ordinary.result().overlapDepth < 0 || !valid(ordinary.subBoxes())
                || !valid(stepShapes) || !Float.isFinite(step) || step < 0 || hasTerminalCollision == null)
            return Optional.empty();
        return stepCandidate(ordinary.requested(), ordinary.originalActor(), ordinary.result(),
                stepShapes, step, suppressOverlapResolution, false, hasTerminalCollision,
                contactEpsilon(protocol), ordinary.subBoxes());
    }





    static Optional<ProtocolCollisionSolver.ResolvedMove> solveWithoutOverlaps(
            int protocol, Vec3 movement, Box actor, List<Box> shapes, float step, boolean canStep,
            Function<Box, List<Box>> stepShapeQuery, Predicate<Box> hasTerminalCollision) {
        if (!finite(movement) || !valid(actor) || !valid(shapes) || !Float.isFinite(step) || step < 0)
            return Optional.empty();
        return resolved(movement, actor, shapes, step, canStep, true, true,
                stepShapeQuery, hasTerminalCollision, contactEpsilon(protocol), null);
    }

    static Optional<SweptMovement.MoveResult> solveWithoutOverlaps(
            int protocol, Vec3 movement, Box actor, List<Box> shapes, boolean yxz) {
        if (!finite(movement) || !valid(actor) || !valid(shapes)) return Optional.empty();
        return sweep(yxz ? segments(movement) : new Vec3[]{movement}, actor, shapes,
                true, true, true, contactEpsilon(protocol));
    }

    private static Optional<ProtocolCollisionSolver.ResolvedMove> resolved(
            Vec3 input, Box actor, List<Box> shapes, float step, boolean canStep,
            boolean suppress, boolean rejectOverlaps,
            Function<Box, List<Box>> stepShapeQuery, Predicate<Box> hasTerminalCollision,
            float epsilon, float[] ordinaryDepths) {
        var ordinaryAnswer = sweep(segments(input), actor, shapes, suppress, true, rejectOverlaps, epsilon, ordinaryDepths);
        if (ordinaryAnswer.isEmpty()) return Optional.empty();
        var ordinary = ordinaryAnswer.get();
        boolean horizontal = ordinary.movement.x != input.x || ordinary.movement.z != input.z;
        boolean downward = input.y < 0 && ordinary.movement.y != input.y;
        if (!(step > 0 && horizontal && (canStep || downward)))
            return Optional.of(new ProtocolCollisionSolver.ResolvedMove(ordinary, ordinary.overlapDepth));
        Box query = actor.stretch(input);


        if (rejectOverlaps) query = query.stretch(0, step, 0);
        if (!valid(query) || stepShapeQuery == null || hasTerminalCollision == null) return Optional.empty();
        List<Box> stepShapes = stepShapeQuery.apply(query);
        if (!valid(stepShapes)) return Optional.empty();
        return stepCandidate(input, actor, ordinary, stepShapes, step, suppress,
                rejectOverlaps, hasTerminalCollision, epsilon);
    }

    private static Optional<ProtocolCollisionSolver.ResolvedMove> stepCandidate(
            Vec3 input, Box actor, SweptMovement.MoveResult ordinary, List<Box> stepShapes,
            float step, boolean suppress, boolean rejectOverlaps,
            Predicate<Box> hasTerminalCollision, float epsilon) {
        return stepCandidate(input, actor, ordinary, stepShapes, step, suppress, rejectOverlaps,
                hasTerminalCollision, epsilon, List.of()).map(PreparedStepMove::move);
    }

    private static Optional<PreparedStepMove> stepCandidate(
            Vec3 input, Box actor, SweptMovement.MoveResult ordinary, List<Box> stepShapes,
            float step, boolean suppress, boolean rejectOverlaps,
            Predicate<Box> hasTerminalCollision, float epsilon, List<Box> ordinarySubBoxes) {
        var up = sweep(new Vec3[]{new Vec3(0, step, 0)}, actor, stepShapes, suppress, false, rejectOverlaps, epsilon);
        if (up.isEmpty()) return Optional.empty();
        var x = sweep(new Vec3[]{new Vec3(input.x, 0, 0)}, up.get().aabb, stepShapes, suppress, false, rejectOverlaps, epsilon);
        if (x.isEmpty()) return Optional.empty();
        var z = sweep(new Vec3[]{new Vec3(0, 0, input.z)}, x.get().aabb, stepShapes, suppress, false, rejectOverlaps, epsilon);
        if (z.isEmpty()) return Optional.empty();
        Vec3 ascent = up.get().movement;
        var down = sweep(new Vec3[]{new Vec3(-ascent.x, -ascent.y, -ascent.z)},
                z.get().aabb, stepShapes, suppress, false, rejectOverlaps, epsilon);
        if (down.isEmpty()) return Optional.empty();
        Vec3 descent = down.get().movement, alongX = x.get().movement, alongZ = z.get().movement;
        Vec3 candidate = new Vec3((alongX.x + (ascent.x + descent.x)) + alongZ.x,
                (alongX.y + (ascent.y + descent.y)) + alongZ.y,
                (alongX.z + (ascent.z + descent.z)) + alongZ.z);
        if (!finite(candidate) || !valid(down.get().aabb)) return Optional.empty();
        if (hasTerminalCollision.test(down.get().aabb)
                || ordinary.movement.z * ordinary.movement.z + ordinary.movement.x * ordinary.movement.x
                >= candidate.z * candidate.z + candidate.x * candidate.x)
            return Optional.of(new PreparedStepMove(new ProtocolCollisionSolver.ResolvedMove(
                    ordinary, ordinary.overlapDepth), List.copyOf(ordinarySubBoxes)));
        var subsidiary = new ArrayList<>(ordinarySubBoxes);
        for (Vec3 segment : new Vec3[]{ascent, alongX, alongZ, descent}) {
            for (int index = 0; index < subsidiary.size(); index++) {
                Box moved = subsidiary.get(index).offset(segment);
                if (!valid(moved)) return Optional.empty();
                subsidiary.set(index, moved);
            }
        }
        return Optional.of(new PreparedStepMove(new ProtocolCollisionSolver.ResolvedMove(
                new SweptMovement.MoveResult(candidate, ordinary.overlapDepth, down.get().aabb),
                ordinary.overlapDepth, new LegacyCollisionSolver.StepTrace(true, ascent.y, ascent.y + descent.y)), List.copyOf(subsidiary)));
    }

    private static Optional<SweptMovement.MoveResult> sweep(Vec3[] segments, Box actor,
            List<Box> shapes, boolean suppress, boolean reverse, boolean rejectOverlaps, float epsilon) {
        return sweep(segments, actor, shapes, suppress, reverse, rejectOverlaps, epsilon, null);
    }

    private static Optional<SweptMovement.MoveResult> sweep(Vec3[] segments, Box actor,
            List<Box> shapes, boolean suppress, boolean reverse, boolean rejectOverlaps, float epsilon,
            float[] segmentDepths) {
        if (!valid(actor) || !valid(shapes)) return Optional.empty();
        Vec3 total = Vec3.ZERO.clone();
        float depth = 0;
        for (int segmentIndex = 0; segmentIndex < segments.length; segmentIndex++) {
            Vec3 input = segments[segmentIndex];
            Vec3 movement = input.clone();
            float segmentDepth = 0;
            for (int index = 0; index < shapes.size(); index++) {
                Box shape = shapes.get(reverse ? shapes.size() - 1 - index : index);

                if (shape == null || !(shape.minX < shape.maxX && shape.minY < shape.maxY
                        && shape.minZ < shape.maxZ)) return Optional.empty();
                var clipped = LegacyCollisionSolver.clip(shape, actor, movement, suppress, epsilon);
                if (rejectOverlaps && clipped.depth() > 0) return Optional.empty();
                movement = clipped.movement();
                if (segmentDepth < clipped.depth()) segmentDepth = clipped.depth();
            }
            total.x += movement.x; total.y += movement.y; total.z += movement.z;
            actor = actor.offset(movement);
            depth += segmentDepth;
            if (segmentDepths != null) segmentDepths[segmentIndex] = segmentDepth;
            if (!finite(total) || !Float.isFinite(depth) || !valid(actor)) return Optional.empty();
        }
        return Optional.of(new SweptMovement.MoveResult(total, depth, actor));
    }

    private static boolean valid(Box box) {
        return box != null && box.isValid() && Float.isFinite(box.minX) && Float.isFinite(box.minY)
                && Float.isFinite(box.minZ) && Float.isFinite(box.maxX)
                && Float.isFinite(box.maxY) && Float.isFinite(box.maxZ);
    }

    private static boolean valid(List<Box> shapes) {
        if (shapes == null) return false;
        for (Box shape : shapes) if (!valid(shape)) return false;
        return true;
    }

    private static float contactEpsilon(int protocol) {
        return protocol >= 407 ? 1.0E-6F : 0.0F;
    }

    private static Vec3[] segments(Vec3 input) {
        return new Vec3[]{new Vec3(0, input.y, 0), new Vec3(input.x, 0, 0), new Vec3(0, 0, input.z)};
    }

    private static boolean finite(Vec3 input) {
        return input != null && Float.isFinite(input.x) && Float.isFinite(input.y) && Float.isFinite(input.z);
    }
}
