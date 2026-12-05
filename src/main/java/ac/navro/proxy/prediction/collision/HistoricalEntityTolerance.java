package ac.navro.proxy.prediction.collision;

import ac.navro.anticheat.collision.CollisionQuery;
import ac.navro.anticheat.collision.ProtocolCollisionSolver;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.state.PredictionContext;
import ac.navro.proxy.network.session.SessionState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class HistoricalEntityTolerance {
    private HistoricalEntityTolerance() { }

    public record Result(Map<Long, Box> boxes, float offset, Vec3 position, Vec3 velocity,
                         Vec3 movement, boolean horizontal, boolean vertical, boolean grounded) {
        public Result {
            boxes = Map.copyOf(boxes);
            position = position.clone();
            velocity = velocity.clone();
            movement = movement.clone();
        }
        @Override public Vec3 position() { return position.clone(); }
        @Override public Vec3 velocity() { return velocity.clone(); }
        @Override public Vec3 movement() { return movement.clone(); }
    }

    public static Result evaluate(SessionState session, PredictionContext player) {
        Box start = player.predictionStartBoundingBox;
        Vec3 submitted = player.beforeCollision;
        if (player.collisionPhysics.pushedByBlock() || start == null || !start.isValid()
                || !finite(submitted)) return null;

        float step = Collider.stepHeight(session.player().protocolVersion(), session.player().wasdControlled());
        Box query = session.player().protocolVersion() == 291 ? start.stretch(submitted)
                : CollisionQuery.buildCollisionQuery(start, submitted, step);
        Box entityQuery = start.expand(2.0F);
        var physics = player.collisionPhysics;
        List<EntityCollisionPhysics.Actor> actors = physics.actors();
        if (actors.isEmpty()) return null;

        long ridingId = session.player().vehicleData == null ? Long.MIN_VALUE
                : session.player().vehicleData.vehicleRuntimeId;
        List<Map<Long, Box>> candidateSets = EntityCollisionHistory.candidateSets(actors, query, entityQuery,
                ridingId, session.world().dimension(), session.player().stackable());
        if (candidateSets.isEmpty()) return null;
        var blockEntries = session.collisionWorld().movementEntries(query);
        List<Box> blocks = blockEntries.stream().map(CollisionShapeEntry::shape).toList();

        boolean oneWay = session.player().collisionPenetratingFrames() >= 2
                || physics.hasOneWayCollision(start, false);
        var bare = ProtocolCollisionSolver.solveResolvedDetailed(session.player().protocolVersion(), submitted.clone(), start, blocks,
                oneWay ? Vec3.ZERO.clone() : new Vec3(1, 1, 1), step,
                player.collisionStartOnGround || session.player().flying(), physics.resolveAcceptedOverlaps(),
                stepQuery -> shapesWithEntities(session, stepQuery, List.of()),
                candidate -> !shapesWithEntities(session, candidate, List.of()).isEmpty());
        boolean baselineContact = bare.result().movement.squaredDistanceTo(player.afterCollision) > 1.0E-12F;
        Result best = null;
        for (Map<Long, Box> candidateSet : candidateSets) {
            List<Box> shapes = new ArrayList<>(blocks.size() + actors.size());
            List<Box> candidateEntities = new ArrayList<>();
            shapes.addAll(blocks);
            var entries = new ArrayList<CollisionShapeEntry>(blockEntries);
            int nearbyEntities = 0;
            for (var actor : actors) {
                if (actor.runtimeId() == ridingId || actor.dimension() != session.world().dimension()
                        || !EntityCollisionPhysics.canCollide(actor, session.player().stackable(), false)) continue;
                Box shape = candidateSet.getOrDefault(actor.runtimeId(), actor.current());
                if (shape == null || !shape.isValid() || !entityQuery.intersects(shape)) continue;
                if (actor.fallingBlock() && shape.maxY > start.minY) continue;
                shapes.add(shape);
                candidateEntities.add(shape);
                entries.add(new CollisionShapeEntry(shape, null));
                nearbyEntities++;
            }
            Vec3 maxDepenetration = oneWay
                    ? nearbyEntities == 0 ? Vec3.ZERO.clone() : EntityCollisionPhysics.SOLID_DEPENETRATION.clone()
                    : new Vec3(1, 1, 1);
            var solved = ProtocolCollisionSolver.solveResolvedDetailed(session.player().protocolVersion(), submitted.clone(), start, shapes,
                    maxDepenetration, step, player.collisionStartOnGround || session.player().flying(),
                    physics.resolveAcceptedOverlaps(),
                    stepQuery -> shapesWithEntities(session, stepQuery, candidateEntities),
                    candidate -> !shapesWithEntities(session, candidate, candidateEntities).isEmpty());

            if (!baselineContact && bare.result().movement.squaredDistanceTo(solved.result().movement) <= 1.0E-12F)
                continue;
            var finish = ac.navro.proxy.prediction.physics.GroundAirCollisionReplay.finish(player,
                    solved.result().aabb, submitted, solved.result().movement, entries);
            if (finish == null) continue;
            Vec3 candidateVelocity = finish.velocity();
            Vec3 actualVelocity = player.unvalidatedTickEnd;
            float error = !player.wire.hasClientVelocity() ? 0 : Math.max(Math.abs(actualVelocity.x - candidateVelocity.x),
                    Math.max(Math.abs(actualVelocity.y - candidateVelocity.y),
                            Math.abs(actualVelocity.z - candidateVelocity.z)));
            Vec3 candidatePosition = solved.result().aabb.feetCenter();
            error = Math.max(error, player.wire.physicalInputPositionResidual(candidatePosition).length());
            if (Float.isFinite(error) && reasonable(candidatePosition) && reasonable(candidateVelocity)
                    && (best == null || error < best.offset())) {
                best = new Result(candidateSet, error, candidatePosition, candidateVelocity,
                        solved.result().movement, finish.horizontal(), finish.vertical(), finish.grounded());
            }
        }
        return best;
    }

    private static List<Box> shapesWithEntities(SessionState session, Box query, List<Box> entities) {
        var result = new ArrayList<Box>();
        for (var entry : session.collisionWorld().movementEntries(query)) result.add(entry.shape());
        for (Box entity : entities) if (query.intersects(entity)) result.add(entity);
        return result;
    }

    private static boolean finite(Vec3 value) {
        return value != null && Float.isFinite(value.x) && Float.isFinite(value.y) && Float.isFinite(value.z);
    }

    private static boolean reasonable(Vec3 value) {
        return finite(value) && Math.abs(value.x) <= 33554432.0F
                && Math.abs(value.y) <= 33554432.0F && Math.abs(value.z) <= 33554432.0F;
    }
}
