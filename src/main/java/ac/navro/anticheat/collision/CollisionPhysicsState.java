package ac.navro.anticheat.collision;

import ac.navro.anticheat.collision.block.ShulkerCollisionState;
import ac.navro.anticheat.compensated.cache.entity.EntityCache;
import ac.navro.anticheat.compensated.world.CompensatedWorld;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

public final class CollisionPhysicsState {
    private final LandingBlockState landing = new LandingBlockState();
    public LandingBlockState landing() { return landing; }
    private long inputTick = Long.MIN_VALUE;
    private final HistoricalCollisionState historical = new HistoricalCollisionState();
    private HistoricalCollisionState.Snapshot inputStartHistorical = historical.snapshot();
    private final HistoricalPositionState position = new HistoricalPositionState();
    private HistoricalPositionState.Snapshot inputStartPosition = position.snapshot();
    private boolean active, replaying, enforceBoatStep, collidedPreviousTick;
    private float selectedStartY;
    private EntityCollisionPhysics.Tolerance tolerance;
    private List<EntityCollisionPhysics.Actor> actors = List.of();
    private List<ShulkerCollisionState.Frame> shulkers = List.of();
    private HistoricalWorldQueryState.Frame historicalWorldQueryFrame = HistoricalWorldQueryState.Frame.UNKNOWN;
    private Map<Query, List<CollisionShapeEntry>> blockQueries = new HashMap<>();
    private Map<InsideBlockCell, Optional<Box>> oneWayInsideShapes = new HashMap<>();
    private List<CollisionShapeEntry> movementEntries = List.of();
    private Box movementQuery;
    private Vec3 blockPush = Vec3.ZERO.clone();
    private List<Box> oneWayBlocks = List.of();
    private boolean pushTowardsClosestSpace;
    private boolean closestSpaceRequested, inputStartClosestSpaceRequested;
    private boolean resolveAcceptedOverlaps, inputStartResolveAcceptedOverlaps;

    public record Query(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        static Query of(final Box box) {
            return new Query(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        }
    }

    public record InsideBlockCell(int x, int y, int z) { }

    public record Snapshot(long inputTick, List<EntityCollisionPhysics.Actor> actors,
                           List<ShulkerCollisionState.Frame> shulkers,
                           Map<Query, List<CollisionShapeEntry>> blockQueries,
                           List<CollisionShapeEntry> movementEntries, Box movementQuery,
                           EntityCollisionPhysics.Tolerance tolerance, boolean enforceBoatStep,
                           float selectedStartY, Vec3 blockPush,
                           List<Box> oneWayBlocks, boolean pushTowardsClosestSpace,
                           boolean inputStartResolveAcceptedOverlaps,
                           boolean resolveAcceptedOverlaps,
                           boolean closestSpaceRequested, boolean inputStartClosestSpaceRequested,
                           HistoricalWorldQueryState.Frame historicalWorldQueryFrame,
                           HistoricalCollisionState.Snapshot historical,
                           HistoricalCollisionState.Snapshot inputStartHistorical,
                           HistoricalPositionState.Snapshot position,
                           HistoricalPositionState.Snapshot inputStartPosition,
                           LandingBlockState.Snapshot landing,
                           Map<InsideBlockCell, Optional<Box>> oneWayInsideShapes) {
        public Snapshot(long inputTick, List<EntityCollisionPhysics.Actor> actors,
                        List<ShulkerCollisionState.Frame> shulkers,
                        Map<Query, List<CollisionShapeEntry>> blockQueries,
                        List<CollisionShapeEntry> movementEntries, Box movementQuery,
                        EntityCollisionPhysics.Tolerance tolerance, boolean enforceBoatStep,
                        float selectedStartY, Vec3 blockPush, List<Box> oneWayBlocks,
                        boolean pushTowardsClosestSpace, boolean inputStartResolveAcceptedOverlaps,
                        boolean resolveAcceptedOverlaps, boolean closestSpaceRequested,
                        boolean inputStartClosestSpaceRequested) {
            this(inputTick, actors, shulkers, blockQueries, movementEntries, movementQuery, tolerance,
                    enforceBoatStep, selectedStartY, blockPush, oneWayBlocks, pushTowardsClosestSpace,
                    inputStartResolveAcceptedOverlaps, resolveAcceptedOverlaps, closestSpaceRequested,
                    inputStartClosestSpaceRequested, HistoricalWorldQueryState.Frame.UNKNOWN,
                    new HistoricalCollisionState().snapshot(), new HistoricalCollisionState().snapshot(),
                    new HistoricalPositionState().snapshot(), new HistoricalPositionState().snapshot(),
                    new LandingBlockState().snapshot(), Map.of());
        }
        public Snapshot(long inputTick, List<EntityCollisionPhysics.Actor> actors,
                        List<ShulkerCollisionState.Frame> shulkers,
                        Map<Query, List<CollisionShapeEntry>> blockQueries,
                        List<CollisionShapeEntry> movementEntries, Box movementQuery,
                        EntityCollisionPhysics.Tolerance tolerance, boolean enforceBoatStep,
                        float selectedStartY, Vec3 blockPush, List<Box> oneWayBlocks,
                        boolean pushTowardsClosestSpace, boolean inputStartResolveAcceptedOverlaps,
                        boolean resolveAcceptedOverlaps, boolean closestSpaceRequested,
                        boolean inputStartClosestSpaceRequested,
                        HistoricalWorldQueryState.Frame historicalWorldQueryFrame) {
            this(inputTick, actors, shulkers, blockQueries, movementEntries, movementQuery, tolerance,
                    enforceBoatStep, selectedStartY, blockPush, oneWayBlocks, pushTowardsClosestSpace,
                    inputStartResolveAcceptedOverlaps, resolveAcceptedOverlaps, closestSpaceRequested,
                    inputStartClosestSpaceRequested, historicalWorldQueryFrame,
                    new HistoricalCollisionState().snapshot(), new HistoricalCollisionState().snapshot(),
                    new HistoricalPositionState().snapshot(), new HistoricalPositionState().snapshot(),
                    new LandingBlockState().snapshot(), Map.of());
        }
        public Snapshot {
            actors = List.copyOf(actors);
            shulkers = List.copyOf(shulkers);
            Map<Query, List<CollisionShapeEntry>> queries = new HashMap<>();
            blockQueries.forEach((query, entries) -> queries.put(query, List.copyOf(entries)));
            blockQueries = Map.copyOf(queries);
            movementEntries = List.copyOf(movementEntries);
            blockPush = blockPush.clone();
            oneWayBlocks = List.copyOf(oneWayBlocks);
            oneWayInsideShapes = Map.copyOf(oneWayInsideShapes);
        }
        @Override public Vec3 blockPush() { return blockPush.clone(); }
    }

    public void begin(final CompensatedWorld world, final Map<Long, EntityCache> entities, final long tick, final Snapshot saved) {
        collidedPreviousTick = inputTick == tick - 1 && tolerance != null && tolerance.collided();
        inputTick = tick;
        active = true;
        replaying = saved != null;
        landing.begin(saved == null ? null : saved.landing());
        beginOverlapResolutionInput(saved);
        beginClosestSpaceInput(saved);
        inputStartHistorical = saved == null ? historical.snapshot() : saved.inputStartHistorical();
        if (saved != null) historical.restore(inputStartHistorical);
        inputStartPosition = saved == null ? position.snapshot() : saved.inputStartPosition();
        if (saved != null) position.restore(inputStartPosition);
        tolerance = saved == null ? null : saved.tolerance();
        actors = saved == null ? EntityCollisionPhysics.snapshotActors(entities) : saved.actors();
        shulkers = saved == null ? world.snapshotShulkerFrames() : saved.shulkers();
        historicalWorldQueryFrame = saved != null ? saved.historicalWorldQueryFrame()
                : world == null ? HistoricalWorldQueryState.Frame.UNKNOWN : world.historicalWorldQueryFrame();
        blockQueries = saved == null ? new HashMap<>() : new HashMap<>(saved.blockQueries());
        oneWayInsideShapes = saved == null ? new HashMap<>() : new HashMap<>(saved.oneWayInsideShapes());
        movementEntries = saved == null ? List.of() : saved.movementEntries();
        movementQuery = saved == null ? null : saved.movementQuery();
        blockPush = Vec3.ZERO.clone();
        if (saved != null) {
            enforceBoatStep = saved.enforceBoatStep();
            selectedStartY = saved.selectedStartY();
        }
    }

    public List<CollisionShapeEntry> blocks(final Box query,
                                            final Supplier<List<CollisionShapeEntry>> fetch) {
        if (!active) return fetch.get();
        final Query key = Query.of(query);
        final List<CollisionShapeEntry> saved = blockQueries.get(key);
        if (saved != null) return saved;
        final List<CollisionShapeEntry> shapes = List.copyOf(fetch.get());
        blockQueries.put(key, shapes);
        return shapes;
    }


    public List<CollisionShapeEntry> movementBlocks(final Box query,
                                                   final Supplier<List<CollisionShapeEntry>> fetch) {
        if (active && contains(movementQuery, query)) return movementEntries;
        return blocks(query, fetch);
    }


    Optional<Box> insideOneWayShape(final int x, final int y, final int z,
                                   final Supplier<Optional<Box>> fetch) {
        if (!active) return fetch.get();
        return oneWayInsideShapes.computeIfAbsent(new InsideBlockCell(x, y, z), ignored -> fetch.get());
    }

    public void commitMovement(final Box query, final List<CollisionShapeEntry> entries) {

        if (contains(movementQuery, query)) return;
        movementQuery = query;
        movementEntries = List.copyOf(entries);
    }

    public Snapshot snapshot() {
        return new Snapshot(inputTick, actors, shulkers, Map.copyOf(blockQueries),
                movementEntries, movementQuery, tolerance, enforceBoatStep, selectedStartY, blockPush.clone(),
                oneWayBlocks, pushTowardsClosestSpace, inputStartResolveAcceptedOverlaps, resolveAcceptedOverlaps,
                closestSpaceRequested, inputStartClosestSpaceRequested, historicalWorldQueryFrame,
                historical.snapshot(), inputStartHistorical, position.snapshot(), inputStartPosition, landing.snapshot(),
                oneWayInsideShapes);
    }

    public record RuntimeSnapshot(Snapshot frame, boolean active, boolean replaying, boolean collidedPreviousTick) { }

    public RuntimeSnapshot runtimeSnapshot() {
        return new RuntimeSnapshot(snapshot(), active, replaying, collidedPreviousTick);
    }

    public void restoreRuntimeSnapshot(RuntimeSnapshot saved) {
        restore(saved.frame());
        active = saved.active();
        replaying = saved.replaying();
        collidedPreviousTick = saved.collidedPreviousTick();
        landing.resume(active, replaying);
    }

    public void restore(final Snapshot snapshot) {
        reset();
        if (snapshot == null) return;
        landing.restore(snapshot.landing());
        inputTick = snapshot.inputTick();
        actors = snapshot.actors();
        shulkers = snapshot.shulkers();
        historicalWorldQueryFrame = snapshot.historicalWorldQueryFrame();
        blockQueries = new HashMap<>(snapshot.blockQueries());
        oneWayInsideShapes = new HashMap<>(snapshot.oneWayInsideShapes());
        movementEntries = snapshot.movementEntries();
        movementQuery = snapshot.movementQuery();
        tolerance = snapshot.tolerance();
        enforceBoatStep = snapshot.enforceBoatStep();
        selectedStartY = snapshot.selectedStartY();
        blockPush = snapshot.blockPush().clone();
        oneWayBlocks = snapshot.oneWayBlocks();
        pushTowardsClosestSpace = snapshot.pushTowardsClosestSpace();
        inputStartResolveAcceptedOverlaps = snapshot.inputStartResolveAcceptedOverlaps();
        resolveAcceptedOverlaps = snapshot.resolveAcceptedOverlaps();
        closestSpaceRequested = snapshot.closestSpaceRequested();
        inputStartClosestSpaceRequested = snapshot.inputStartClosestSpaceRequested();
        historical.restore(snapshot.historical());
        inputStartHistorical = snapshot.inputStartHistorical();
        position.restore(snapshot.position());
        inputStartPosition = snapshot.inputStartPosition();
    }

    public HistoricalCollisionState historical() { return historical; }
    public HistoricalPositionState position() { return position; }

    public void reset() {
        landing.reset();
        historical.invalidate();
        inputStartHistorical = historical.snapshot();
        position.invalidate();
        inputStartPosition = position.snapshot();
        inputTick = Long.MIN_VALUE;
        active = replaying = enforceBoatStep = collidedPreviousTick = false;
        selectedStartY = 0;
        tolerance = null;
        actors = List.of();
        shulkers = List.of();
        historicalWorldQueryFrame = HistoricalWorldQueryState.Frame.UNKNOWN;
        blockQueries = new HashMap<>();
        oneWayInsideShapes = new HashMap<>();
        movementEntries = List.of();
        movementQuery = null;
        blockPush = Vec3.ZERO.clone();
        oneWayBlocks = List.of();
        pushTowardsClosestSpace = false;
        closestSpaceRequested = inputStartClosestSpaceRequested = false;
        inputStartResolveAcceptedOverlaps = resolveAcceptedOverlaps = false;
    }






    public void acceptClientPosition() { resolveAcceptedOverlaps = true; }

    void beginOverlapResolutionInput(final Snapshot saved) {


        inputStartResolveAcceptedOverlaps = saved == null
                ? resolveAcceptedOverlaps : saved.inputStartResolveAcceptedOverlaps();
        resolveAcceptedOverlaps = inputStartResolveAcceptedOverlaps;
    }

    public boolean resolveAcceptedOverlaps() { return resolveAcceptedOverlaps; }


    public void finishOverlapResolution() { resolveAcceptedOverlaps = false; }

    public void addInsideOneWay(final Box box) {
        if (box == null || !box.isValid()
                || oneWayBlocks.stream().anyMatch(saved -> saved.equals(box))) return;
        final var boxes = new java.util.ArrayList<>(oneWayBlocks);
        boxes.add(box);
        oneWayBlocks = List.copyOf(boxes);
    }


    List<Box> oneWayBlocks() { return oneWayBlocks; }

    public boolean hasOneWayCollision(final Box actor, final boolean commit) {
        final List<Box> retained = oneWayBlocks.stream().filter(box -> box.intersects(actor)).toList();
        if (commit) oneWayBlocks = retained;
        return pushTowardsClosestSpace || !retained.isEmpty();
    }

    public void updatePushTowardsClosestSpace(final boolean value) { pushTowardsClosestSpace = value; }


    public void requestClosestSpace(final boolean enabled, final boolean penetrating) {
        closestSpaceRequested |= enabled && penetrating;
        if (enabled && penetrating) historical.observeClosestSpaceRequest(true);
    }

    public boolean consumeClosestSpaceRequest() {
        final boolean requested = closestSpaceRequested
                || historical.actorRecovery().closestSpaceRequested() == HistoricalCollisionState.Value.TRUE;
        closestSpaceRequested = false;
        historical.observeClosestSpaceRequest(false);
        return requested;
    }

    void beginClosestSpaceInput(final Snapshot saved) {
        inputStartClosestSpaceRequested = saved == null ? closestSpaceRequested : saved.inputStartClosestSpaceRequested();
        closestSpaceRequested = inputStartClosestSpaceRequested;
    }

    public void setTolerance(final EntityCollisionPhysics.ToleranceSample sample) {
        tolerance = sample.tolerance();
        enforceBoatStep = sample.enforceBoatStep();
    }
    public boolean active() { return active; }
    public void endInput() { active = false; replaying = false; landing.endInput(); }
    public boolean replaying() { return replaying; }
    public boolean enforceBoatStep() { return enforceBoatStep; }
    public boolean collidedPreviousTick() { return collidedPreviousTick; }
    public long inputTick() { return inputTick; }
    public EntityCollisionPhysics.Tolerance tolerance() { return tolerance; }
    public float selectedStartY() { return selectedStartY; }
    public void selectedStartY(final float value) {

        if (!replaying || tolerance == null) selectedStartY = value;
    }
    public List<EntityCollisionPhysics.Actor> actors() { return actors; }
    public List<ShulkerCollisionState.Frame> shulkers() { return shulkers; }
    public HistoricalWorldQueryState.Frame historicalWorldQueryFrame() { return historicalWorldQueryFrame; }
    public void addBlockPush(final Vec3 applied) { blockPush = blockPush.add(applied); }
    public boolean pushedByBlock() { return active && blockPush.lengthSquared() > 1.0E-12F; }

    public static boolean contains(final Box outer, final Box inner) {
        return outer != null && outer.isValid() && outer.minX <= inner.minX
                && outer.minY <= inner.minY && outer.minZ <= inner.minZ
                && outer.maxX >= inner.maxX && outer.maxY >= inner.maxY && outer.maxZ >= inner.maxZ;
    }
}
