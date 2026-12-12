package ac.navro.anticheat.prediction;

import ac.navro.anticheat.collision.CollisionShapeEntry;
import ac.navro.anticheat.collision.HistoricalPlayerCollisionSolver;
import ac.navro.anticheat.collision.ProtocolCollisionSolver;
import ac.navro.anticheat.collision.ProtocolCollisionWorld;
import ac.navro.anticheat.collision.SneakEdgePhysics;
import ac.navro.anticheat.collision.SweptMovement;
import ac.navro.anticheat.player.data.PlayerTickState;
import ac.navro.anticheat.prediction.block.BlockEffects;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.block.StickyBlockPhysics;
import ac.navro.anticheat.prediction.data.MotionSeed;
import ac.navro.anticheat.prediction.data.VelocityCandidate;
import ac.navro.anticheat.prediction.fluid.FluidPrediction;
import ac.navro.anticheat.prediction.physics.GlidingMovement;
import ac.navro.anticheat.prediction.physics.GroundAirMovement;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.prediction.physics.RiptidePhysics;
import ac.navro.anticheat.teleport.ProtocolTeleportMotion;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;

import java.util.List;

public final class PredictionReplay {
    @FunctionalInterface
    private interface MovementFinalizer {
        Vec3 apply(
                Vec3 velocity,
                StickyBlockPhysics.GravityCorrection gravity,
                SweptMovement.MoveResult result,
                boolean horizontalCollision);
    }

    private boolean legacyClimbing(PlayerTickState snapshot, Box box) {
        var world = collisionContext(snapshot);
        String block =
                world.world()
                        .blockIdentifierAt(
                                (int) Math.floor(box.feetCenter().x),
                                (int) Math.floor(box.minY),
                                (int) Math.floor(box.feetCenter().z),
                                world.dimension(),
                                0);
        return ClimbableBlockPhysics.isLegacyClimbing(
                snapshot.trackedFlags().contains(19), snapshot.trackedFlags().contains(18), block);
    }

    private final ProtocolCollisionWorld collisionWorld;
    private PlayerTickState replayInput;
    private ProtocolCollisionWorld replayWorld;

    private ProtocolCollisionWorld collisionContext(PlayerTickState snapshot) {
        int protocol = collisionWorld.world().protocolVersion();
        if (snapshot.collisionState() == null
                || snapshot.collisionState().inputTick() != snapshot.tick())
            return (HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol))
                    ? collisionWorld.withLocalStackable(snapshot.trackedFlags().contains(37)) : collisionWorld;
        if (replayInput != snapshot) {
            replayInput = snapshot;
            replayWorld = collisionWorld.replay(snapshot.tick(), snapshot.collisionState());
            if (HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol))
                replayWorld = replayWorld.withLocalStackable(snapshot.trackedFlags().contains(37));
        }
        return replayWorld;
    }

    public PredictionReplay(ProtocolCollisionWorld collisionWorld) {
        this.collisionWorld = collisionWorld;
    }

    public CandidateResult solveCandidate(
            PlayerTickState snapshot, Vec3 requestedMovement, Vec3 maxDepenetration, boolean yxz) {
        return solveCandidate(snapshot, requestedMovement, maxDepenetration, yxz, null);
    }

    private CandidateResult solveCandidate(
            PlayerTickState snapshot,
            Vec3 requestedMovement,
            Vec3 maxDepenetration,
            boolean yxz,
            MovementFinalizer finish) {
        if (snapshot == null
                || snapshot.boundingBox() == null
                || !snapshot.boundingBox().isValid()
                || requestedMovement == null) {
            return CandidateResult.unavailable(snapshot == null ? -1 : snapshot.tick());
        }
        if (unknownFluidFrame(snapshot)) return CandidateResult.unavailable(snapshot.tick());
        Box actor = snapshot.boundingBox();
        Vec3 startVelocity = requestedMovement;
        requestedMovement =
                ac.navro.anticheat.collision.CollisionQuery.clamp(
                        collisionWorld.world().protocolVersion(), requestedMovement);
        if (HistoricalPlayerCollisionSolver.bypassesCollisions(
                collisionWorld.world().protocolVersion(), snapshot.collisionEnabled())) {
            var result = HistoricalPlayerCollisionSolver.moveWithoutCollisions(requestedMovement, actor);
            Vec3 velocity = finish == null ? applyInsideEffects(snapshot, result)
                    : applyInsideEffects(snapshot, result, finish.apply(startVelocity, null, result, false));
            return new CandidateResult(snapshot.tick(), result, 0, velocity, null);
        }
        float step =
                ac.navro.anticheat.collision.Collider.stepHeight(
                        collisionWorld.world().protocolVersion(), snapshot.wasdControlled());
        ProtocolCollisionWorld context = collisionContext(snapshot);
        SneakEdgePhysics.Result edgeVelocity = SneakEdgePhysics.unchanged(requestedMovement);
        int protocol = collisionWorld.world().protocolVersion();
        if (HistoricalPlayerCollisionSolver.usesActorCollisionGeometry(protocol)) {
            if (SneakEdgePhysics.active(protocol, null, snapshot.sneaking(), snapshot.onGround(),
                    snapshot.flag6(), snapshot.collisionEnabled())) {
                var edge = SneakEdgePhysics.resolve(actor,
                        supportBox -> context.hasEdgeSupport(supportBox, actor), requestedMovement, step);
                edgeVelocity = edge;
                requestedMovement = edge.movement();
                startVelocity = edge.applyVelocity(startVelocity);
            }
        } else if (ac.navro.anticheat.collision.Collider.usesNativeEdgeSupport(
                protocol)) {
            if (SneakEdgePhysics.active(
                    protocol, null, snapshot.sneaking(),
                    snapshot.onGround(), snapshot.flag6(), snapshot.collisionEnabled()))
                requestedMovement =
                        ac.navro.anticheat.collision.LegacySneakEdgePhysics.resolve(
                                        actor,
                                        supportBox ->
                                                !context.movementEntries(supportBox).isEmpty(),
                                        requestedMovement,
                                        step)
                                .movement();
        } else if (SneakEdgePhysics.active(
                protocol,
                snapshot.inputData()
                        .contains(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                        .SNEAK_DOWN),
                snapshot.sneaking(),
                snapshot.onGround(),
                snapshot.flag6(),
                snapshot.collisionEnabled())) {
            Box supportQuery =
                    ac.navro.anticheat.collision.CollisionQuery.buildCollisionQuery(
                            actor, requestedMovement, step);
            List<Box> support =
                    context.collectColliders(
                            context.entityCollisions(supportQuery, actor), supportQuery);
            requestedMovement =
                    MovementPhysics.usesLegacyMovement(protocol)
                            ? ac.navro.anticheat.collision.LegacySneakEdgePhysics.resolve(
                                            actor,
                                            supportBox ->
                                                    context
                                                            .collectMovement(supportBox, actor)
                                                            .stream()
                                                            .anyMatch(supportBox::intersects),
                                            requestedMovement,
                                            step)
                                    .movement()
                            : SneakEdgePhysics.resolve(actor, support, requestedMovement, step)
                                    .movement();
        }
        Box query =
                (MovementPhysics.usesLegacyMovement(collisionWorld.world().protocolVersion())
                            || ac.navro.anticheat.collision.HistoricalPlayerCollisionSolver.supports(collisionWorld.world().protocolVersion()))
                        ? actor.stretch(requestedMovement)
                        : ac.navro.anticheat.collision.CollisionQuery.buildCollisionQuery(
                                actor, requestedMovement, step);
        List<Box> collisions = context.collectMovement(query, actor);
        boolean oneWay =
                snapshot.oneWayCollision()
                        || snapshot.collisionPenetratingFrames() >= 2
                        || context.collisionPhysics().hasOneWayCollision(actor, false);
        Vec3 depenetration =
                oneWay
                        ? context.nearbyEntityShapes(actor).isEmpty()
                                ? Vec3.ZERO
                                : new Vec3(0.1F, 0.1F, 0.1F)
                        : maxDepenetration;
        var detailed =
                ac.navro.anticheat.collision.HistoricalPlayerCollisionSolver.supports(collisionWorld.world().protocolVersion())
                        ? ProtocolCollisionSolver.solveHistoricalPlayer(collisionWorld.world().protocolVersion(), requestedMovement, actor, collisions, step,
                                snapshot.onGround() || snapshot.flying(),
                                ac.navro.anticheat.collision.HistoricalPlayerCollisionSolver.suppressesOverlaps(
                                        protocol, context.collisionPhysics().historical(), oneWay),
                                stepQuery -> context.collectStepMovement(stepQuery, actor),
                                candidate -> !context.movementEntries(candidate).isEmpty())
                        : ProtocolCollisionSolver.solveResolvedDetailed(
                        collisionWorld.world().protocolVersion(),
                        requestedMovement,
                        actor,
                        collisions,
                        depenetration,
                        step,
                        snapshot.onGround() || snapshot.flying(),
                        false,
                        stepQuery -> context.collectStepMovement(stepQuery, actor),
                        candidate ->
                                context.collectMovement(candidate, candidate).stream().anyMatch(candidate::intersects));
        SweptMovement.MoveResult result = detailed.result();
        Vec3 postCollisionVelocity;
        if (finish == null) {
            Vec3 velocity = snapshot.velocity() == null ? result.movement.clone() : snapshot.velocity();
            postCollisionVelocity = applyInsideEffects(snapshot, result, edgeVelocity.applyVelocity(velocity));
        } else {
            var entries = new java.util.ArrayList<>(context.movementEntries(query));
            for (Box entity : context.movementEntityShapes(query, actor, false))
                entries.add(new CollisionShapeEntry(entity, null));
            StickyBlockPhysics.Restitution restitution;
            if (ac.navro.anticheat.prediction.block.LandingBlockPhysics.usesNativeCallbacks(
                    collisionWorld.world().protocolVersion())) {
                boolean vertical = requestedMovement.y != result.movement.y;
                boolean grounded =
                        vertical
                                ? requestedMovement.y < 0
                                : requestedMovement.y == 0 && snapshot.onGround();
                var nativeResult =
                        ac.navro.anticheat.prediction.block.LandingBlockPhysics.collide(
                                context,
                                result.aabb,
                                null,
                                startVelocity,
                                requestedMovement,
                                result.movement,
                                grounded,
                                snapshot.sneaking());
                if (!nativeResult.known()) return CandidateResult.unavailable(snapshot.tick());
                restitution = nativeResult.restitution();
            } else
                restitution =
                        StickyBlockPhysics.restitute(
                                result.aabb,
                                entries,
                                startVelocity,
                                requestedMovement,
                                result.movement,
                                requestedMovement.x != result.movement.x,
                                requestedMovement.y != result.movement.y,
                                requestedMovement.z != result.movement.z,
                                snapshot.sneaking());
            postCollisionVelocity =
                    applyInsideEffects(
                            snapshot,
                            result,
                            finish.apply(
                                    restitution.velocity(),
                                    restitution.gravityCorrection(),
                                    result,
                                    requestedMovement.x != result.movement.x
                                            || requestedMovement.z != result.movement.z));
            for (int x = (int) Math.floor(result.aabb.minX + .001D);
                    x <= (int) Math.floor(result.aabb.maxX - .001D);
                    x++)
                for (int y = (int) Math.floor(result.aabb.minY + .001D);
                        y <= (int) Math.floor(result.aabb.maxY - .001D);
                        y++)
                    for (int z = (int) Math.floor(result.aabb.minZ + .001D);
                            z <= (int) Math.floor(result.aabb.maxZ - .001D);
                            z++)
                        if (context.world()
                                .blockIdentifierAt(x, y, z, context.dimension(), 0)
                                .equals("minecraft:soul_sand"))
                            postCollisionVelocity = postCollisionVelocity.multiply(.4F, 1, .4F);
        }
        return new CandidateResult(
                snapshot.tick(),
                result,
                collisions.size(),
                postCollisionVelocity,
                detailed.historicalStepTrace());
    }

    private boolean unknownFluidFrame(PlayerTickState snapshot) {
        return collisionWorld.world().protocolVersion() == 313
                && snapshot.fluidState() != null
                && !snapshot.fluidState().liquids().modelAvailable();
    }

    private boolean knownControllerMaterials(PlayerTickState snapshot) {
        if (collisionWorld.world().protocolVersion() != 313) return true;
        var world = collisionContext(snapshot).world();
        float offset =
                snapshot.observedPosition() == null
                        ? 1.62001F
                        : snapshot.observedPosition().yOffset();
        Vec3 nativePosition = snapshot.position().up(offset);
        int x = (int) Math.floor(nativePosition.x), z = (int) Math.floor(nativePosition.z);
        return ac.navro.anticheat.prediction.fluid.HistoricalFluidQuery.controlsComplete(
                        world, x, (int) Math.floor(nativePosition.y - 1.1F), z, world.dimension())
                && ac.navro.anticheat.prediction.fluid.HistoricalFluidQuery.controlsComplete(
                        world, x, (int) Math.floor(nativePosition.y - 1.2F), z, world.dimension());
    }

    private Vec3 applyInsideEffects(PlayerTickState snapshot, SweptMovement.MoveResult result) {
        Vec3 velocity = snapshot.velocity() == null ? result.movement.clone() : snapshot.velocity();
        return applyInsideEffects(snapshot, result, velocity);
    }

    private Vec3 applyInsideEffects(
            PlayerTickState snapshot, SweptMovement.MoveResult result, Vec3 velocity) {
        List<BlockEffects.BubbleContact> bubbles =
                BlockEffects.bubbleContacts(
                        collisionWorld.world(), result.aabb, collisionWorld.dimension());
        velocity = BlockEffects.applyBubble(velocity, bubbles);
        BlockEffects.HoneyResult honey =
                BlockEffects.applyHoney(
                        velocity,
                        result.aabb.feetCenter(),
                        snapshot.dimensions().width(),
                        collisionWorld.world(),
                        result.aabb,
                        collisionWorld.dimension());
        return honey.velocity();
    }

    public CandidateResult solveGroundAir(
            PlayerTickState snapshot,
            float baseSpeed,
            float slipperiness,
            boolean soulSand,
            boolean soulSpeed,
            Integer jumpBoostAmplifier,
            Integer levitationAmplifier,
            float blockJumpFactor,
            float gravityDelta,
            int climbJumpDelay) {
        return solveGroundAir(
                snapshot,
                baseSpeed,
                slipperiness,
                soulSand,
                soulSpeed,
                jumpBoostAmplifier,
                levitationAmplifier,
                blockJumpFactor,
                gravityDelta,
                climbJumpDelay,
                null);
    }


    public record FlightInput(int buttons, boolean creative, float itemSlowdown) {}

    public CandidateResult solveGroundAir(
            PlayerTickState snapshot,
            float baseSpeed,
            float slipperiness,
            boolean soulSand,
            boolean soulSpeed,
            Integer jumpBoostAmplifier,
            Integer levitationAmplifier,
            float blockJumpFactor,
            float gravityDelta,
            int climbJumpDelay,
            FlightInput flight) {
        if (snapshot == null
                || snapshot.boundingBox() == null
                || !snapshot.boundingBox().isValid()) {
            return CandidateResult.unavailable(snapshot == null ? -1 : snapshot.tick());
        }
        if (unknownFluidFrame(snapshot) || !knownControllerMaterials(snapshot))
            return CandidateResult.unavailable(snapshot.tick());
        final int replayProtocol = collisionWorld.world().protocolVersion();
        if (MovementPhysics.usesLegacyMovement(replayProtocol)
                && (!snapshot.flying() || replayProtocol == 291)) {
            float yaw = snapshot.inputRotation() == null ? 0.0F : snapshot.inputRotation().y();
            Vec3 velocity = snapshot.velocity();
            float modifier = 1;
            if (snapshot.flying() && flight != null
                    && ac.navro.anticheat.prediction.physics.FlightPhysics.usesHistoricalFlight(replayProtocol)) {
                var raw = snapshot.input().multiply(flight.itemSlowdown());
                velocity =
                        ac.navro.anticheat.prediction.physics.FlightPhysics.applyInput(
                                velocity, raw.x, raw.z, flight.buttons(), flight.creative());
                modifier =
                        ac.navro.anticheat.prediction.physics.FlightPhysics.frictionModifier(
                                raw.x, raw.z, flight.creative());
            }
            final float flightModifier = modifier;
            final float entryY = velocity.y;
            if (!snapshot.flying()
                    && snapshot.onGround()
                    && climbJumpDelay == 0
                    && snapshot.inputData()
                            .contains(
                                    org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                            .START_JUMPING)) {
                velocity =
                        MovementPhysics.jumpFromGround(
                                replayProtocol,
                                velocity,
                                jumpBoostAmplifier,
                                snapshot.predictionSprinting(),
                                yaw);
            }
            float accelerationFriction = slipperiness;
            if (replayProtocol == 282 && snapshot.onGround()) {
                var position = MovementPhysics.frictionPosition(
                        replayProtocol, snapshot.position(), snapshot.boundingBox());
                var movementWorld = new ac.navro.anticheat.collision.PlayerCollisionWorld(collisionWorld.world());
                var surface = movementWorld.getBlockState(position, 0);
                if (surface.isAir()) surface = movementWorld.getBlockState(position.sub(0, 1, 0), 0);
                accelerationFriction = surface.isAir() ? 0.6F : surface.getFriction();
            }
            float speed =
                    snapshot.onGround()
                            ? MovementPhysics.movementSpeed(
                                    collisionWorld.world().protocolVersion(),
                                    baseSpeed,
                                    accelerationFriction,
                                    soulSand)
                            : MovementPhysics.airSpeed(
                                    collisionWorld.world().protocolVersion(),
                                    snapshot.predictionSprinting(),
                                    snapshot.flying());
            velocity =
                    MovementPhysics.moveRelative(
                            collisionWorld.world().protocolVersion(),
                            velocity,
                            snapshot.input(),
                            speed,
                            yaw);
            velocity =
                    ClimbableBlockPhysics.clampDownwardMovement(
                            collisionWorld.world().protocolVersion(),
                            velocity,
                            legacyClimbing(snapshot, snapshot.boundingBox()),
                            false,
                            snapshot.sneaking(),
                            false);
            return solveCandidate(
                    snapshot,
                    velocity,
                    new Vec3(1, 1, 1),
                    true,
                    (next, correction, result, horizontal) -> {
                        if (horizontal && legacyClimbing(snapshot, result.aabb))
                            next = new Vec3(next.x, .2F, next.z);
                        Vec3 finalVelocity =
                                GroundAirMovement.finalizeMovement(
                                        next,
                                        levitationAmplifier,
                                        StickyBlockPhysics.resolveGravityDelta(
                                                correction, gravityDelta),
                                        slipperiness,
                                        !Boolean.FALSE.equals(snapshot.gravityState()),
                                        false,
                                        flightModifier);
                        return MovementPhysics.finishFlyingMovement(
                                collisionWorld.world().protocolVersion(),
                                finalVelocity,
                                entryY,
                                snapshot.flying());
                    });
        }
        if (collisionWorld.world().protocolVersion() == 313
                || collisionWorld.world().protocolVersion() == 332
                || (collisionWorld.world().protocolVersion() == 340
                                || collisionWorld.world().protocolVersion() == 354
                                || collisionWorld.world().protocolVersion() == 361)
                        && !snapshot.flying()) {
            int protocol = collisionWorld.world().protocolVersion();
            float yaw = snapshot.inputRotation() == null ? 0.0F : snapshot.inputRotation().y();
            boolean slowFalling =
                    snapshot.effects()
                            .containsKey(ac.navro.anticheat.data.NativeIds.Effect.SLOW_FALLING);
            boolean riding =
                    (protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361)
                                    && snapshot.predictedVehicle() != 0
                            || snapshot.trackedFlags()
                                    .contains(
                                            ac.navro.anticheat.util.EntityMetadataUtil.nativeFlagId(
                                                    org.cloudburstmc.protocol.bedrock.data.entity
                                                            .EntityFlag.RIDING));
            boolean rawFallThrough =
                    snapshot.trackedFlags()
                            .contains(
                                    ac.navro.anticheat.util.EntityMetadataUtil.nativeFlagId(
                                            org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag
                                                    .DESCEND_THROUGH_BLOCK));
            boolean inScaffolding =
                    snapshot.trackedFlags()
                            .contains(
                                    ac.navro.anticheat.util.EntityMetadataUtil.nativeFlagId(
                                            org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag
                                                    .IN_SCAFFOLDING));
            boolean inOrOverScaffolding =
                    inScaffolding
                            || snapshot.trackedFlags()
                                    .contains(
                                            ac.navro.anticheat.util.EntityMetadataUtil.nativeFlagId(
                                                    org.cloudburstmc.protocol.bedrock.data.entity
                                                            .EntityFlag.OVER_SCAFFOLDING));
            final boolean fallThrough =
                    rawFallThrough
                            && ((protocol != 340 && protocol != 354 && protocol != 361)
                                    || inOrOverScaffolding);
            Vec3 velocity = snapshot.velocity();
            float modifier = 1.0F;
            if (protocol == 313 && snapshot.flying() && flight != null) {
                var raw = snapshot.input().multiply(flight.itemSlowdown());
                velocity =
                        ac.navro.anticheat.prediction.physics.FlightPhysics.applyInput(
                                velocity, raw.x, raw.z, flight.buttons(), flight.creative());
                modifier =
                        ac.navro.anticheat.prediction.physics.FlightPhysics.frictionModifier(
                                raw.x, raw.z, flight.creative());
            }
            final float flightModifier = modifier;
            final float entryY = velocity.y;
            boolean activeJump =
                    snapshot.inputData()
                                    .contains(
                                            org.cloudburstmc.protocol.bedrock.data
                                                    .PlayerAuthInputData.JUMPING)
                            || snapshot.inputData()
                                    .contains(
                                            org.cloudburstmc.protocol.bedrock.data
                                                    .PlayerAuthInputData.START_JUMPING);
            if (!snapshot.flying() && !riding && activeJump) {
                float swimAmount =
                        snapshot.fluidState() == null ? 0 : snapshot.fluidState().swimAmount();
                float nativeOffset =
                        snapshot.observedPosition() == null
                                ? 1.62001F
                                : snapshot.observedPosition().yOffset();
                boolean jumpSampleAir =
                        MovementPhysics.usesNativeSwimmingJump(protocol)
                                && snapshot.predictionSwimming()
                                && FluidPrediction.legacySwimmingSamples(
                                                collisionContext(snapshot).world(),
                                                snapshot.position().up(nativeOffset))
                                        .jumpSampleAir();


                Vec3 suppressed =
                        MovementPhysics.usesNativeSwimmingJump(protocol)
                                ? FluidPrediction.legacySwimmingJump(
                                        velocity,
                                        snapshot.predictionSwimming(),
                                        jumpSampleAir,
                                        swimAmount)
                                : null;
                boolean ladderJump =
                        (protocol == 354 || protocol == 361)
                                && legacyClimbing(snapshot, snapshot.boundingBox());
                if (suppressed != null) {
                    velocity = suppressed;
                } else if (ladderJump) {
                    velocity = new Vec3(velocity.x, .2F, velocity.z);
                } else if (protocol == 313
                        && ClimbableBlockPhysics.canAscendHistoricalScaffolding(
                                snapshot.flying(),
                                riding,
                                activeJump,
                                inScaffolding,
                                fallThrough)) {

                    velocity = new Vec3(velocity.x, .15F, velocity.z);
                } else if ((protocol != 313 || !(fallThrough && inOrOverScaffolding))
                        && snapshot.onGround()
                        && climbJumpDelay == 0
                        && snapshot.inputData()
                                .contains(
                                        org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                                .START_JUMPING)) {
                    velocity =
                            MovementPhysics.jumpFromGround(
                                    protocol,
                                    velocity,
                                    jumpBoostAmplifier,
                                    snapshot.predictionSprinting(),
                                    yaw);
                }
            }
            float speed =
                    snapshot.onGround()
                            ? MovementPhysics.movementSpeed(
                                    protocol, baseSpeed, slipperiness, soulSand)
                            : MovementPhysics.airSpeed(
                                    protocol, snapshot.predictionSprinting(), snapshot.flying());
            velocity =
                    MovementPhysics.moveRelative(protocol, velocity, snapshot.input(), speed, yaw);
            velocity =
                    ClimbableBlockPhysics.clampDownwardMovement(
                            protocol,
                            velocity,
                            legacyClimbing(snapshot, snapshot.boundingBox()),
                            false,
                            snapshot.sneaking(),
                            false);


            return solveCandidate(
                    snapshot,
                    velocity,
                    new Vec3(1, 1, 1),
                    true,
                    (next, correction, result, horizontal) -> {
                        if (horizontal && legacyClimbing(snapshot, result.aabb))
                            next = new Vec3(next.x, .2F, next.z);
                        Vec3 finalVelocity =
                                GroundAirMovement.finalizeMovement(
                                        next,
                                        levitationAmplifier,
                                        StickyBlockPhysics.resolveGravityDelta(
                                                correction,
                                                !(next.y >= 0) && slowFalling ? -.01F : -.08F),
                                        slipperiness,
                                        !Boolean.FALSE.equals(snapshot.gravityState()),
                                        fallThrough,
                                        flightModifier);
                        return MovementPhysics.finishFlyingMovement(
                                protocol, finalVelocity, entryY, snapshot.flying());
                    });
        }
        Vec3 velocity =
                GroundAirMovement.jump(
                        replayProtocol,
                        snapshot.velocity(),
                        snapshot.flying(),
                        snapshot.onGround(),
                        snapshot.inputData()
                                .contains(
                                        org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                                .START_JUMPING),
                        climbJumpDelay,
                        blockJumpFactor,
                        jumpBoostAmplifier,
                        snapshot.predictionSprinting(),
                        snapshot.inputRotation() == null ? 0.0F : snapshot.inputRotation().y());
        boolean riding =
                snapshot.predictedVehicle() != 0
                        || snapshot.trackedFlags()
                                .contains(
                                        ac.navro.anticheat.util.EntityMetadataUtil.nativeFlagId(
                                                org.cloudburstmc.protocol.bedrock.data.entity
                                                        .EntityFlag.RIDING));
        boolean reviewedGroundScalar =
                MovementPhysics.usesNativeGroundSpeedRounding(replayProtocol)
                        && snapshot.onGround()
                        && !snapshot.flying()
                        && !riding;
        if (!reviewedGroundScalar
                && ((replayProtocol != 408 && replayProtocol != 440 && replayProtocol != 475)
                        || snapshot.flying() && replayProtocol != 408
                        || riding && (replayProtocol == 440 || replayProtocol == 475))) {
            velocity =
                    GroundAirMovement.travel(
                            velocity,
                            snapshot.input(),
                            baseSpeed,
                            slipperiness,
                            snapshot.onGround(),
                            snapshot.predictionSprinting(),
                            soulSand,
                            soulSpeed,
                            snapshot.inputRotation() == null ? 0.0F : snapshot.inputRotation().y());
        } else {
            velocity =
                    GroundAirMovement.travel(
                            replayProtocol,
                            velocity,
                            snapshot.input(),
                            baseSpeed,
                            slipperiness,
                            snapshot.onGround(),
                            snapshot.predictionSprinting(),
                            soulSand,
                            soulSpeed,
                            snapshot.inputRotation() == null ? 0.0F : snapshot.inputRotation().y());
        }
        velocity =
                GroundAirMovement.finalizeMovement(
                        velocity, levitationAmplifier, gravityDelta, slipperiness);
        return solveCandidate(snapshot, velocity, new Vec3(1, 1, 1), true);
    }





    public enum KnownLiquidJumpBranch {
        ORDINARY,
        REDUX,
        UNKNOWN
    }








    public CandidateResult solveWaterFromInput(
            PlayerTickState snapshot,
            KnownLiquidJumpBranch jumpBranch,
            int depthLevel,
            float movementSpeed,
            float underwaterSpeed,
            float swimMultiplier,
            float waterDrag) {
        if (snapshot == null) return CandidateResult.unavailable(-1);
        var fluid = snapshot.fluidState();
        if (collisionWorld.world().protocolVersion() != 291
                || fluid == null
                || snapshot.velocity() == null
                || snapshot.position() == null
                || snapshot.input() == null
                || snapshot.boundingBox() == null
                || !snapshot.boundingBox().isValid()
                || snapshot.playMode()
                        != org.cloudburstmc.protocol.bedrock.data.ClientPlayMode.NORMAL
                || snapshot.flying()
                || snapshot.rawFlying()
                || snapshot.gliding()
                || snapshot.predictedVehicle() != 0
                || snapshot.trackedFlags()
                        .contains(
                                ac.navro.anticheat.util.EntityMetadataUtil.nativeFlagId(
                                        org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag
                                                .RIDING))
                || snapshot.trackedFlags()
                        .contains(
                                ac.navro.anticheat.util.EntityMetadataUtil.nativeFlagId(
                                        org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag
                                                .CAN_SWIM))
                || !fluid.wasInWater()
                || !fluid.waterTravel()
                || fluid.liquids().selectedType() != ac.navro.anticheat.data.FluidState.Type.WATER
                || !fluid.liquids().water().touching()
                || fluid.liquids().lava().touching()
                || !Float.isFinite(fluid.swimAmount())
                || !knownWaterInputMaterials(snapshot)) {
            return CandidateResult.unavailable(snapshot.tick());
        }
        boolean jumping =
                snapshot.inputData()
                                .contains(
                                        org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                                .JUMPING)
                        || snapshot.inputData()
                                .contains(
                                        org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                                .START_JUMPING)
                        || snapshot.inputData()
                                .contains(
                                        org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                                .AUTO_JUMPING_IN_WATER);
        boolean wantDownSlow =
                snapshot.inputData()
                        .contains(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                        .WANT_DOWN_SLOW);
        boolean wantDown =
                wantDownSlow
                        || snapshot.inputData()
                                .contains(
                                        org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                                .WANT_DOWN);
        Vec3 velocity =
                FluidPrediction.prepareVelocity(
                        snapshot.velocity(),
                        fluid.liquids().selectedPush(),
                        false,
                        true,
                        false,
                        wantDown);
        if (jumping) {


            if (jumpBranch != KnownLiquidJumpBranch.ORDINARY)
                return CandidateResult.unavailable(snapshot.tick());
            float nativeOffset =
                    snapshot.observedPosition() == null
                            ? 1.62001F
                            : snapshot.observedPosition().yOffset();
            var samples =
                    FluidPrediction.legacySwimmingSamples(
                            collisionContext(snapshot).world(),
                            snapshot.position().up(nativeOffset));
            Vec3 suppressed =
                    FluidPrediction.legacySwimmingJump(
                            velocity,
                            snapshot.predictionSwimming(),
                            samples.jumpSampleAir(),
                            fluid.swimAmount());
            velocity =
                    suppressed == null
                            ? FluidPrediction.liquidJump(velocity, true, false, true, false)
                            : suppressed;
        }
        float yaw = snapshot.inputRotation() == null ? 0 : snapshot.inputRotation().y();
        return solveNativeWaterTravel(
                snapshot,
                velocity,
                depthLevel,
                movementSpeed,
                underwaterSpeed,
                swimMultiplier,
                waterDrag,
                jumping,
                wantDownSlow,
                yaw);
    }

    private boolean knownWaterInputMaterials(PlayerTickState snapshot) {
        var world = collisionContext(snapshot).world();
        Box box = snapshot.fluidState().inputBox();
        if (!box.isValid()) return false;
        if (unknownFluidFrame(snapshot)) return false;

        Box region = box.expand(1);
        for (int x = (int) Math.floor(region.minX); x <= (int) Math.ceil(region.maxX); x++)
            for (int y = (int) Math.floor(region.minY); y <= (int) Math.ceil(region.maxY); y++)
                for (int z = (int) Math.floor(region.minZ); z <= (int) Math.ceil(region.maxZ); z++)
                    if (!knownWaterMaterial(world, x, y, z)) return false;
        float offset =
                snapshot.observedPosition() == null
                        ? 1.62001F
                        : snapshot.observedPosition().yOffset();
        Vec3 nativePosition = snapshot.position().up(offset);
        return knownWaterMaterial(
                        world,
                        (int) Math.floor(nativePosition.x),
                        (int) Math.floor(nativePosition.y - 1.1F),
                        (int) Math.floor(nativePosition.z))
                && knownWaterMaterial(
                        world,
                        (int) Math.floor(nativePosition.x),
                        (int) Math.floor(nativePosition.y - 1.2F),
                        (int) Math.floor(nativePosition.z));
    }

    private static boolean knownWaterMaterial(
            ac.navro.anticheat.compensated.world.CompensatedWorld world, int x, int y, int z) {
        if (world.protocolVersion() == 313)
            return ac.navro.anticheat.prediction.fluid.HistoricalFluidQuery.controlsComplete(
                    world, x, y, z, world.dimension());
        var chunk = world.chunk(x >> 4, z >> 4, world.dimension());
        return chunk != null
                && y >= world.getMinY()
                && y < world.getHeightY()
                && chunk.isSectionKnown((y - world.getMinY()) >> 4)
                && !world.blockIdentifierAt(x, y, z, world.dimension(), 0).isEmpty()
                && !world.blockIdentifierAt(x, y, z, world.dimension(), 1).isEmpty();
    }






    public CandidateResult solveWater(
            PlayerTickState snapshot,
            int depthLevel,
            float movementSpeed,
            float underwaterSpeed,
            float swimMultiplier,
            float waterDrag,
            boolean jumping,
            boolean breathingLiquid,
            boolean breathingAir,
            boolean wantDownSlow,
            float yaw) {
        if (snapshot == null) return CandidateResult.unavailable(-1);
        if (MovementPhysics.usesNativeFluidTravel(collisionWorld.world().protocolVersion())) {
            return solveNativeWaterTravel(
                    snapshot,
                    snapshot.velocity(),
                    depthLevel,
                    movementSpeed,
                    underwaterSpeed,
                    swimMultiplier,
                    waterDrag,
                    jumping,
                    wantDownSlow,
                    yaw);
        }
        FluidPrediction.WaterParameters parameters =
                FluidPrediction.waterParameters(
                        depthLevel,
                        snapshot.onGround(),
                        movementSpeed,
                        underwaterSpeed,
                        swimMultiplier,
                        snapshot.predictionSprinting(),
                        waterDrag);
        Vec3 velocity =
                FluidPrediction.moveRelative(
                        snapshot.velocity(), snapshot.input(), parameters.strength(), yaw);
        Vec3 view =
                snapshot.inputRotation() == null
                        ? null
                        : ac.navro.anticheat.util.MathUtil.getRotationVector(
                                snapshot.inputRotation().x(), snapshot.inputRotation().y());
        velocity =
                FluidPrediction.swimControl(
                        velocity,
                        view == null ? 0 : view.y,
                        snapshot.predictionSwimming(),
                        jumping,
                        snapshot.flying(),
                        breathingLiquid,
                        breathingAir,
                        wantDownSlow);
        velocity =
                new Vec3(
                        velocity.x * parameters.horizontalDrag(),
                        velocity.y * 0.8F,
                        velocity.z * parameters.horizontalDrag());
        return solveCandidate(snapshot, velocity, new Vec3(1, 1, 1), true);
    }

    private CandidateResult solveNativeWaterTravel(
            PlayerTickState snapshot,
            Vec3 velocityBeforeTravel,
            int depthLevel,
            float movementSpeed,
            float underwaterSpeed,
            float swimMultiplier,
            float waterDrag,
            boolean jumping,
            boolean wantDownSlow,
            float yaw) {
        if (unknownFluidFrame(snapshot) || !knownControllerMaterials(snapshot))
            return CandidateResult.unavailable(snapshot.tick());
        var parameters =
                MovementPhysics.waterParameters(
                        collisionWorld.world().protocolVersion(),
                        depthLevel,
                        snapshot.onGround(),
                        movementSpeed,
                        underwaterSpeed,
                        swimMultiplier,
                        snapshot.predictionSprinting(),
                        Float.isFinite(waterDrag) ? waterDrag : .8F);
        float pitch = snapshot.inputRotation() == null ? 0 : snapshot.inputRotation().x();
        float previousPitch =
                snapshot.previousInputRotation() == null
                        ? pitch
                        : snapshot.previousInputRotation().x();
        float targetY =
                MovementPhysics.swimTargetY(
                        collisionWorld.world().protocolVersion(), previousPitch, pitch);
        float nativeOffset =
                snapshot.observedPosition() == null
                        ? 1.62001F
                        : snapshot.observedPosition().yOffset();
        var samples =
                FluidPrediction.legacySwimmingSamples(
                        collisionContext(snapshot).world(), snapshot.position().up(nativeOffset));
        Vec3 velocity =
                collisionWorld.world().protocolVersion() == 313
                        ? FluidPrediction.swimControl(
                                313,
                                velocityBeforeTravel,
                                targetY,
                                snapshot.predictionSwimming(),
                                jumping && !snapshot.flying(),
                                snapshot.rawFlying(),
                                snapshot.flying(),
                                samples.lowerLiquid(),
                                samples.surfaceAir(),
                                wantDownSlow)
                        : FluidPrediction.swimControl(
                                collisionWorld.world().protocolVersion(),
                                velocityBeforeTravel,
                                targetY,
                                snapshot.predictionSwimming(),
                                jumping,
                                snapshot.flying(),
                                samples.lowerLiquid(),
                                samples.surfaceAir(),
                                wantDownSlow);
        velocity =
                MovementPhysics.moveRelative(
                        collisionWorld.world().protocolVersion(),
                        velocity,
                        snapshot.input(),
                        parameters.strength(),
                        yaw);
        return solveCandidate(
                snapshot,
                velocity,
                new Vec3(1, 1, 1),
                true,
                (next, correction, result, horizontal) ->
                        MovementPhysics.finalizeWater(
                                collisionWorld.world().protocolVersion(),
                                next,
                                parameters.horizontalDrag(),
                                snapshot.predictionSwimming()));
    }

    public CandidateResult solveLava(
            PlayerTickState snapshot,
            float lavaSpeed,
            boolean climbing,
            boolean sneaking,
            boolean climbHaltAtFeet,
            float yaw) {
        if (snapshot == null) return CandidateResult.unavailable(-1);
        if (MovementPhysics.usesNativeFluidTravel(collisionWorld.world().protocolVersion())) {
            Vec3 velocity =
                    MovementPhysics.moveRelative(
                            collisionWorld.world().protocolVersion(),
                            snapshot.velocity(),
                            snapshot.input(),
                            MovementPhysics.lavaSpeed(
                                    collisionWorld.world().protocolVersion(), 0.02F),
                            yaw);
            return solveCandidate(
                    snapshot,
                    velocity,
                    new Vec3(1, 1, 1),
                    true,
                    (next, correction, result, horizontal) ->
                            MovementPhysics.finalizeLava(
                                    collisionWorld.world().protocolVersion(), next));
        }
        Vec3 velocity =
                FluidPrediction.moveRelative(snapshot.velocity(), snapshot.input(), lavaSpeed, yaw);
        velocity =
                new Vec3(
                        velocity.x,
                        FluidPrediction.lavaClimbVelocity(
                                velocity.y, climbing, sneaking, climbHaltAtFeet),
                        velocity.z);
        velocity = new Vec3(velocity.x * 0.5F, velocity.y, velocity.z * 0.5F);
        return solveCandidate(snapshot, velocity, new Vec3(1, 1, 1), true);
    }

    public CandidateResult solveGliding(
            PlayerTickState snapshot, PlayerTickState previous, float gravity) {
        return solveGliding(snapshot, previous, gravity, gravity == 0.01F);
    }


    public CandidateResult solveGliding(
            PlayerTickState snapshot,
            PlayerTickState previous,
            float gravity,
            boolean slowFalling) {
        if (snapshot == null || previous == null || !snapshot.gliding()) {
            return CandidateResult.unavailable(snapshot == null ? -1 : snapshot.tick());
        }
        float pitch = snapshot.inputRotation() == null ? 0 : snapshot.inputRotation().x();
        float yaw = snapshot.inputRotation() == null ? 0 : snapshot.inputRotation().y();
        float previousPitch =
                previous.inputRotation() == null ? pitch : previous.inputRotation().x();
        float previousYaw = previous.inputRotation() == null ? yaw : previous.inputRotation().y();
        Vec3 velocity =
                GlidingMovement.travel(
                        collisionWorld.world().protocolVersion(),
                        snapshot.velocity(),
                        previousPitch,
                        pitch,
                        previousYaw,
                        yaw,
                        gravity,
                        snapshot.glideBoostTicks(),
                        slowFalling);
        if (collisionWorld.world().protocolVersion() == 291) {

            return solveCandidate(
                    snapshot,
                    velocity,
                    new Vec3(1, 1, 1),
                    true,
                    (next, correction, result, horizontal) ->
                            MovementPhysics.finishFlyingMovement(
                                    collisionWorld.world().protocolVersion(),
                                    next,
                                    snapshot.velocity().y,
                                    snapshot.flying()));
        }
        return solveCandidate(snapshot, velocity, new Vec3(1, 1, 1), true);
    }

    public CandidateResult solveRiptide(
            PlayerTickState snapshot, int riptideLevel, boolean wasInWater, boolean headInWater) {
        if (snapshot == null || riptideLevel <= 0)
            return CandidateResult.unavailable(snapshot == null ? -1 : snapshot.tick());
        float pitch = snapshot.inputRotation() == null ? 0 : snapshot.inputRotation().x();
        float yaw = snapshot.inputRotation() == null ? 0 : snapshot.inputRotation().y();
        Vec3 velocity =
                RiptidePhysics.replayImpulse(
                        snapshot.velocity(),
                        pitch,
                        yaw,
                        riptideLevel,
                        snapshot.onGround(),
                        wasInWater,
                        headInWater);
        return solveCandidate(snapshot, velocity, new Vec3(1, 1, 1), true);
    }

    public Selection selectCandidate(
            PlayerTickState snapshot, List<VelocityCandidate> candidates, Vec3 maxDepenetration) {
        if (snapshot == null || candidates == null || candidates.isEmpty()) {
            return new Selection(
                    snapshot == null ? -1 : snapshot.tick(), null, Double.POSITIVE_INFINITY);
        }
        VelocityCandidate best = null;
        CandidateResult bestResult = null;
        float closest = Float.POSITIVE_INFINITY;
        for (VelocityCandidate candidate : candidates) {
            CandidateResult result =
                    solveCandidate(snapshot, candidate.velocity(), maxDepenetration, true);
            if (!result.available()) continue;
            Vec3 feet = result.result().aabb.feetCenter();
            float distance = wireResidualSquared(snapshot, feet, candidate.yOffset());
            boolean horizontal =
                    !ac.navro.anticheat.util.MathUtil.equal(
                                    result.result().movement.x, candidate.velocity().x)
                            || !ac.navro.anticheat.util.MathUtil.equal(
                                    result.result().movement.z, candidate.velocity().z);
            boolean vertical = result.result().movement.y != candidate.velocity().y;
            if (horizontal != snapshot.horizontalCollision()) distance += 1.0E-6F;
            if (vertical != snapshot.verticalCollision()) distance += 1.0E-6F;
            if (distance < closest) {
                closest = distance;
                best = candidate;
                bestResult = result;
            }
        }
        return new Selection(
                snapshot.tick(),
                bestResult == null ? null : new SelectedCandidate(best, bestResult),
                closest);
    }

    public Selection selectWithMotionSeeds(
            PlayerTickState snapshot,
            List<MotionSeed> seeds,
            float yOffset,
            Vec3 maxDepenetration) {
        return selectWithMotionSeeds(snapshot, seeds, List.of(), yOffset, maxDepenetration);
    }

    public Selection selectWithMotionSeeds(
            PlayerTickState snapshot,
            List<MotionSeed> seeds,
            List<ProtocolTeleportMotion> teleportSeeds,
            float yOffset,
            Vec3 maxDepenetration) {
        if (snapshot == null) return new Selection(-1, null, Double.POSITIVE_INFINITY);
        List<VelocityCandidate> candidates = new java.util.ArrayList<>();
        if (snapshot.velocity() != null)
            candidates.add(new VelocityCandidate("NORMAL", snapshot.velocity(), yOffset));
        if (seeds != null)
            for (MotionSeed seed : seeds) {
                if (seed != null && seed.velocity() != null) {
                    addDistinct(
                            candidates,
                            new VelocityCandidate(seed.source(), seed.velocity(), yOffset));
                }
            }
        if (teleportSeeds != null)
            for (ProtocolTeleportMotion seed : teleportSeeds) {
                if (seed == null) continue;
                for (Vec3 velocity : seed.velocitiesForTick(snapshot.tick())) {
                    addDistinct(candidates, new VelocityCandidate("TELEPORT", velocity, yOffset));
                }
            }
        return selectCandidate(snapshot, candidates, maxDepenetration);
    }

    private static void addDistinct(
            List<VelocityCandidate> candidates, VelocityCandidate candidate) {
        for (VelocityCandidate existing : candidates) {
            if (candidate.velocity().squaredDistanceTo(existing.velocity()) <= 1.0E-12F) return;
        }
        candidates.add(candidate);
    }

    private static float wireResidualSquared(PlayerTickState snapshot, Vec3 feet, float yOffset) {
        if (snapshot.inputPosition() == null || feet == null) return Float.POSITIVE_INFINITY;
        ac.navro.anticheat.data.input.InputPosition observation = snapshot.observedPosition();
        if (observation == null)
            observation =
                    new ac.navro.anticheat.data.input.InputPosition(
                            snapshot.inputPosition().x(),
                            snapshot.inputPosition().y(),
                            snapshot.inputPosition().z(),
                            yOffset);
        return observation.residual(feet).lengthSquared();
    }

    public record CandidateResult(
            long tick,
            SweptMovement.MoveResult result,
            int collisionCount,
            Vec3 postCollisionVelocity,
            ac.navro.anticheat.collision.LegacyCollisionSolver.StepTrace historicalStepTrace) {
        public CandidateResult(
                long tick,
                SweptMovement.MoveResult result,
                int collisionCount,
                Vec3 postCollisionVelocity) {
            this(tick, result, collisionCount, postCollisionVelocity, null);
        }

        public boolean available() {
            return result != null;
        }

        static CandidateResult unavailable(long tick) {
            return new CandidateResult(tick, null, 0, null);
        }
    }

    public record VelocityCandidate(String type, Vec3 velocity, float yOffset) {}

    public record SelectedCandidate(VelocityCandidate candidate, CandidateResult result) {}

    public record Selection(long tick, SelectedCandidate selected, double distanceSquared) {}
}
