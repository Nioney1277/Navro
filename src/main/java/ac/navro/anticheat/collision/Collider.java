package ac.navro.anticheat.collision;

import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.util.math.*;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.ArrayList;
import java.util.List;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

public final class Collider {
    private Collider() { }
    public static float stepHeight(int protocol, boolean wasdControlled) {



        return LegacyCollisionSolver.supports(protocol) || protocol == 313 || protocol == 354 || protocol == 361
                || HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)
                ? 0.5625F : wasdControlled ? 1.0625F : 0.5625F;
    }
    private static float stepHeight(NavroPlayer player) {
        return stepHeight(player.protocolVersion(), player.wasdControlled());
    }

    public static boolean canFallAtLeast(NavroPlayer player, ProtocolCollisionWorld world, float x, float z, float distance) {
        Box support = supportBox(player.boundingBox(), x, z, distance);
        return world.collectColliders(world.entityCollisions(support, player.boundingBox()), support).isEmpty();
    }
    public static Vec3 maybeBackOffFromEdge(NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        return backOffFromEdge(player, world, movement).movement();
    }
    public static SneakEdgePhysics.Result backOffFromEdge(NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        Vec3 submitted = CollisionQuery.clamp(player.protocolVersion(), movement);
        boolean inputSneaking = player.inputData().contains(PlayerAuthInputData.SNEAK_DOWN);
        boolean edgeActive = SneakEdgePhysics.active(player.protocolVersion(), inputSneaking,
                player.sneaking(), player.onGround(), player.flag6(), player.collisionEnabled());
        if (!edgeActive)
            return SneakEdgePhysics.unchanged(submitted);
        float step = stepHeight(player);
        if (HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(player.protocolVersion())) {
            return SneakEdgePhysics.resolve(player.boundingBox(),
                    support -> world.hasEdgeSupport(support, player.boundingBox()), submitted, step);
        }
        if (usesHistoricalEdgePreparation(player.protocolVersion())) {
            return LegacySneakEdgePhysics.resolve(player.boundingBox(),
                    support -> usesNativeEdgeSupport(player.protocolVersion())
                            ? !world.movementEntries(support).isEmpty()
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

    public static void acceptInputPosition(NavroPlayer player, ProtocolCollisionWorld world, Vec3 accepted) {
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

    public static Vec3 collide(NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        return collideMove(player, world, movement).movement;
    }
    public static SweptMovement.MoveResult collideMove(NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        return resolve(player, world, movement, false, false).result();
    }
    public static Vec3 collideAndUpdate(NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        return collideAndUpdateMove(player, world, movement).movement;
    }
    public static SweptMovement.MoveResult collideAndUpdateMove(NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        return collideAndUpdateDetailed(player, world, movement).result();
    }

    public static ProtocolCollisionSolver.ResolvedMove collideAndUpdateDetailed(
            NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        var move = resolve(player, world, movement, true, true);
        if (!HistoricalPlayerCollisionSolver.bypassesCollisions(player.protocolVersion(), player.collisionEnabled()))
            updatePenetration(player, move.ordinaryOverlapDepth());
        return move;
    }





    public static HistoricalCollisionAdapter.Result collideHistoricalPrepared(
            NavroPlayer player, ProtocolCollisionWorld world, Box physicalBox, Vec3 preparedInput,
            HistoricalCollisionState.Value selfStackable,
            HistoricalCollisionAdapter.BlockQuery blocks,
            HistoricalCollisionAdapter.EntityQuery nativeEntities, boolean commit) {
        if (!HistoricalPlayerCollisionSolver.supports(player.protocolVersion())
                || world.world().protocolVersion() != player.protocolVersion())
            return new HistoricalCollisionAdapter.Result(false,
                    "Historical prepared caller requires matching protocol 313, 332, 340, 354, 361, 388, 389 or 390", null, List.of(), null);
        var result = world.solveHistoricalPrepared(physicalBox, preparedInput,
                stepHeight(player), player.onGround() || player.flying(), selfStackable,
                blocks, nativeEntities, commit);
        if (result.available() && commit) {
            world.collisionPhysics().commitMovement(physicalBox.stretch(
                    CollisionQuery.clamp(player.protocolVersion(), preparedInput)), result.ordinaryEntries());
            player.setMovementCollisionEntries(result.ordinaryEntries());
        }
        return result;
    }


    public static HistoricalCollisionAdapter.Result collideHistoricalPositioned(
            NavroPlayer player, ProtocolCollisionWorld world, Box physicalBox, Vec3 preparedInput,
            HistoricalCollisionState.Value selfStackable,
            HistoricalCollisionState.Value eligibleLocalIdentity,
            HistoricalCollisionAdapter.BlockQuery blocks,
            HistoricalCollisionAdapter.EntityQuery nativeEntities, boolean commit) {
        if (!HistoricalPlayerCollisionSolver.supports(player.protocolVersion())
                || world.world().protocolVersion() != player.protocolVersion())
            return new HistoricalCollisionAdapter.Result(false,
                    "Historical positioned caller requires matching protocol 313, 332, 340, 354, 361, 388, 389 or 390", null, List.of(), null);
        var result = world.solveHistoricalPositioned(physicalBox, preparedInput,
                stepHeight(player), player.onGround() || player.flying(), selfStackable,
                eligibleLocalIdentity, blocks, nativeEntities, commit);
        if (result.available() && commit) {
            world.collisionPhysics().commitMovement(physicalBox.stretch(
                    CollisionQuery.clamp(player.protocolVersion(), preparedInput)), result.ordinaryEntries());
            player.setMovementCollisionEntries(result.ordinaryEntries());
        }
        return result;
    }

    public static SweptMovement.MoveResult collideBlockPush(NavroPlayer player, ProtocolCollisionWorld world, Vec3 movement) {
        var move = resolve(player, world, movement, false, true);
        if (!HistoricalPlayerCollisionSolver.bypassesCollisions(player.protocolVersion(), player.collisionEnabled()))
            updatePenetration(player, move.ordinaryOverlapDepth());
        return move.result();
    }
    private static void updatePenetration(NavroPlayer player, float ordinaryOverlapDepth) {
        player.setCollisionPenetratingFrames(ordinaryOverlapDepth >= Box.COLLISION_EPSILON
                ? Math.min(2, player.collisionPenetratingFrames() + 1) : 0);
        player.collisionPhysics.updatePushTowardsClosestSpace(player.pushTowardsClosestSpace());
        boolean ordinaryOverlapped = HistoricalPlayerCollisionSolver.usesClosestSpaceFlag(player.protocolVersion())
                ? player.collisionPhysics.historical().actorOverlap().previousLarge() == HistoricalCollisionState.Value.TRUE
                : ordinaryOverlapDepth >= Box.COLLISION_EPSILON;
        player.collisionPhysics.requestClosestSpace(player.pushTowardsClosestSpace(), ordinaryOverlapped);
        player.collisionPhysics.finishOverlapResolution();
    }
    private static ProtocolCollisionSolver.ResolvedMove resolve(NavroPlayer player, ProtocolCollisionWorld world,
                                                                Vec3 movement, boolean commitShapes, boolean commitState) {
        int protocol = player.protocolVersion();




        if (commitState && HistoricalPlayerCollisionSolver.supports(protocol)) player.collisionPhysics.position().invalidate();
        Vec3 submitted = CollisionQuery.clamp(protocol, movement);
        Box box = player.boundingBox();
        if (HistoricalPlayerCollisionSolver.bypassesCollisions(protocol, player.collisionEnabled())) {
            if (commitShapes) player.setMovementCollisionEntries(List.of());
            return new ProtocolCollisionSolver.ResolvedMove(
                    HistoricalPlayerCollisionSolver.moveWithoutCollisions(submitted, box), 0F, null);
        }
        float step = stepHeight(player);
        Box query = LegacyCollisionSolver.supports(protocol) || HistoricalPlayerCollisionSolver.supports(protocol)
                ? box.stretch(submitted) : CollisionQuery.buildCollisionQuery(box, submitted, step);
        List<CollisionShapeEntry> entries = new ArrayList<>(world.movementEntries(query));
        if (commitShapes) player.collisionPhysics.commitMovement(query, entries);
        List<Box> collisions = new ArrayList<>(entries.size());
        for (CollisionShapeEntry entry : entries) collisions.add(entry.shape());
        List<Box> nearby = world.movementEntityShapes(query, box, false);
        for (Box shape : nearby) {
            collisions.add(shape);
            entries.add(new CollisionShapeEntry(shape, null));
        }
        if (commitShapes) player.setMovementCollisionEntries(entries);
        boolean rememberedOneWay = player.collisionPhysics.hasOneWayCollision(box, commitState);
        boolean oneWay = player.collisionPenetratingFrames() >= 2 || rememberedOneWay;
        if (HistoricalPlayerCollisionSolver.supports(protocol)) {
            var result = ProtocolCollisionSolver.solveHistoricalPlayer(protocol, submitted, box, collisions, step,
                    player.onGround() || player.flying(),
                    HistoricalPlayerCollisionSolver.suppressesOverlaps(protocol, player.collisionPhysics.historical(), oneWay),
                    stepQuery -> world.collectStepMovement(stepQuery, box),
                    candidate -> !world.movementEntries(candidate).isEmpty());
            if ((HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)) && commitState) {
                if (HistoricalPlayerCollisionSolver.usesAxisDepthState(protocol))
                    player.collisionPhysics.historical().acceptOrdinaryDepths(protocol, result.ordinaryDepths());
                else player.collisionPhysics.historical().acceptOrdinaryDepth(result.ordinaryOverlapDepth());
                player.collisionPhysics.historical().consumeNear();
            }
            return result;
        }
        Vec3 minimum = oneWay ? nearby.isEmpty() ? Vec3.ZERO : EntityCollisionPhysics.SOLID_DEPENETRATION.clone() : new Vec3(1, 1, 1);


        return ProtocolCollisionSolver.solveResolvedDetailed(protocol, submitted, box, collisions, minimum, step,
                player.onGround() || player.flying(), false,
                stepQuery -> world.collectMovement(stepQuery, box),
                candidate -> world.collectMovement(candidate, candidate).stream().anyMatch(candidate::intersects));
    }

    private static boolean usesHistoricalEdgePreparation(int protocol) {
        return LegacyCollisionSolver.supports(protocol) || usesNativeEdgeSupport(protocol);
    }

    public static boolean usesNativeEdgeSupport(int protocol) {
        return protocol == 313 || protocol == 354 || protocol == 361;
    }

 public static Vec3 maybeBackOffFromEdge(PlayerSimulation p,Vec3 v){p.syncWire();return ac.navro.anticheat.collision.Collider.maybeBackOffFromEdge(p.livePlayer,p.session.collisionWorld(),v);}
 public static SneakEdgePhysics.Result backOffFromEdge(PlayerSimulation p,Vec3 v){p.syncWire();return ac.navro.anticheat.collision.Collider.backOffFromEdge(p.livePlayer,p.session.collisionWorld(),v);}
 public static SweptMovement.MoveResult collideMove(PlayerSimulation p,Vec3 v){p.syncWire();return ac.navro.anticheat.collision.Collider.collideMove(p.livePlayer,p.session.collisionWorld(),v);}
 public static Vec3 collide(PlayerSimulation p,Vec3 v){return collideMove(p,v).movement;}
 public static SweptMovement.MoveResult collideAndUpdateMove(PlayerSimulation p,Vec3 v){p.syncWire();var r=ac.navro.anticheat.collision.Collider.collideAndUpdateMove(p.livePlayer,p.session.collisionWorld(),v);p.movementCollisionEntries=p.livePlayer.movementCollisionEntries();return r;}

}
