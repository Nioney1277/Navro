package ac.navro.anticheat.collision;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.List;

public final class ProtocolCollisionSolver {
    private ProtocolCollisionSolver() {}


    public record PreparedClip(Vec3 movement, Vec3 depenetratedMovement,
                               float overlapDepth, ac.navro.anticheat.util.math.Direction.Axis axis) { }










    public static java.util.Optional<Vec3> configurePreparedDepenetration(
            int protocol, PreparedCollisionProfile.Abi abi, long flags,
            boolean nearbyShapesPresent, Vec3 storedDepths, Vec3 temporaryDepths) {
        return configurePreparedDepenetration(protocol, abi, flags, nearbyShapesPresent,
                storedDepths, temporaryDepths, 0x15);
    }


    public static java.util.Optional<Vec3> configurePreparedDepenetration(
            int protocol, PreparedCollisionProfile.Abi abi, long flags,
            boolean nearbyShapesPresent, Vec3 storedDepths, Vec3 temporaryDepths, int suppressionMask) {
        var profile = PreparedCollisionProfile.StateProfile.forClient(protocol, abi);
        if (profile.isEmpty()
                || profile.get().mergesStoredDepths() && !finitePrepared(storedDepths)
                || temporaryDepths != null && !finitePrepared(temporaryDepths))
            return java.util.Optional.empty();
        long mask = protocol == 898 ? 0x15L : suppressionMask & 0x1fL;
        float base = (flags & 8L) != 0 || !nearbyShapesPresent && (flags & mask) == 0 ? 1F : 0F;
        var budget = new Vec3(base, base, base);
        if (profile.get().mergesStoredDepths()) {
            budget.x = Math.max(budget.x, storedDepths.x);
            budget.y = Math.max(budget.y, storedDepths.y);
            budget.z = Math.max(budget.z, storedDepths.z);
        }
        if (temporaryDepths != null) {
            budget.x = Math.max(budget.x, temporaryDepths.x);
            budget.y = Math.max(budget.y, temporaryDepths.y);
            budget.z = Math.max(budget.z, temporaryDepths.z);
        }
        return java.util.Optional.of(budget);
    }








    public static java.util.Optional<Boolean> shouldRequestPreparedSweptStep(
            int protocol, PreparedCollisionProfile.Abi abi, Vec3 requested, Vec3 ordinary,
            float step, boolean onGroundPresent, boolean abilityAllowsStep) {
        if (!supportsPreparedState(protocol, abi)
                || !finitePrepared(requested) || !finitePrepared(ordinary) || !Float.isFinite(step))
            return java.util.Optional.empty();
        boolean horizontal = requested.x != ordinary.x || requested.z != ordinary.z;
        boolean downward = requested.y != ordinary.y && requested.y < 0F;
        return java.util.Optional.of(horizontal && step > 0F
                && (onGroundPresent || abilityAllowsStep || downward));
    }


    public record PreparedDepenetrationUpdate(long flags, boolean temporaryDepthsPresent,
                                              boolean addMoveTowardsClosestSpace) { }








    public static java.util.Optional<PreparedDepenetrationUpdate> updatePreparedDepenetration(
            int protocol, PreparedCollisionProfile.Abi abi, long flags,
            boolean actorFlag, boolean ordinaryOverlapped) {
        return updatePreparedDepenetration(protocol, abi, flags, actorFlag, ordinaryOverlapped, 0x19);
    }


    public static java.util.Optional<PreparedDepenetrationUpdate> updatePreparedDepenetration(
            int protocol, PreparedCollisionProfile.Abi abi, long flags,
            boolean actorFlag, boolean ordinaryOverlapped, int recoveryMask) {
        if (!supportsPreparedState(protocol, abi))
            return java.util.Optional.empty();
        if (abi == PreparedCollisionProfile.Abi.ARMV7) flags &= 0xffffffffL;
        flags = actorFlag ? flags | 0x10L : flags & ~0x10L;
        if (ordinaryOverlapped) {
            flags |= (flags & 2L) != 0 ? 4L : 2L;
        } else {
            flags &= protocol == 898 ? 0x19L : recoveryMask & 0xffffffffL;
        }
        return java.util.Optional.of(new PreparedDepenetrationUpdate(
                flags, false, actorFlag && ordinaryOverlapped));
    }

    private static boolean supportsPreparedState(int protocol, PreparedCollisionProfile.Abi abi) {
        return PreparedCollisionProfile.StateProfile.forClient(protocol, abi).isPresent();
    }


    private static boolean supportsPreparedArm64Movement(int protocol, PreparedCollisionProfile.Abi abi) {
        return abi == PreparedCollisionProfile.Abi.ARM64 && switch (protocol) {
            case 924, 944, 975, 1001, 2168, 2169, 2193, 2225, 2259 -> true;
            default -> false;
        };
    }


    private static boolean supportsPreparedMovementCommit(int protocol, PreparedCollisionProfile.Abi abi) {
        return supportsPreparedArm64Movement(protocol, abi) || abi == PreparedCollisionProfile.Abi.ARMV7 && switch (protocol) {
            case 649, 662, 671, 685, 712, 729, 748, 766, 776, 786, 800, 818, 819, 827, 859, 898 -> true;
            default -> false;
        };
    }


    public record PreparedOrdinaryCommit(Box originalActor, Vec3 requested,
            SweptMovement.MoveResult result, List<Box> translatedSubBoxes, boolean ordinaryOverlapped) { }









    public static java.util.Optional<PreparedOrdinaryCommit> solvePreparedOrdinaryCommit(
            int protocol, PreparedCollisionProfile.Abi abi, Vec3 submitted, Box physicalActor,
            List<Box> shapes, List<Box> subBoxes, Vec3 budget) {
        var stateProfile = PreparedCollisionProfile.StateProfile.forClient(protocol, abi);
        if ((stateProfile.isEmpty() && !supportsPreparedMovementCommit(protocol, abi))
                || !preparedInputs(submitted, physicalActor, shapes, budget)
                || subBoxes == null) return java.util.Optional.empty();
        for (Box box : subBoxes) if (!finitePrepared(box) || !box.isValid())
            return java.util.Optional.empty();
        var profile = PreparedCollisionProfile.forClient(protocol, abi).orElseThrow();
        var ordinary = preparedSweep(submitted, physicalActor, shapes, budget, true, profile);
        if (!validPreparedResult(ordinary)
                || (protocol == 859 || supportsPreparedArm64Movement(protocol, abi) || stateProfile.map(PreparedCollisionProfile.StateProfile::checksOrdinaryBounds).orElse(false))
                        && !nativeTerminalHorizontalBounds(ordinary.aabb))
            return java.util.Optional.empty();
        var translated = new java.util.ArrayList<Box>(subBoxes.size());
        for (Box box : subBoxes) {
            var moved = box.offset(ordinary.movement);
            if (!finitePrepared(moved) || !moved.isValid()) return java.util.Optional.empty();
            translated.add(moved);
        }
        return java.util.Optional.of(new PreparedOrdinaryCommit(physicalActor, submitted.clone(),
                ordinary, List.copyOf(translated), ordinary.overlapDepth >= 1e-6F));
    }

    public static java.util.Optional<PreparedClip> clipPreparedSwept(int protocol,
            PreparedCollisionProfile.Abi abi, Box stationary, Box moving, Vec3 velocity) {
        var profile = PreparedCollisionProfile.forClient(protocol, abi);
        if (profile.isEmpty() || !finitePrepared(stationary) || !stationary.isValid()
                || !finitePrepared(moving) || !moving.isValid() || !finitePrepared(velocity))
            return java.util.Optional.empty();
        var result = SweptMovement.clipCollide(stationary, moving, velocity, profile.get().overlap());
        if (!finitePrepared(result.movement) || !finitePrepared(result.depenetratedMovement)
                || !Float.isFinite(result.overlapDepth)) return java.util.Optional.empty();
        boolean defaultAxis = supportsPreparedArm64Movement(protocol, abi) || abi == PreparedCollisionProfile.Abi.ARMV7 && switch (protocol) {
            case 630, 649, 662, 671, 685, 712, 729, 748, 766, 776, 786, 800, 818, 819, 827, 859, 898 -> true;
            default -> false;
        };
        var axis = defaultAxis && result.overlapDepth == 0F
                ? ac.navro.anticheat.util.math.Direction.Axis.X : result.axis;
        return java.util.Optional.of(new PreparedClip(result.movement, result.depenetratedMovement,
                result.overlapDepth, axis));
    }






    public static java.util.Optional<SweptMovement.MoveResult> solvePreparedSwept(
            int protocol, PreparedCollisionProfile.Abi abi, Vec3 movement, Box actor,
            List<Box> shapes, Vec3 budget, boolean yxz) {
        var profile = PreparedCollisionProfile.forClient(protocol, abi);
        if (profile.isEmpty() || !preparedInputs(movement, actor, shapes, budget))
            return java.util.Optional.empty();
        var result = preparedSweep(movement, actor, shapes, budget, yxz, profile.get());
        return validPreparedResult(result) ? java.util.Optional.of(result) : java.util.Optional.empty();
    }






    public static java.util.Optional<ResolvedMove> solvePreparedSweptStep(
            int protocol, PreparedCollisionProfile.Abi abi, Vec3 movement, Box actor,
            List<Box> shapes, Vec3 budget, float step, boolean autoStepRequested) {
        var profile = PreparedCollisionProfile.forClient(protocol, abi);
        if (profile.isEmpty() || profile.get().arithmetic() == null || !preparedInputs(movement, actor, shapes, budget)
                || !Float.isFinite(step) || step < 0) return java.util.Optional.empty();
        var ordinary = preparedSweep(movement, actor, shapes, budget, true, profile.get());
        if (!validPreparedResult(ordinary)) return java.util.Optional.empty();
        var retained = new ResolvedMove(ordinary, ordinary.overlapDepth);
        if (!autoStepRequested || step == 0) return java.util.Optional.of(retained);
        return stepPreparedSwept(protocol, abi, movement, actor, ordinary, shapes, budget, step,
                box -> hasCollision(box, shapes));
    }






    public static java.util.Optional<ResolvedMove> stepPreparedSwept(
            int protocol, PreparedCollisionProfile.Abi abi, Vec3 requested, Box physicalActor,
            SweptMovement.MoveResult ordinary, List<Box> stepShapes, Vec3 budget, float step,
            java.util.function.Predicate<Box> hasTerminalCollision) {
        var profile = PreparedCollisionProfile.forClient(protocol, abi);
        if (profile.isEmpty() || profile.get().arithmetic() == null
                || !preparedInputs(requested, physicalActor, stepShapes, budget)
                || ordinary == null || !validPreparedResult(ordinary) || ordinary.overlapDepth < 0
                || !Float.isFinite(step) || step < 0 || hasTerminalCollision == null)
            return java.util.Optional.empty();
        var retained = new ResolvedMove(ordinary, ordinary.overlapDepth);
        List<Box> filtered = new java.util.ArrayList<>();
        for (Box shape : stepShapes) if (shape.minY < physicalActor.maxY) filtered.add(shape);
        var up = SweptMovement.computeMoveWithDepenetration(new Vec3[]{new Vec3(0, step, 0),
                        new Vec3(requested.x, 0, 0), new Vec3(0, 0, requested.z)},
                physicalActor, filtered, budget, false, profile.get().overlap());
        if (!validPreparedResult(up)) return java.util.Optional.empty();
        var down = preparedSweep(new Vec3(0, -up.movement.y, 0), up.aabb, filtered,
                budget, false, profile.get());
        if (!validPreparedResult(down)) return java.util.Optional.empty();
        Vec3 candidate = up.movement.add(down.movement);
        boolean terminalBounds = protocol == 859 || protocol == 860 || protocol == 898
                || supportsPreparedArm64Movement(protocol, abi);
        if (!finitePrepared(candidate) || terminalBounds && !nativeTerminalHorizontalBounds(down.aabb)
                || hasTerminalCollision.test(down.aabb)
                || !AutoStepCandidateMath.improves(ordinary.movement.x, ordinary.movement.z,
                        candidate.x, candidate.z, profile.get().arithmetic()))
            return java.util.Optional.of(retained);
        return java.util.Optional.of(new ResolvedMove(new SweptMovement.MoveResult(
                candidate, ordinary.overlapDepth, down.aabb), ordinary.overlapDepth));
    }


    public record PreparedStepCommit(ResolvedMove move, List<Box> translatedSubBoxes, boolean accepted) { }







    public static java.util.Optional<PreparedStepCommit> stepPreparedSweptCommit(
            int protocol, PreparedCollisionProfile.Abi abi, PreparedOrdinaryCommit ordinary,
            List<Box> stepShapes, Vec3 budget, float step,
            java.util.function.Predicate<Box> hasTerminalCollision) {
        if (!supportsPreparedMovementCommit(protocol, abi)
                || ordinary == null || ordinary.translatedSubBoxes() == null) return java.util.Optional.empty();
        for (Box box : ordinary.translatedSubBoxes())
            if (!finitePrepared(box) || !box.isValid()) return java.util.Optional.empty();
        var attempt = stepPreparedSwept(protocol, abi, ordinary.requested(), ordinary.originalActor(),
                ordinary.result(), stepShapes, budget, step, hasTerminalCollision);
        if (attempt.isEmpty()) return java.util.Optional.empty();
        var resolved = attempt.get();
        boolean accepted = resolved.result() != ordinary.result();
        if (!accepted) return java.util.Optional.of(new PreparedStepCommit(resolved,
                List.copyOf(ordinary.translatedSubBoxes()), false));
        Vec3 delta = resolved.result().movement.subtract(ordinary.result().movement);
        if (!finitePrepared(delta)) return java.util.Optional.empty();
        var translated = new java.util.ArrayList<Box>(ordinary.translatedSubBoxes().size());
        for (Box box : ordinary.translatedSubBoxes()) {
            Box moved = box.offset(delta);
            if (!finitePrepared(moved) || !moved.isValid()) return java.util.Optional.empty();
            translated.add(moved);
        }
        return java.util.Optional.of(new PreparedStepCommit(resolved, List.copyOf(translated), true));
    }


    public record PreparedAutoStepCommit(PreparedStepCommit components,
            boolean hasAutoStepped, boolean addHasAutoStepped) { }







    public static java.util.Optional<PreparedAutoStepCommit> stepPreparedSweptCommitWithTag(
            int protocol, PreparedCollisionProfile.Abi abi, PreparedOrdinaryCommit ordinary,
            List<Box> stepShapes, Vec3 budget, float step,
            java.util.function.Predicate<Box> hasTerminalCollision, boolean hadAutoStepped) {
        if (!supportsPreparedArm64Movement(protocol, abi)
                && (abi != PreparedCollisionProfile.Abi.ARMV7
                    || protocol != 818 && protocol != 819 && protocol != 827 && protocol != 859 && protocol != 898))
            return java.util.Optional.empty();
        return stepPreparedSweptCommit(protocol, abi, ordinary, stepShapes, budget, step,
                hasTerminalCollision).map(commit -> new PreparedAutoStepCommit(commit,
                        hadAutoStepped || commit.accepted(), !hadAutoStepped && commit.accepted()));
    }

    private static SweptMovement.MoveResult preparedSweep(Vec3 movement, Box actor,
            List<Box> shapes, Vec3 budget, boolean yxz, PreparedCollisionProfile profile) {
        Vec3[] segments = yxz ? new Vec3[]{new Vec3(0, movement.y, 0),
                new Vec3(movement.x, 0, 0), new Vec3(0, 0, movement.z)} : new Vec3[]{movement};
        return SweptMovement.computeMoveWithDepenetration(segments, actor, shapes,
                budget, false, profile.overlap());
    }

    private static boolean preparedInputs(Vec3 movement, Box actor, List<Box> shapes, Vec3 budget) {
        if (!finitePrepared(movement) || !finitePrepared(budget) || !finitePrepared(actor)
                || !actor.isValid() || shapes == null) return false;
        for (Box shape : shapes) if (!finitePrepared(shape) || !shape.isValid()) return false;
        return true;
    }

    private static boolean validPreparedResult(SweptMovement.MoveResult result) {
        return finitePrepared(result.movement) && Float.isFinite(result.overlapDepth)
                && finitePrepared(result.aabb) && result.aabb.isValid();
    }

    private static boolean finitePrepared(Vec3 value) {
        return value != null && Float.isFinite(value.x) && Float.isFinite(value.y) && Float.isFinite(value.z);
    }

    private static boolean finitePrepared(Box value) {
        return value != null && Float.isFinite(value.minX) && Float.isFinite(value.minY)
                && Float.isFinite(value.minZ) && Float.isFinite(value.maxX)
                && Float.isFinite(value.maxY) && Float.isFinite(value.maxZ);
    }

    private static boolean nativeTerminalHorizontalBounds(Box value) {
        return Math.abs(value.minX) <= 33554432F && Math.abs(value.maxX) <= 33554432F
                && Math.abs(value.minZ) <= 33554432F && Math.abs(value.maxZ) <= 33554432F;
    }

    public static SweptMovement.MoveResult solve(int protocol, Vec3 movement, Box actor,
                                                 List<Box> shapes, Vec3 maxDepenetration, boolean yxz) {
        if (HistoricalPlayerCollisionSolver.supports(protocol)) {
            return HistoricalPlayerCollisionSolver.solve(protocol, movement, actor, shapes, yxz);
        }
        if (HistoricalActorCollisionSolver.usesFiniteAxisLimit(protocol)) {
            Vec3 submitted = CollisionQuery.clamp(protocol, movement);
            if (HistoricalActorCollisionSolver.supports(protocol)) {
                var historical = HistoricalActorCollisionSolver.solveWithoutOverlaps(protocol, submitted, actor, shapes, yxz);
                if (historical.isPresent()) return historical.get();
            }
            return yxz ? SweptMovement.computeYXZMoveWithDepenetration(submitted, actor, shapes, maxDepenetration)
                    : SweptMovement.computeMoveWithDepenetration(new Vec3[]{submitted}, actor, shapes, maxDepenetration);
        }
        return LegacyCollisionSolver.supports(protocol) ? LegacyCollisionSolver.solve(movement, actor, shapes, maxDepenetration, yxz)
                : solve(movement, actor, shapes, maxDepenetration, yxz);
    }

    public static SweptMovement.MoveResult solveResolved(int protocol, Vec3 movement, Box actor,
                                                         List<Box> shapes, Vec3 maxDepenetration,
                                                         float step, boolean canStep) {
        return solveResolvedDetailed(protocol, movement, actor, shapes, maxDepenetration, step, canStep, false).result();
    }

    public static ResolvedMove solveResolvedDetailed(int protocol, Vec3 movement, Box actor,
                                                     List<Box> shapes, Vec3 maxDepenetration,
                                                     float step, boolean canStep, boolean resolveOverlaps) {
        if (HistoricalPlayerCollisionSolver.supports(protocol)) {
            return solveHistoricalPlayer(protocol, movement, actor, shapes, step, canStep, false,
                    query -> shapes, box -> hasCollision(box, shapes));
        }
        if (HistoricalActorCollisionSolver.supports(protocol)) {
            Vec3 submitted = CollisionQuery.clamp(protocol, movement);
            var historical = HistoricalActorCollisionSolver.solveWithoutOverlaps(protocol, submitted, actor,
                    shapes, step, canStep, box -> shapes, box -> hasCollision(box, shapes));
            if (historical.isPresent()) return historical.get();
        }
        if (!LegacyCollisionSolver.supports(protocol)) return solveResolvedWithInput(CollisionQuery.clamp(protocol, movement), actor,
                shapes, maxDepenetration, step, canStep, resolveOverlaps);
        var result = LegacyCollisionSolver.solveResolvedDetailed(movement, actor, shapes,
                maxDepenetration, step, canStep);
        return new ResolvedMove(result.result(), result.ordinaryOverlapDepth(), result.stepTrace());
    }

    public static ResolvedMove solveResolvedDetailed(int protocol, Vec3 movement, Box actor,
                                                     List<Box> shapes, Vec3 maxDepenetration,
                                                     float step, boolean canStep, boolean resolveOverlaps,
                                                     java.util.function.Function<Box, List<Box>> stepShapeQuery,
                                                     java.util.function.Predicate<Box> hasTerminalCollision) {
        if (HistoricalPlayerCollisionSolver.supports(protocol)) {
            return solveHistoricalPlayer(protocol, movement, actor, shapes, step, canStep, false,
                    stepShapeQuery, hasTerminalCollision);
        }
        if (HistoricalActorCollisionSolver.supports(protocol)) {
            Vec3 submitted = CollisionQuery.clamp(protocol, movement);
            var historical = HistoricalActorCollisionSolver.solveWithoutOverlaps(protocol, submitted, actor,
                    shapes, step, canStep, stepShapeQuery, hasTerminalCollision);
            if (historical.isPresent()) return historical.get();
        }
        if (!LegacyCollisionSolver.supports(protocol)) return solveResolvedWithInput(CollisionQuery.clamp(protocol, movement), actor,
                shapes, maxDepenetration, step, canStep, resolveOverlaps);
        var result = LegacyCollisionSolver.solveResolvedDetailed(movement, actor, shapes,
                maxDepenetration, step, canStep, false, stepShapeQuery, hasTerminalCollision);
        return new ResolvedMove(result.result(), result.ordinaryOverlapDepth(), result.stepTrace());
    }

    public static SweptMovement.MoveResult solve(Vec3 movement, Box actor,
                                                 List<Box> shapes, Vec3 maxDepenetration,
                                                 boolean yxz) {
        Vec3 submitted = CollisionQuery.clamp(movement);
        if (yxz) return SweptMovement.computeYXZMoveWithDepenetration(submitted, actor, shapes, maxDepenetration);
        return SweptMovement.computeMoveWithDepenetration(new Vec3[]{submitted}, actor, shapes, maxDepenetration);
    }


    public static ResolvedMove solveHistoricalPlayer(int protocol, Vec3 movement, Box actor,
            List<Box> shapes, float step, boolean canStep, boolean suppressOverlapResolution,
            java.util.function.Function<Box, List<Box>> stepShapeQuery,
            java.util.function.Predicate<Box> hasTerminalCollision) {
        var result = HistoricalPlayerCollisionSolver.solveResolved(protocol, movement, actor, shapes,
                step, canStep, suppressOverlapResolution, stepShapeQuery, hasTerminalCollision);
        return new ResolvedMove(result.result(), result.ordinaryOverlapDepth(), result.stepTrace(), result.ordinaryDepths());
    }

    public static SweptMovement.MoveResult solveResolved(Vec3 movement, Box actor,
                                                         List<Box> shapes, Vec3 maxDepenetration,
                                                         float step, boolean canStep) {
        return solveResolvedDetailed(movement, actor, shapes, maxDepenetration, step, canStep).result();
    }

    public static SweptMovement.MoveResult solveResolved(Vec3 movement, Box actor,
                                                         List<Box> shapes, Vec3 maxDepenetration,
                                                         float step, boolean canStep, boolean resolveOverlaps) {
        return solveResolvedDetailed(movement, actor, shapes, maxDepenetration, step, canStep, resolveOverlaps).result();
    }


    public record ResolvedMove(SweptMovement.MoveResult result, float ordinaryOverlapDepth,
                               LegacyCollisionSolver.StepTrace historicalStepTrace,
                               HistoricalActorCollisionSolver.AxisDepths ordinaryDepths) {
        public ResolvedMove(SweptMovement.MoveResult result, float ordinaryOverlapDepth,
                            LegacyCollisionSolver.StepTrace historicalStepTrace) {
            this(result, ordinaryOverlapDepth, historicalStepTrace, null);
        }
        public ResolvedMove(SweptMovement.MoveResult result, float ordinaryOverlapDepth) {
            this(result, ordinaryOverlapDepth, null);
        }
    }


    public static ResolvedMove solveResolvedDetailed(Vec3 movement, Box actor,
                                                     List<Box> shapes, Vec3 maxDepenetration,
                                                     float step, boolean canStep) {
        return solveResolvedDetailed(movement, actor, shapes, maxDepenetration, step, canStep, false);
    }

    public static ResolvedMove solveResolvedDetailed(Vec3 movement, Box actor,
                                                     List<Box> shapes, Vec3 maxDepenetration,
                                                     float step, boolean canStep, boolean resolveOverlaps) {
        return solveResolvedWithInput(CollisionQuery.clamp(movement), actor, shapes,
                maxDepenetration, step, canStep, resolveOverlaps);
    }






    public static ResolvedMove solveResolvedDetailed(Vec3 movement, Box actor,
                                                     List<Box> shapes, Vec3 maxDepenetration,
                                                     float step, boolean canStep, boolean resolveOverlaps,
                                                     AutoStepCandidateMath.Mode arithmetic) {
        java.util.Objects.requireNonNull(arithmetic, "Client arithmetic mode is required");
        return solveResolvedWithInput(CollisionQuery.clamp(movement), actor, shapes,
                maxDepenetration, step, canStep, resolveOverlaps, arithmetic);
    }


    private static ResolvedMove solveResolvedWithInput(Vec3 submitted, Box actor,
                                                      List<Box> shapes, Vec3 maxDepenetration,
                                                      float step, boolean canStep, boolean resolveOverlaps) {
        return solveResolvedWithInput(submitted, actor, shapes, maxDepenetration,
                step, canStep, resolveOverlaps, AutoStepCandidateMath.Mode.SEQUENTIAL);
    }

    private static ResolvedMove solveResolvedWithInput(Vec3 submitted, Box actor,
                                                      List<Box> shapes, Vec3 maxDepenetration,
                                                      float step, boolean canStep, boolean resolveOverlaps,
                                                      AutoStepCandidateMath.Mode arithmetic) {
        SweptMovement.MoveResult ordinary = SweptMovement.computeYXZMoveWithDepenetration(
                submitted, actor, shapes, maxDepenetration, resolveOverlaps);
        boolean horizontal = submitted.x != ordinary.movement.x || submitted.z != ordinary.movement.z;
        boolean downward = submitted.y < 0 && submitted.y != ordinary.movement.y;
        if (!(step > 0 && horizontal && (canStep || downward))) return new ResolvedMove(ordinary, ordinary.overlapDepth);
        List<Box> stepShapes = new java.util.ArrayList<>(shapes.size());
        for (Box shape : shapes) if (shape.minY < actor.maxY) stepShapes.add(shape);
        SweptMovement.MoveResult up = SweptMovement.computeMoveWithDepenetration(
                new Vec3[]{new Vec3(0, step, 0), new Vec3(submitted.x, 0, 0),
                        new Vec3(0, 0, submitted.z)}, actor, stepShapes, maxDepenetration, resolveOverlaps);
        SweptMovement.MoveResult down = SweptMovement.computeMoveWithDepenetration(
                new Vec3[]{new Vec3(0, -up.movement.y, 0)}, up.aabb, stepShapes, maxDepenetration, resolveOverlaps);
        Vec3 candidate = up.movement.add(down.movement);
        float overlapDepth = ordinary.overlapDepth + up.overlapDepth + down.overlapDepth;
        if (hasCollision(down.aabb, shapes) || !reasonable(candidate) || !reasonable(down.aabb)
                || AutoStepCandidateMath.horizontalSquared(candidate.x, candidate.z, arithmetic)
                <= AutoStepCandidateMath.horizontalSquared(ordinary.movement.x, ordinary.movement.z, arithmetic)) {
            return new ResolvedMove(new SweptMovement.MoveResult(ordinary.movement, overlapDepth, ordinary.aabb), ordinary.overlapDepth);
        }
        return new ResolvedMove(new SweptMovement.MoveResult(candidate, overlapDepth, down.aabb), ordinary.overlapDepth);
    }

    private static boolean hasCollision(Box box, List<Box> shapes) {
        for (int i = shapes.size() - 1; i >= 0; i--) if (box.intersects(shapes.get(i))) return true;
        return false;
    }

    private static boolean reasonable(Vec3 value) {
        return reasonable(value.x) && reasonable(value.y) && reasonable(value.z);
    }

    private static boolean reasonable(Box value) {
        return value.isValid() && reasonable(value.minX) && reasonable(value.minY)
                && reasonable(value.minZ) && reasonable(value.maxX)
                && reasonable(value.maxY) && reasonable(value.maxZ);
    }

    private static boolean reasonable(float value) {
        return Float.isFinite(value) && Math.abs(value) <= 33554432.0F;
    }
}
