package ac.navro.anticheat.collision;

import static ac.navro.anticheat.collision.HistoricalCollisionState.Value;

import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.ArrayList;
import java.util.List;






public final class HistoricalCollisionAdapter {
    private HistoricalCollisionAdapter() { }

    public enum Stage { ORDINARY, STEP, TERMINAL }
    public record QueryCapabilities(Value ordinaryShapes, Value actorDependentShapes,
                                    Value unloaded, Value voidFloor, Value border, Value thickness) {
        public static QueryCapabilities complete() {
            return new QueryCapabilities(Value.TRUE, Value.TRUE, Value.TRUE,
                    Value.TRUE, Value.TRUE, Value.TRUE);
        }
        public boolean completeFor(Stage stage) {
            return ordinaryShapes == Value.TRUE && actorDependentShapes == Value.TRUE
                    && unloaded == Value.TRUE && voidFloor == Value.TRUE && border == Value.TRUE
                    && (stage != Stage.ORDINARY || thickness == Value.TRUE);
        }
    }
    public record BlockAnswer(QueryCapabilities capabilities, List<CollisionShapeEntry> entries,
                              Float thickness) {
        public BlockAnswer { entries = List.copyOf(entries); }
        public BlockAnswer(QueryCapabilities capabilities, List<CollisionShapeEntry> entries) {
            this(capabilities, entries, null);
        }
    }
    public record Candidate(long runtimeId, Box shape, Value stackable,
                            Value collidableMob, Integer nativeType) { }
    public record EntityAnswer(boolean completeInNativeOrder, List<Candidate> actors) {
        public EntityAnswer { actors = List.copyOf(actors); }
    }
    @FunctionalInterface public interface BlockQuery {

        BlockAnswer fetch(Box query, Stage stage);
    }
    @FunctionalInterface public interface EntityQuery {

        EntityAnswer fetch(Box grownQuery, long excludedRuntimeId);
    }
    public record Result(boolean available, String unavailableReason,
                         LegacyCollisionSolver.ResolvedMove move,
                         List<CollisionShapeEntry> ordinaryEntries,
                         HistoricalCollisionState.Snapshot nextState,
                         HistoricalPositionState.Snapshot nextPosition) {
        public Result { ordinaryEntries = List.copyOf(ordinaryEntries); }
        public Result(boolean available, String unavailableReason,
                      LegacyCollisionSolver.ResolvedMove move,
                      List<CollisionShapeEntry> ordinaryEntries,
                      HistoricalCollisionState.Snapshot nextState) {
            this(available, unavailableReason, move, ordinaryEntries, nextState, null);
        }
    }

    public static Result solve(int protocol, Box actor, Vec3 preparedInput,
                               float stepHeight, boolean canStep, long runtimeId,
                               Value selfStackable, HistoricalCollisionState state,
                               BlockQuery blocks, EntityQuery entities, boolean commit) {
        if (!HistoricalPlayerCollisionSolver.supports(protocol))
            return unavailable("No reviewed adapter selected for this protocol");
        if (!Float.isFinite(preparedInput.x) || !Float.isFinite(preparedInput.y)
                || !Float.isFinite(preparedInput.z))
            return unavailable("Nonfinite native caller behavior is not established");
        Value suppression = state.suppression(protocol);
        if (suppression == Value.UNKNOWN)
            return unavailable("Native overlap suppression state is unknown");
        if (selfStackable == Value.UNKNOWN || state.near() == Value.UNKNOWN)
            return unavailable("Native STACKABLE or CollidableMobNear state is unknown");

        HistoricalCollisionState trial = new HistoricalCollisionState();
        trial.restore(state.snapshot());
        boolean savedNear = trial.near() == Value.TRUE;
        Vec3 input = LegacyCollisionSolver.bounded(preparedInput);
        Box ordinaryQuery = actor.stretch(input);
        try {
            BlockAnswer ordinaryBlocks = checkedBlocks(blocks, ordinaryQuery, Stage.ORDINARY);
            trial.observeCollisionThickness(ordinaryBlocks.thickness());
            var ordinary = new ArrayList<>(ordinaryBlocks.entries());
            if (selfStackable == Value.TRUE) {
                ordinary.addAll(entityEntries(entities, ordinaryQuery, HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol), runtimeId, actor.minY, true));
            } else if (savedNear) {
                ordinary.addAll(entityEntries(entities, ordinaryQuery, HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol), runtimeId, actor.minY, false));
                if (!HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)) trial.consumeNear();
            }
            var shapes = ordinary.stream().map(CollisionShapeEntry::shape).toList();
            var solved = HistoricalPlayerCollisionSolver.solveResolved(protocol, input, actor, shapes,
                    stepHeight, canStep, suppression == Value.TRUE,
                    stepQuery -> {
                        var stepEntries = new ArrayList<>(blockEntries(blocks, stepQuery, Stage.STEP));
                        if (savedNear) stepEntries.addAll(entityEntries(entities, stepQuery, HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol),
                                runtimeId, actor.minY, false));
                        return stepEntries.stream().map(CollisionShapeEntry::shape).toList();
                    },
                    candidate -> !blockEntries(blocks, candidate, Stage.TERMINAL).isEmpty());
            if (HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)) trial.consumeNear();
            if (HistoricalPlayerCollisionSolver.usesAxisDepthState(protocol))
                trial.acceptOrdinaryDepths(protocol, solved.ordinaryDepths());
            else trial.acceptOrdinaryDepth(solved.ordinaryOverlapDepth());
            if (commit) state.restore(trial.snapshot());
            return new Result(true, null, solved, ordinary, trial.snapshot());
        } catch (IncompleteQuery unavailable) {
            return unavailable(unavailable.getMessage());
        }
    }


    public static Result solvePositioned(int protocol, Box actor, Vec3 preparedInput,
            float stepHeight, boolean canStep, long runtimeId, Value selfStackable,
            HistoricalCollisionState state, HistoricalPositionState position,
            Value eligibleLocalIdentity, BlockQuery blocks, EntityQuery entities, boolean commit) {
        if (!position.known() || !actor.equals(position.snapshot().physicalBox()))
            return unavailable("Native position is unknown or does not describe the collision actor");
        Result result = solve(protocol, actor, preparedInput, stepHeight, canStep, runtimeId,
                selfStackable, state, blocks, entities, false);
        if (!result.available()) return result;
        var step = result.move().stepTrace();
        if (step.accepted() && eligibleLocalIdentity == Value.UNKNOWN)
            return unavailable("Accepted step native local identity gate is unknown");
        var nextPosition = new HistoricalPositionState();
        nextPosition.restore(position.snapshot());
        if (!nextPosition.ordinaryMove(protocol, result.move().result().aabb, step,
                eligibleLocalIdentity == Value.TRUE))
            return unavailable("Native position transition is unavailable");
        if (commit) {
            state.restore(result.nextState());
            position.restore(nextPosition.snapshot());
        }
        return new Result(true, null, result.move(), result.ordinaryEntries(),
                result.nextState(), nextPosition.snapshot());
    }

    private static List<CollisionShapeEntry> blockEntries(BlockQuery blocks, Box query, Stage stage) {
        return checkedBlocks(blocks, query, stage).entries();
    }

    private static BlockAnswer checkedBlocks(BlockQuery blocks, Box query, Stage stage) {
        BlockAnswer answer = blocks.fetch(query, stage);
        if (answer == null || answer.capabilities() == null || !answer.capabilities().completeFor(stage))
            throw new IncompleteQuery("Incomplete native block query at " + stage);
        if (stage == Stage.ORDINARY && (answer.thickness() == null || !Float.isFinite(answer.thickness())))
            throw new IncompleteQuery("Native ordinary collision thickness output is unknown");
        return answer;
    }

    private static List<CollisionShapeEntry> entityEntries(EntityQuery query, Box requested, boolean filterExpanded,
                                                          long runtimeId, float selfMinY,
                                                          boolean stacking) {
        Box grown = requested.expand(.25F);
        Box filter = filterExpanded ? grown : requested;
        EntityAnswer answer = query.fetch(grown, runtimeId);
        if (answer == null || !answer.completeInNativeOrder())
            throw new IncompleteQuery("Native entity fetch order or completeness is unknown");
        var entries = new ArrayList<CollisionShapeEntry>();
        for (Candidate candidate : answer.actors()) {
            if (candidate.runtimeId() == runtimeId) continue;
            if (candidate.shape() == null || !candidate.shape().isValid())
                throw new IncompleteQuery("Native candidate collision box is unknown");
            if (!candidate.shape().intersects(filter)) continue;
            Value accepted = stacking ? candidate.stackable() : candidate.collidableMob();
            if (accepted == Value.FALSE) continue;
            if (accepted == Value.UNKNOWN)
                throw new IncompleteQuery("Native candidate collision property is unknown");
            if (!stacking) {
                if (candidate.nativeType() == null)
                    throw new IncompleteQuery("Native candidate actor type is unknown");
                if (candidate.nativeType() == 0x42 && candidate.shape().maxY > selfMinY) continue;
            }
            entries.add(new CollisionShapeEntry(candidate.shape(), null));
        }
        return List.copyOf(entries);
    }

    private static Result unavailable(String reason) {
        return new Result(false, reason, null, List.of(), null);
    }
    private static final class IncompleteQuery extends RuntimeException {
        IncompleteQuery(String message) { super(message); }
    }
}
