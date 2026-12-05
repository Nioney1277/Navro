package ac.navro.proxy.prediction.collision;

import ac.navro.anticheat.collision.HistoricalActorCollisionSolver;
import ac.navro.anticheat.util.math.Box;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;


public final class HistoricalCollisionState {
    public static final float DEPTH_EPSILON = Float.intBitsToFloat(0x34000000);


    public record ActorMoveFlags(boolean stuckInCollider, boolean wasPenetratingLastFrame,
                                 boolean moveTowardsClosestSpace) {

        public boolean suppressesOverlapResolution(boolean nearbyOneWayShapes, boolean actorFlag109,
                                                   boolean usesOneWayCollision, boolean isStuckItem) {
            return (nearbyOneWayShapes || actorFlag109 || usesOneWayCollision || stuckInCollider)
                    && !isStuckItem;
        }
    }


    public static Optional<ActorMoveFlags> updateActorMoveFlags(int protocol,
            HistoricalActorCollisionSolver.AxisDepths ordinaryDepths, boolean actorFlag109,
            ActorMoveFlags before) {
        if (!HistoricalActorCollisionSolver.supportsPreparedOrdinary(protocol) || before == null)
            return Optional.empty();
        return HistoricalActorCollisionSolver.updatePreparedOverlapState(protocol, ordinaryDepths,
                before.stuckInCollider(), before.wasPenetratingLastFrame()).map(after ->
                new ActorMoveFlags(after.latched(), after.previousLarge(),
                        before.moveTowardsClosestSpace() || actorFlag109 && after.previousLarge()));
    }

    public enum Value {
        UNKNOWN, FALSE, TRUE;
        public static Value of(boolean value) { return value ? TRUE : FALSE; }
        public Value not() { return this == TRUE ? FALSE : this == FALSE ? TRUE : UNKNOWN; }
        public Value and(Value other) {
            return this == FALSE || other == FALSE ? FALSE
                    : this == TRUE && other == TRUE ? TRUE : UNKNOWN;
        }
        public Value or(Value other) {
            return this == TRUE || other == TRUE ? TRUE
                    : this == FALSE && other == FALSE ? FALSE : UNKNOWN;
        }
    }

    public record Snapshot(Value near, Value pistonSpecial, Value sixNeighborEnclosure,
                           Value penetrating, boolean previousDepthKnown, float previousDepth,
                           boolean oneWayComplete, List<Box> oneWay,
                           boolean thicknessKnown, float thickness) {
        public Snapshot { oneWay = List.copyOf(oneWay); }
    }

    private Value near = Value.UNKNOWN;
    private Value pistonSpecial = Value.UNKNOWN;
    private Value sixNeighborEnclosure = Value.UNKNOWN;
    private Value penetrating = Value.UNKNOWN;
    private boolean previousDepthKnown, oneWayComplete;
    private float previousDepth;
    private boolean thicknessKnown;
    private float thickness;
    private List<Box> oneWay = List.of();

    public Snapshot snapshot() {
        return new Snapshot(near, pistonSpecial, sixNeighborEnclosure, penetrating,
                previousDepthKnown, previousDepth, oneWayComplete, oneWay, thicknessKnown, thickness);
    }

    public void restore(Snapshot saved) {
        near = saved.near();
        pistonSpecial = saved.pistonSpecial();
        sixNeighborEnclosure = saved.sixNeighborEnclosure();
        penetrating = saved.penetrating();
        previousDepthKnown = saved.previousDepthKnown();
        previousDepth = saved.previousDepth();
        oneWayComplete = saved.oneWayComplete();
        oneWay = saved.oneWay();
        thicknessKnown = saved.thicknessKnown();
        thickness = saved.thickness();
    }

    public void invalidate() {
        near = pistonSpecial = sixNeighborEnclosure = penetrating = Value.UNKNOWN;
        previousDepthKnown = oneWayComplete = thicknessKnown = false;
        thickness = 0;
        previousDepth = 0;
        oneWay = List.of();
    }


    public void initializeConstructedActor() {
        near = pistonSpecial = sixNeighborEnclosure = penetrating = Value.FALSE;
        previousDepthKnown = oneWayComplete = true;

        thicknessKnown = false;
        thickness = 0;
        previousDepth = 0;
        oneWay = List.of();
    }

    public void observeCollisionThickness(float value) {
        thickness = value;
        thicknessKnown = Float.isFinite(value);
    }

    public Value near() { return near; }
    public Value penetrating() { return penetrating; }
    public void observeNear(boolean value) { near = Value.of(value); }
    public void invalidateNear() { near = Value.UNKNOWN; }

    public void consumeNear() { near = Value.FALSE; }
    public void observePistonSpecial(boolean value) { pistonSpecial = Value.of(value); }
    public void invalidatePistonSpecial() { pistonSpecial = Value.UNKNOWN; }
    public void observeSixNeighborEnclosure(boolean value) { sixNeighborEnclosure = Value.of(value); }
    public void invalidateSixNeighborEnclosure() { sixNeighborEnclosure = Value.UNKNOWN; }

    public void onOneWayCollision(Box box) {
        if (oneWay.stream().anyMatch(saved -> saved.equals(box))) return;
        var next = new ArrayList<>(oneWay);
        next.add(box);
        oneWay = List.copyOf(next);
    }


    public void retireOneWayCollisions(Box actor) {
        oneWay = oneWay.stream().filter(actor::intersects).toList();
    }


    public void observeOneWayCollisions(List<Box> boxes) {
        oneWay = List.of();
        for (Box box : boxes) onOneWayCollision(box);
        oneWayComplete = true;
    }

    public Value suppression() {
        Value hasOneWay = !oneWay.isEmpty() ? Value.TRUE
                : oneWayComplete ? Value.FALSE : Value.UNKNOWN;
        return hasOneWay.or(pistonSpecial).or(penetrating).and(sixNeighborEnclosure.not());
    }


    public void onNativeSizeChanged() {
        previousDepth = 0;
        previousDepthKnown = true;
    }


    public void acceptOrdinaryDepth(float depth) {
        if (!Float.isFinite(depth) || depth < 0) {
            previousDepthKnown = false;
            penetrating = Value.UNKNOWN;
            return;
        }
        if (depth <= DEPTH_EPSILON) {
            penetrating = Value.FALSE;
        } else if (penetrating != Value.TRUE) {
            Value previousLarge = previousDepthKnown
                    ? Value.of(previousDepth > DEPTH_EPSILON) : Value.UNKNOWN;
            penetrating = penetrating.or(previousLarge);
        }
        previousDepth = depth;
        previousDepthKnown = true;
    }
}
