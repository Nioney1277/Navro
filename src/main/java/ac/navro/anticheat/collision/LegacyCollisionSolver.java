package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

public final class LegacyCollisionSolver {
    private LegacyCollisionSolver() { }

    public static boolean supports(int protocol) {
        return protocol == 282 || protocol == 291;
    }


    public record StepTrace(boolean accepted, float actualUpY, float stepOffsetIncrement) {
        public StepTrace(boolean accepted, float actualUpY) {
            this(accepted, actualUpY, actualUpY);
        }
        public static final StepTrace NONE = new StepTrace(false, 0.0F);
    }

    public record ResolvedMove(SweptMovement.MoveResult result, float ordinaryOverlapDepth,
                               StepTrace stepTrace, HistoricalActorCollisionSolver.AxisDepths ordinaryDepths) {
        public ResolvedMove(SweptMovement.MoveResult result, float ordinaryOverlapDepth, StepTrace stepTrace) {
            this(result, ordinaryOverlapDepth, stepTrace, null);
        }
        public ResolvedMove(SweptMovement.MoveResult result, float ordinaryOverlapDepth) {
            this(result, ordinaryOverlapDepth, StepTrace.NONE);
        }
    }

    public static SweptMovement.MoveResult solve(Vec3 movement, Box actor, List<Box> shapes,
                                                 Vec3 unusedDepenetration, boolean yxz) {
        Vec3 input = bounded(movement);
        return sweep(yxz ? segments(input) : new Vec3[]{input}, actor, shapes, false);
    }

    public static ResolvedMove solveResolvedDetailed(Vec3 movement, Box actor, List<Box> shapes,
                                                     Vec3 unusedDepenetration, float step,
                                                     boolean canStep) {
        return solveResolvedDetailed(movement, actor, shapes, unusedDepenetration, step, canStep, false);
    }

    public static ResolvedMove solveResolvedDetailed(Vec3 movement, Box actor, List<Box> shapes,
                                                     Vec3 unusedDepenetration, float step,
                                                     boolean canStep, boolean suppressOverlapResolution) {
        return solveResolvedDetailed(movement, actor, shapes, unusedDepenetration, step, canStep,
                suppressOverlapResolution, query -> shapes,
                box -> shapes.stream().anyMatch(box::intersects));
    }

    public static ResolvedMove solveResolvedDetailed(Vec3 movement, Box actor, List<Box> shapes,
                                                     Vec3 unusedDepenetration, float step,
                                                     boolean canStep, boolean suppressOverlapResolution,
                                                     Function<Box, List<Box>> stepShapeQuery,
                                                     Predicate<Box> hasTerminalCollision) {
        return solveResolvedDetailed(movement, actor, shapes, unusedDepenetration, step, canStep,
                suppressOverlapResolution, stepShapeQuery, hasTerminalCollision, false);
    }

    public static ResolvedMove solveResolvedDetailed(Vec3 movement, Box actor, List<Box> shapes,
            Vec3 unusedDepenetration, float step, boolean canStep, boolean suppressOverlapResolution,
            Function<Box, List<Box>> stepShapeQuery, Predicate<Box> hasTerminalCollision,
            boolean reverseOrdinary) {
        Vec3 input = bounded(movement);
        SweptMovement.MoveResult ordinary = sweep(segments(input), actor, shapes,
                suppressOverlapResolution, reverseOrdinary);
        boolean horizontal = ordinary.movement.x != input.x || ordinary.movement.z != input.z;
        boolean downward = input.y < 0.0F && ordinary.movement.y != input.y;
        if (!(step > 0.0F && horizontal && (canStep || downward))) {
            return new ResolvedMove(ordinary, ordinary.overlapDepth);
        }
        List<Box> stepShapes = stepShapeQuery.apply(actor.stretch(input));
        SweptMovement.MoveResult up = sweep(new Vec3[]{new Vec3(0.0F, step, 0.0F)},
                actor, stepShapes, suppressOverlapResolution);
        SweptMovement.MoveResult x = sweep(new Vec3[]{new Vec3(input.x, 0.0F, 0.0F)},
                up.aabb, stepShapes, suppressOverlapResolution);
        SweptMovement.MoveResult z = sweep(new Vec3[]{new Vec3(0.0F, 0.0F, input.z)},
                x.aabb, stepShapes, suppressOverlapResolution);
        SweptMovement.MoveResult down = sweep(new Vec3[]{new Vec3(-up.movement.x,
                -up.movement.y, -up.movement.z)}, z.aabb, stepShapes, suppressOverlapResolution);
        Vec3 candidate = new Vec3(
                ((up.movement.x + down.movement.x) + x.movement.x) + z.movement.x,
                ((up.movement.y + down.movement.y) + x.movement.y) + z.movement.y,
                ((up.movement.z + down.movement.z) + x.movement.z) + z.movement.z);
        if (hasTerminalCollision.test(down.aabb)
                || ordinary.movement.z * ordinary.movement.z + ordinary.movement.x * ordinary.movement.x
                >= candidate.z * candidate.z + candidate.x * candidate.x) {
            return new ResolvedMove(ordinary, ordinary.overlapDepth);
        }
        return new ResolvedMove(new SweptMovement.MoveResult(candidate, ordinary.overlapDepth, down.aabb),
                ordinary.overlapDepth, new StepTrace(true, up.movement.y, up.movement.y + down.movement.y));
    }

    public static SweptMovement.MoveResult solveResolved(Vec3 movement, Box actor, List<Box> shapes,
                                                         Vec3 unusedDepenetration, float step,
                                                         boolean canStep) {
        return solveResolvedDetailed(movement, actor, shapes, unusedDepenetration, step, canStep).result();
    }

    public static SweptMovement.MoveResult sweep(Vec3[] segments, Box actor, List<Box> shapes,
                                                 boolean suppressOverlapResolution) {
        return sweep(segments, actor, shapes, suppressOverlapResolution, false);
    }

    public static SweptMovement.MoveResult sweep(Vec3[] segments, Box actor, List<Box> shapes,
            boolean suppressOverlapResolution, boolean reverse) {
        Vec3 total = new Vec3(0.0F, 0.0F, 0.0F);
        float depth = 0.0F;
        for (Vec3 input : segments) {
            Vec3 movement = input.clone();
            float segmentDepth = 0.0F;
            for (int index = 0; index < shapes.size(); index++) {
                Box shape = shapes.get(reverse ? shapes.size() - 1 - index : index);
                Clip result = clip(shape, actor, movement, suppressOverlapResolution);
                movement = result.movement;
                if (segmentDepth < result.depth) segmentDepth = result.depth;
            }
            total.x += movement.x;
            total.y += movement.y;
            total.z += movement.z;
            actor = actor.offset(movement);
            depth += segmentDepth;
        }
        return new SweptMovement.MoveResult(total, depth, actor);
    }

    static Clip clip(Box stationary, Box actor, Vec3 input, boolean suppressOverlapResolution) {
        return clip(stationary, actor, input, suppressOverlapResolution, 0.0F);
    }

    static Clip clip(Box stationary, Box actor, Vec3 input, boolean suppressOverlapResolution,
                     float contactEpsilon) {
        Vec3 result = input.clone();
        Distance x = distance(stationary.minX, stationary.maxX, actor.minX, actor.maxX, contactEpsilon);
        Distance y = distance(stationary.minY, stationary.maxY, actor.minY, actor.maxY, contactEpsilon);
        Distance z = distance(stationary.minZ, stationary.maxZ, actor.minZ, actor.maxZ, contactEpsilon);
        int separated = (x.overlap ? 0 : 1) + (y.overlap ? 0 : 1) + (z.overlap ? 0 : 1);
        if (separated > 1) return new Clip(result, 0.0F);
        if (separated == 1) {
            int axis = !x.overlap ? 0 : !y.overlap ? 1 : 2;
            Distance d = axis == 0 ? x : axis == 1 ? y : z;
            if (d.distance - component(input, axis) * d.direction > 0.0F) {
                set(result, axis, d.distance * d.direction);
            }
            return new Clip(result, 0.0F);
        }
        int axis = 0;
        Distance d = x;
        if (y.distance < d.distance) { axis = 1; d = y; }
        if (z.distance < d.distance) { axis = 2; d = z; }
        if (!suppressOverlapResolution) set(result, axis, d.distance * d.direction);
        return new Clip(result, d.distance);
    }

    private static Distance distance(float min, float max, float otherMin, float otherMax, float epsilon) {
        float negative = otherMax - min;
        if (epsilon > 0 && Math.abs(negative) <= epsilon) negative = 0;
        if (!(negative > 0.0F)) return new Distance(negative, -1.0F, false);
        float positive = max - otherMin;
        if (epsilon > 0 && Math.abs(positive) <= epsilon) positive = 0;
        if (!(positive > 0.0F)) return new Distance(positive, 1.0F, false);
        return negative < positive ? new Distance(negative, -1.0F, true)
                : new Distance(positive, 1.0F, true);
    }

    public static Vec3 bounded(Vec3 input) {
        return Math.abs(input.x) > 500.0F || Math.abs(input.y) > 500.0F || Math.abs(input.z) > 500.0F
                ? new Vec3(0.0F, 0.0F, 0.0F) : input.clone();
    }

    private static Vec3[] segments(Vec3 input) {
        return new Vec3[]{new Vec3(0.0F, input.y, 0.0F), new Vec3(input.x, 0.0F, 0.0F),
                new Vec3(0.0F, 0.0F, input.z)};
    }

    private static float component(Vec3 vector, int axis) {
        return axis == 0 ? vector.x : axis == 1 ? vector.y : vector.z;
    }

    private static void set(Vec3 vector, int axis, float value) {
        if (axis == 0) vector.x = value;
        else if (axis == 1) vector.y = value;
        else vector.z = value;
    }

    private record Distance(float distance, float direction, boolean overlap) { }
    public record Clip(Vec3 movement, float depth) { }
}
