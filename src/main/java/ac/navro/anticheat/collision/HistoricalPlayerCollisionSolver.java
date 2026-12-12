package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;


public final class HistoricalPlayerCollisionSolver {
    private HistoricalPlayerCollisionSolver() { }

    public static boolean supports(int protocol) {
        return protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361
                || usesAxisDepthState(protocol) || protocol == 388 || protocol == 389 || protocol == 390;
    }


    public static boolean usesActorCollisionGeometry(int protocol) {
        return protocol == 388 || protocol == 389 || protocol == 390 || usesAxisDepthState(protocol);
    }


    public static boolean usesAxisDepthState(int protocol) {
        return switch (protocol) {
            case 407, 408, 419, 422, 428, 431, 440, 448, 465, 471, 475, 486, 503, 527, 534, 544, 545, 554, 557,
                    560, 567, 568, 575, 582, 589 -> true;
            default -> false;
        };
    }


    public static boolean usesClosestSpaceFlag(int protocol) {
        return switch (protocol) {
            case 560, 567, 568, 575, 582, 589 -> true;
            default -> false;
        };
    }


    public static boolean bypassesCollisions(int protocol, Boolean collisionEnabled) {
        return (protocol == 354 || protocol == 361
                || usesActorCollisionGeometry(protocol)) && Boolean.FALSE.equals(collisionEnabled);
    }

    public static SweptMovement.MoveResult moveWithoutCollisions(Vec3 input, Box actor) {
        Vec3 movement = LegacyCollisionSolver.bounded(input);
        return new SweptMovement.MoveResult(movement, 0F, actor.offset(movement));
    }


    public static boolean suppressesOverlaps(HistoricalCollisionState state, boolean proxyOneWay) {
        var value = state.suppression();
        return value == HistoricalCollisionState.Value.UNKNOWN ? proxyOneWay
                : value == HistoricalCollisionState.Value.TRUE;
    }

    public static boolean suppressesOverlaps(int protocol, HistoricalCollisionState state, boolean proxyOneWay) {
        var value = state.suppression(protocol);
        return value == HistoricalCollisionState.Value.UNKNOWN ? proxyOneWay
                : value == HistoricalCollisionState.Value.TRUE;
    }

    public static SweptMovement.MoveResult solve(int protocol, Vec3 movement, Box actor,
            List<Box> shapes, boolean yxz) {
        if (usesAxisDepthState(protocol))
            return HistoricalActorCollisionSolver.solvePrepared(protocol, movement, actor, shapes, yxz, false)
                    .orElseThrow(() -> new IllegalArgumentException("Invalid historical actor geometry"));
        Vec3 input = LegacyCollisionSolver.bounded(movement);
        Vec3[] segments = yxz ? new Vec3[]{new Vec3(0, input.y, 0),
                new Vec3(input.x, 0, 0), new Vec3(0, 0, input.z)} : new Vec3[]{input};
        return LegacyCollisionSolver.sweep(segments, actor, shapes, false, protocol == 388 || protocol == 389 || protocol == 390);
    }

    public static LegacyCollisionSolver.ResolvedMove solveResolved(int protocol, Vec3 movement, Box actor,
            List<Box> shapes, float step, boolean canStep, boolean suppressOverlapResolution,
            Function<Box, List<Box>> stepShapes, Predicate<Box> terminalCollision) {
        if (usesAxisDepthState(protocol)) {
            var detailed = HistoricalActorCollisionSolver.solvePreparedDetailed(protocol, movement, actor,
                    shapes, step, canStep, suppressOverlapResolution, stepShapes, terminalCollision)
                    .orElseThrow(() -> new IllegalArgumentException("Invalid historical actor geometry"));
            var move = detailed.move();
            return new LegacyCollisionSolver.ResolvedMove(move.result(), move.ordinaryOverlapDepth(),
                    move.historicalStepTrace() == null ? LegacyCollisionSolver.StepTrace.NONE
                            : move.historicalStepTrace(), detailed.ordinaryDepths());
        }
        return LegacyCollisionSolver.solveResolvedDetailed(movement, actor, shapes, Vec3.ZERO,
                step, canStep, suppressOverlapResolution, stepShapes, terminalCollision, protocol == 388 || protocol == 389 || protocol == 390);
    }
}
