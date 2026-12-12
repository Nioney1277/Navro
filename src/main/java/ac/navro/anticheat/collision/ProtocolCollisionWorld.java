package ac.navro.anticheat.collision;

import ac.navro.anticheat.compensated.cache.entity.EntityCache;
import ac.navro.anticheat.compensated.world.CompensatedWorld;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.List;

public final class ProtocolCollisionWorld {
    private final CompensatedWorld world;
    private final int dimension;
    private final java.util.Map<Long, EntityCache> entities;
    private final long localRuntimeId;
    private final boolean localStackable;
    private final CollisionPhysicsState collisionPhysics;

    public ProtocolCollisionWorld(CompensatedWorld world, int dimension) {
        this(world, dimension, java.util.Map.of());
    }

    public ProtocolCollisionWorld(CompensatedWorld world, int dimension,
                                  java.util.Map<Long, EntityCache> entities) {
        this(world, dimension, entities, -1L);
    }

    public ProtocolCollisionWorld(CompensatedWorld world, int dimension,
                                  java.util.Map<Long, EntityCache> entities,
                                  long localRuntimeId) {
        this(world, dimension, entities, localRuntimeId, false);
    }

    public ProtocolCollisionWorld(CompensatedWorld world, int dimension,
                                  java.util.Map<Long, EntityCache> entities,
                                  long localRuntimeId, boolean localStackable) {
        this(world, dimension, entities, localRuntimeId, localStackable, world.collisionPhysics());
    }

    private ProtocolCollisionWorld(CompensatedWorld world, int dimension,
                                    java.util.Map<Long, EntityCache> entities,
                                    long localRuntimeId, boolean localStackable, CollisionPhysicsState collisionPhysics) {
        this.world = world;
        this.dimension = dimension;
        this.entities = entities;
        this.localRuntimeId = localRuntimeId;
        this.localStackable = localStackable;
        this.collisionPhysics = collisionPhysics;
    }


    public ProtocolCollisionWorld withLocalStackable(boolean stackable) {
        return new ProtocolCollisionWorld(world, dimension, entities, localRuntimeId, stackable, collisionPhysics);
    }

    public List<Box> collect(Box query) {
        return collect(query, query);
    }

    public List<Box> collect(Box query, Box actor) {
        java.util.ArrayList<Box> result = new java.util.ArrayList<>(blockEntries(query).stream().map(CollisionShapeEntry::shape).toList());
        result.addAll(nearbyEntityShapes(actor));
        return List.copyOf(result);
    }

    public List<Box> collectMovement(Box query, Box actor) {
        java.util.ArrayList<Box> result = new java.util.ArrayList<>(movementEntries(query).stream().map(CollisionShapeEntry::shape).toList());
        result.addAll(movementEntityShapes(query, actor, false));
        return List.copyOf(result);
    }


    public List<Box> collectStepMovement(Box query, Box actor) {
        int protocol = world.protocolVersion();
        if (!HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)) return collectMovement(query, actor);
        var result = new java.util.ArrayList<>(movementEntries(query).stream().map(CollisionShapeEntry::shape).toList());
        result.addAll(movementEntityShapes(query, actor, true));
        return List.copyOf(result);
    }

    public List<Box> movementEntityShapes(Box query, Box actor, boolean step) {
        int protocol = world.protocolVersion();
        if (!HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)) return nearbyEntityShapes(actor);
        boolean stacking = !step && localStackable;
        if (!stacking && collisionPhysics.historical().near() == HistoricalCollisionState.Value.FALSE)
            return List.of();
        return historicalEntityShapes(query.expand(.25F), actor, stacking);
    }


    public boolean hasEdgeSupport(Box query, Box actor) {
        if (!movementEntries(query).isEmpty()) return true;
        return collisionPhysics.historical().near() != HistoricalCollisionState.Value.FALSE
                && !historicalEntityShapes(query, actor, false).isEmpty();
    }

    private List<Box> historicalEntityShapes(Box query, Box actor, boolean stacking) {


        var actors = collisionPhysics.active() ? collisionPhysics.actors()
                : EntityCollisionPhysics.snapshotActors(entities);
        var result = new java.util.ArrayList<Box>();
        for (var candidate : actors) {
            Box shape = candidate.current();
            if (candidate.runtimeId() == localRuntimeId || candidate.dimension() != dimension
                    || shape == null || !shape.isValid() || !shape.intersects(query)) continue;
            if (stacking ? !candidate.stackable() : !candidate.collidable()) continue;
            if (!stacking && candidate.fallingBlock() && shape.maxY > actor.minY) continue;
            result.add(shape);
        }
        return List.copyOf(result);
    }

    public List<Box> collectColliders(List<Box> entities, Box query) {
        var result = new java.util.ArrayList<>(entities);
        for (var entry : blockEntries(query)) result.add(entry.shape());
        return List.copyOf(result);
    }
    public List<Box> entityCollisions(Box query, Box actor) {
        var result = new java.util.ArrayList<Box>();
        for (Box shape : nearbyEntityShapes(actor)) if (query.expand(1.0E-7F).intersects(shape)) result.add(shape);
        return List.copyOf(result);
    }

    public List<Box> nearbyEntityShapes(Box actor) {
        return EntityCollisionPhysics.nearbyShapes(collisionPhysics.active() ? collisionPhysics.actors()
                : EntityCollisionPhysics.snapshotActors(entities), actor, localRuntimeId, dimension, localStackable);
    }

    public List<CollisionShapeEntry> blockEntries(Box query) {
        return world.collisionEntries(query, dimension, collisionPhysics);
    }
    public List<CollisionShapeEntry> movementEntries(Box query) {
        return world.movementCollisionEntries(query, dimension, collisionPhysics);
    }
    public BlockCollisionAnswer blockAnswer(Box query) {
        return world.collisionAnswer(query, dimension, collisionPhysics);
    }






    public HistoricalCollisionAdapter.BlockQuery historicalBlockQuery(
            HistoricalCollisionAdapter.BlockQuery nativeEvidence) {
        java.util.Objects.requireNonNull(nativeEvidence);
        return (query, stage) -> {
            var nativeAnswer = nativeEvidence.fetch(query, stage);
            if (nativeAnswer == null || nativeAnswer.capabilities() == null) return nativeAnswer;
            var local = blockAnswer(query);
            var facts = nativeAnswer.capabilities();
            var gated = local.shapesKnown() ? facts : new HistoricalCollisionAdapter.QueryCapabilities(
                    HistoricalCollisionState.Value.UNKNOWN, HistoricalCollisionState.Value.UNKNOWN,
                    facts.unloaded(), facts.voidFloor(), facts.border(), facts.thickness());
            return new HistoricalCollisionAdapter.BlockAnswer(gated, nativeAnswer.entries(), nativeAnswer.thickness());
        };
    }
    public CollisionPhysicsState collisionPhysics() { return collisionPhysics; }


    public HistoricalWorldQueryState.Answer historicalUnloadedQuery(Box query) {
        return world.historicalUnloadedQuery(query, dimension, collisionPhysics);
    }
    public boolean historicalBorderQueryComplete() { return world.historicalBorderQueryComplete(); }


    public HistoricalCollisionAdapter.QueryCapabilities historicalQueryCapabilities(Box query,
            HistoricalCollisionState.Value ordinaryShapes,
            HistoricalCollisionState.Value actorDependentShapes,
            HistoricalCollisionState.Value voidFloor,
            HistoricalCollisionState.Value thickness) {
        var unloaded = historicalUnloadedQuery(query);
        return new HistoricalCollisionAdapter.QueryCapabilities(ordinaryShapes, actorDependentShapes,
                unloaded.clientComplete() ? HistoricalCollisionState.Value.TRUE : HistoricalCollisionState.Value.UNKNOWN,
                voidFloor, historicalBorderQueryComplete()
                        ? HistoricalCollisionState.Value.TRUE : HistoricalCollisionState.Value.UNKNOWN,
                thickness);
    }



    public ProtocolCollisionWorld replay(long tick, CollisionPhysicsState.Snapshot saved) {
        CollisionPhysicsState state = new CollisionPhysicsState();
        state.restore(saved);
        state.begin(world, entities, tick, saved);
        return new ProtocolCollisionWorld(world, dimension, entities, localRuntimeId, localStackable, state);
    }






    public HistoricalCollisionAdapter.Result solveHistoricalPrepared(Box actor, Vec3 input,
            float stepHeight, boolean canStep, HistoricalCollisionState.Value selfStackable,
            HistoricalCollisionAdapter.BlockQuery blocks,
            HistoricalCollisionAdapter.EntityQuery nativeEntities, boolean commit) {
        var result = HistoricalCollisionAdapter.solve(world.protocolVersion(), actor, input,
                stepHeight, canStep, localRuntimeId, selfStackable, collisionPhysics.historical(),
                blocks, nativeEntities, commit);

        if (result.available() && commit) collisionPhysics.position().invalidate();
        return result;
    }

    public HistoricalCollisionAdapter.Result solveHistoricalPositioned(Box actor, Vec3 input,
            float stepHeight, boolean canStep, HistoricalCollisionState.Value selfStackable,
            HistoricalCollisionState.Value eligibleLocalIdentity,
            HistoricalCollisionAdapter.BlockQuery blocks,
            HistoricalCollisionAdapter.EntityQuery nativeEntities, boolean commit) {
        return HistoricalCollisionAdapter.solvePositioned(world.protocolVersion(), actor, input,
                stepHeight, canStep, localRuntimeId, selfStackable, collisionPhysics.historical(),
                collisionPhysics.position(), eligibleLocalIdentity, blocks, nativeEntities, commit);
    }

    public CompensatedWorld world() {
        return world;
    }

    public int dimension() {
        return dimension;
    }

    public SweptMovement.MoveResult solve(Box actor, Vec3 movement,
                                          float maxDepenetration, boolean yxz) {
        Vec3 submitted = CollisionQuery.clamp(world.protocolVersion(), movement);
        Box query = LegacyCollisionSolver.supports(world.protocolVersion()) || HistoricalPlayerCollisionSolver.supports(world.protocolVersion())
                ? actor.stretch(submitted)
                : CollisionQuery.buildCollisionQuery(actor, submitted, 0.5625F);
        return ProtocolCollisionSolver.solve(world.protocolVersion(), submitted, actor,
                (HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(world.protocolVersion())) ? collectMovement(query, actor) : collect(query, actor),
                new Vec3(maxDepenetration, maxDepenetration, maxDepenetration), yxz);
    }






    public java.util.Optional<SweptMovement.MoveResult> solveIfBlockShapesKnown(Box actor, Vec3 movement,
            float maxDepenetration, boolean yxz) {
        Vec3 submitted = CollisionQuery.clamp(world.protocolVersion(), movement);
        Box query = LegacyCollisionSolver.supports(world.protocolVersion()) || HistoricalPlayerCollisionSolver.supports(world.protocolVersion())
                ? actor.stretch(submitted)
                : CollisionQuery.buildCollisionQuery(actor, submitted, 0.5625F);
        var blocks = blockAnswer(query);
        if (!blocks.shapesKnown()) return java.util.Optional.empty();
        var shapes = new java.util.ArrayList<>(blocks.entries().stream().map(CollisionShapeEntry::shape).toList());
        shapes.addAll(movementEntityShapes(query, actor, false));
        return java.util.Optional.of(ProtocolCollisionSolver.solve(world.protocolVersion(), submitted, actor, shapes,
                new Vec3(maxDepenetration, maxDepenetration, maxDepenetration), yxz));
    }
}
