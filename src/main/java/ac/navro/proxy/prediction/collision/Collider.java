package ac.navro.proxy.prediction.collision;

import ac.navro.anticheat.collision.*;
import ac.navro.anticheat.collision.CollisionQuery;
import ac.navro.anticheat.collision.ProtocolCollisionSolver;
import ac.navro.anticheat.collision.LegacyCollisionSolver;
import ac.navro.anticheat.collision.SneakEdgePhysics;
import ac.navro.anticheat.collision.SweptMovement;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.*;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.state.PredictionContext;
import java.util.ArrayList;
import java.util.List;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

public final class Collider {
    private Collider() { }
    public static float stepHeight(int protocol, boolean wasdControlled) {



        return protocol == 291 || protocol == 313 ? 0.5625F : wasdControlled ? 1.0625F : 0.5625F;
    }
    private static float stepHeight(PlayerState player) {
        return stepHeight(player.protocolVersion(), player.wasdControlled());
    }

    public static boolean canFallAtLeast(PlayerState player, ProtocolCollisionWorld world, float x, float z, float distance) {
        Box support = supportBox(player.boundingBox(), x, z, distance);
        return world.collectColliders(world.entityCollisions(support, player.boundingBox()), support).isEmpty();
    }
    public static Vec3 maybeBackOffFromEdge(PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        return backOffFromEdge(player, world, movement).movement();
    }
    public static SneakEdgePhysics.Result backOffFromEdge(PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        Vec3 submitted = CollisionQuery.clamp(player.protocolVersion(), movement);
        boolean inputSneaking = player.inputData().contains(PlayerAuthInputData.SNEAK_DOWN);
        boolean edgeActive = SneakEdgePhysics.active(player.protocolVersion(), inputSneaking,
                player.sneaking(), player.onGround(), player.flag6());
        if (!edgeActive)
            return SneakEdgePhysics.unchanged(submitted);
        float step = stepHeight(player);
        if (usesHistoricalEdgePreparation(player.protocolVersion())) {
            return LegacySneakEdgePhysics.resolve(player.boundingBox(),
                    support -> player.protocolVersion() == 313 ? !world.movementEntries(support).isEmpty()
                            : world.collectMovement(support, player.boundingBox()).stream().anyMatch(support::intersects),
                    submitted, step);
        }
        Box query = CollisionQuery.buildCollisionQuery(player.boundingBox(), submitted, step);
        return SneakEdgePhysics.resolve(player.boundingBox(), world.collectColliders(
                world.entityCollisions(query, player.boundingBox()), query), submitted, step);
    }
    private static Box supportBox(Box box, float x, float z, float distance) {
        float minX = box.minX + 0.025F, maxX = box.maxX - 0.025F;
        float minZ = box.minZ + 0.025F, maxZ = box.maxZ - 0.025F;
        if (minX > maxX) minX = maxX = (box.minX + box.maxX) * 0.5F;
        if (minZ > maxZ) minZ = maxZ = (box.minZ + box.maxZ) * 0.5F;
        return new Box(minX + x, box.minY - distance, minZ + z, maxX + x, box.maxY - distance, maxZ + z);
    }

    public static void acceptInputPosition(PlayerState player, ProtocolCollisionWorld world, Vec3 accepted) {
        Box current = player.boundingBox();
        if (player.usesVehiclePosition() || !current.isValid()) {
            player.acceptInputPosition(accepted, List.of());
            return;
        }
        Vec3 correction = accepted.subtract(current.feetCenter());
        if (correction.x == 0 && correction.y == 0 && correction.z == 0) {
            player.acceptInputPosition(accepted, List.of());
            return;
        }
        Box query = CollisionQuery.buildCollisionQuery(current, correction, 0);
        List<Box> collisions = new ArrayList<>();
        for (CollisionShapeEntry entry : world.movementEntries(query)) collisions.add(entry.shape());
        collisions.addAll(world.nearbyEntityShapes(current));
        player.acceptInputPosition(accepted, collisions);
    }

    public static Vec3 collide(PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        return collideMove(player, world, movement).movement;
    }
    public static SweptMovement.MoveResult collideMove(PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        return resolve(player, world, movement, false, false).result();
    }
    public static Vec3 collideAndUpdate(PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        return collideAndUpdateMove(player, world, movement).movement;
    }
    public static SweptMovement.MoveResult collideAndUpdateMove(PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        return collideAndUpdateDetailed(player, world, movement).result();
    }

    public static ProtocolCollisionSolver.ResolvedMove collideAndUpdateDetailed(
            PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        var move = resolve(player, world, movement, true, true);
        updatePenetration(player, move.ordinaryOverlapDepth());
        return move;
    }





    public static HistoricalCollisionAdapter.Result collideHistoricalPrepared(
            PlayerState player, ProtocolCollisionWorld world, Box physicalBox, Vec3 preparedInput,
            HistoricalCollisionState.Value selfStackable,
            HistoricalCollisionAdapter.BlockQuery blocks,
            HistoricalCollisionAdapter.EntityQuery nativeEntities, boolean commit) {
        if (player.protocolVersion() != 313 || world.world().protocolVersion() != 313)
            return new HistoricalCollisionAdapter.Result(false,
                    "Historical prepared caller requires matching protocol 313", null, List.of(), null);
        var result = world.solveHistoricalPrepared(physicalBox, preparedInput,
                stepHeight(player), player.onGround() || player.flying(), selfStackable,
                blocks, nativeEntities, commit);
        if (result.available() && commit) {
            world.collisionPhysics().commitMovement(physicalBox.stretch(
                    CollisionQuery.clamp(313, preparedInput)), result.ordinaryEntries());
            player.setMovementCollisionEntries(result.ordinaryEntries());
        }
        return result;
    }


    public static HistoricalCollisionAdapter.Result collideHistoricalPositioned(
            PlayerState player, ProtocolCollisionWorld world, Box physicalBox, Vec3 preparedInput,
            HistoricalCollisionState.Value selfStackable,
            HistoricalCollisionState.Value eligibleLocalIdentity,
            HistoricalCollisionAdapter.BlockQuery blocks,
            HistoricalCollisionAdapter.EntityQuery nativeEntities, boolean commit) {
        if (player.protocolVersion() != 313 || world.world().protocolVersion() != 313)
            return new HistoricalCollisionAdapter.Result(false,
                    "Historical positioned caller requires matching protocol 313", null, List.of(), null);
        var result = world.solveHistoricalPositioned(physicalBox, preparedInput,
                stepHeight(player), player.onGround() || player.flying(), selfStackable,
                eligibleLocalIdentity, blocks, nativeEntities, commit);
        if (result.available() && commit) {
            world.collisionPhysics().commitMovement(physicalBox.stretch(
                    CollisionQuery.clamp(313, preparedInput)), result.ordinaryEntries());
            player.setMovementCollisionEntries(result.ordinaryEntries());
        }
        return result;
    }

    public static SweptMovement.MoveResult collideBlockPush(PlayerState player, ProtocolCollisionWorld world, Vec3 movement) {
        var move = resolve(player, world, movement, false, true);
        updatePenetration(player, move.ordinaryOverlapDepth());
        return move.result();
    }
    private static void updatePenetration(PlayerState player, float ordinaryOverlapDepth) {
        player.setCollisionPenetratingFrames(ordinaryOverlapDepth >= Box.COLLISION_EPSILON
                ? Math.min(2, player.collisionPenetratingFrames() + 1) : 0);
        player.collisionPhysics.updatePushTowardsClosestSpace(player.pushTowardsClosestSpace());
        player.collisionPhysics.requestClosestSpace(player.pushTowardsClosestSpace(), ordinaryOverlapDepth >= Box.COLLISION_EPSILON);
        player.collisionPhysics.finishOverlapResolution();
    }
    private static ProtocolCollisionSolver.ResolvedMove resolve(PlayerState player, ProtocolCollisionWorld world,
                                                                Vec3 movement, boolean commitShapes, boolean commitState) {
        int protocol = player.protocolVersion();




        if (commitState && protocol == 313) player.collisionPhysics.position().invalidate();
        Vec3 submitted = CollisionQuery.clamp(protocol, movement);
        Box box = player.boundingBox();
        float step = stepHeight(player);
        Box query = protocol == 291 ? box.stretch(submitted) : CollisionQuery.buildCollisionQuery(box, submitted, step);
        List<CollisionShapeEntry> entries = new ArrayList<>(world.movementEntries(query));
        if (commitShapes) player.collisionPhysics.commitMovement(query, entries);
        List<Box> collisions = new ArrayList<>(entries.size());
        for (CollisionShapeEntry entry : entries) collisions.add(entry.shape());
        List<Box> nearby = world.nearbyEntityShapes(box);
        for (Box shape : nearby) {
            collisions.add(shape);
            entries.add(new CollisionShapeEntry(shape, null));
        }
        if (commitShapes) player.setMovementCollisionEntries(entries);
        boolean rememberedOneWay = player.collisionPhysics.hasOneWayCollision(box, commitState);
        boolean oneWay = player.collisionPenetratingFrames() >= 2 || rememberedOneWay;
        Vec3 minimum = oneWay ? nearby.isEmpty() ? Vec3.ZERO : EntityCollisionPhysics.SOLID_DEPENETRATION.clone() : new Vec3(1, 1, 1);


        return ProtocolCollisionSolver.solveResolvedDetailed(protocol, submitted, box, collisions, minimum, step,
                player.onGround() || player.flying(), false,
                stepQuery -> world.collectMovement(stepQuery, box),
                candidate -> world.collectMovement(candidate, candidate).stream().anyMatch(candidate::intersects));
    }

    private static boolean usesHistoricalEdgePreparation(int protocol) { return protocol == 291 || protocol == 313; }

 public static Vec3 maybeBackOffFromEdge(PredictionContext p,Vec3 v){p.syncWire();return ac.navro.proxy.prediction.collision.Collider.maybeBackOffFromEdge(p.wire,p.session.collisionWorld(),v);}
 public static SneakEdgePhysics.Result backOffFromEdge(PredictionContext p,Vec3 v){p.syncWire();return ac.navro.proxy.prediction.collision.Collider.backOffFromEdge(p.wire,p.session.collisionWorld(),v);}
 public static SweptMovement.MoveResult collideMove(PredictionContext p,Vec3 v){p.syncWire();return ac.navro.proxy.prediction.collision.Collider.collideMove(p.wire,p.session.collisionWorld(),v);}
 public static Vec3 collide(PredictionContext p,Vec3 v){return collideMove(p,v).movement;}
 public static SweptMovement.MoveResult collideAndUpdateMove(PredictionContext p,Vec3 v){p.syncWire();var r=ac.navro.proxy.prediction.collision.Collider.collideAndUpdateMove(p.wire,p.session.collisionWorld(),v);p.movementCollisionEntries=p.wire.movementCollisionEntries();return r;}

}
