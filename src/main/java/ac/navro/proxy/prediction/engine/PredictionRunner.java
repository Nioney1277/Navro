package ac.navro.proxy.prediction.engine;

import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.collision.Collider;
import ac.navro.proxy.prediction.collision.CollisionPhysicsState;
import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.prediction.collision.ScaffoldingCollision;
import ac.navro.proxy.common.data.NativeIds;
import ac.navro.proxy.common.data.input.PredictionData;
import ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics;
import ac.navro.proxy.prediction.environment.ClimbableBlockPhysics;
import ac.navro.proxy.prediction.environment.FluidMovement;
import ac.navro.proxy.prediction.physics.RiptidePhysics;
import ac.navro.proxy.prediction.state.GlidingState;
import ac.navro.proxy.prediction.state.PredictionContext;
import ac.navro.proxy.prediction.state.PredictionSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

public class PredictionRunner {
    private final PredictionContext player;

    public PredictionRunner(final PredictionContext player) {
        this.player = player;
    }

    public void run() {
        run(player.tick, null);
    }

    public void run(final long inputTick,
                    final CollisionPhysicsState.Snapshot replayFrame) {
        var start = player.wire.protocolVersion() == 313 ? PredictionSnapshot.capture(player) : null;
        try {
            if (MissingInputPrediction.needed(player)) {
                MissingInputPrediction.run(player, inputTick, replayFrame, this::runWithSprintUncertainty);
            } else {
                runWithSprintUncertainty(inputTick, replayFrame);
            }
        } catch (ac.navro.proxy.prediction.environment.FluidModelUnavailable unknown) {
            if (start != null) start.restore(player);
            player.session.fluidState().markUnavailable(unknown.result());
            player.fluidPrediction.load(player.session.fluidState());
            throw unknown;
        }
    }

    private void runWithSprintUncertainty(final long inputTick,
                                         final CollisionPhysicsState.Snapshot replayFrame) {
        var uncertainty = player.vehicleData == null && !player.wire.isMovementExempted()
                ? player.wire.sprintUncertainty() : null;
        var start = uncertainty == null ? null : PredictionSnapshot.capture(player);
        boolean primarySprinting = player.wire.predictionSprinting();
        runTick(inputTick, replayFrame);
        if (start == null) return;

        boolean primaryMatches = matchesInput();
        if (primaryMatches && primarySprinting == uncertainty.preferred()) {
            player.wire.acceptPredictionSprinting(primarySprinting);
            player.wire.finishSprintUncertaintyTick();
            return;
        }
        var primary = PredictionSnapshot.capture(player);
        var collisions = player.collisionPhysics.snapshot();
        boolean alternative = uncertainty.alternative(primarySprinting);
        start.restore(player);
        player.wire.snapshotPredictionMovementState(alternative, player.wire.predictionSwimming());
        runTick(inputTick, collisions);
        if (matchesInput() && (!primaryMatches || alternative == uncertainty.preferred())) {
            player.wire.acceptPredictionSprinting(alternative);
            if (player.wire.worldDiagnostics() != null) player.wire.worldDiagnostics().event(
                    "sprint_uncertainty_selected", WorldCollisionDiagnostics.fields(
                            "sprinting", alternative, "remainingTicks", uncertainty.remainingTicks()));
        } else {
            primary.restore(player);
            if (primaryMatches) player.wire.acceptPredictionSprinting(primarySprinting);
            else player.wire.endSprintUncertainty();
        }
        player.wire.finishSprintUncertaintyTick();
    }

    private boolean matchesInput() {
        float error = Math.max(player.inputPositionDistance(player.position),
                player.wire.hasClientVelocity() ? player.velocity.distanceTo(player.unvalidatedTickEnd) : 0);
        return Float.isFinite(error) && error < player.maxOffset
                && (!player.wire.hasClientCollisionFlags()
                    || player.horizontalCollision == player.hasInput(PlayerAuthInputData.HORIZONTAL_COLLISION)
                    && player.verticalCollision == player.hasInput(PlayerAuthInputData.VERTICAL_COLLISION));
    }

    private void runTick(final long inputTick,
                         final CollisionPhysicsState.Snapshot replayFrame) {

        player.collisionStartVelocity = null;
        player.collisionAirSlipperiness = Float.NaN;
        player.collisionStartSlowed = false;
        player.predictionStartBoundingBox = player.boundingBox.clone();
        player.collisionPhysics.begin(player.session.world(), player.session.entities(), inputTick, replayFrame);
        player.bounceGravityCorrection = null;
        player.movementCollisionEntries = List.of();
        player.prepareClosestSpace();
        player.riptideTickStartState = RiptidePhysics.snapshot(player);
        player.riptideWasInWater = player.fluidPrediction.wasInWater;
        FluidMovement.prepare(player);
        ClimbableBlockPhysics.refreshFlags(player);
        ScaffoldingCollision.prepareInput(player);
        if (player.climbJumpDelay > 0) --player.climbJumpDelay;
        GlidingState.filterInvalidState(player);
        RiptidePhysics.prepare(player);
        if (player.thisTickSpinAttack) {
            FluidMovement.sampleTravelLiquids(player,
                    null);
        }
        if (!this.findBestTickStartVelocity(inputTick)) {
            FluidMovement.finishInput(player);
            return;
        }

        new PlayerTicker(player).tick();
        collectInsideOneWayBlocks();
        player.finishShulkerPush();
        player.predictionResult = new PredictionData(player.beforeCollision.clone(), player.afterCollision.clone(), player.velocity.clone());
        player.lastTickFinalVelocity = player.velocity.clone();
        FluidMovement.finishInput(player);
    }

    private void collectInsideOneWayBlocks() {

        final var box = player.boundingBox;
        for (int x = (int) Math.floor(box.minX); x <= (int) Math.floor(Math.nextDown(box.maxX)); x++) {
            for (int y = (int) Math.floor(box.minY); y <= (int) Math.floor(Math.nextDown(box.maxY)); y++) {
                for (int z = (int) Math.floor(box.minZ); z <= (int) Math.floor(Math.nextDown(box.maxZ)); z++) {
                    final var state = player.compensatedWorld.getBlockState(x, y, z, 0);
                    if (state.nativeId() == NativeIds.BlockID.SCAFFOLDING
                            || state.getNetworkState().is("minecraft:scaffolding")) {
                        player.collisionPhysics.addInsideOneWay(new ac.navro.anticheat.util.math.Box(
                                x, y, z, x + 1, y + 1, z + 1));
                    }
                }
            }
        }
    }

    private boolean findBestTickStartVelocity(final long inputTick) {
        final PredictionEngine engine;

        if (FluidMovement.travelInLava(player)) {
            engine = new LavaEngine(player);
        } else if (FluidMovement.travelInWater(player)) {
            engine = new WaterEngine(player);
        } else if (player.getFlagTracker().has("GLIDING")) {
            engine = new GlidingEngine(player);
        } else {
            engine = new GroundAirEngine(player);
        }

        final List<VelocityCandidate> possibleVelocities = new ArrayList<>();
        if (player.uncertainVelocity != null) {
            possibleVelocities.add(player.uncertainVelocity);
            if (player.uncertainVelocity.isTwice()) {

                player.uncertainVelocity = null;
            }
        }
        final VelocityCandidate canonicalVelocity = Objects.requireNonNullElseGet(player.certainVelocity,
                () -> new VelocityCandidate(VelocityType.NORMAL, player.velocity.clone()));
        possibleVelocities.add(canonicalVelocity);

        final List<Vec3> teleportVelocities = player.getTeleportUtil().getTeleportStartVelocities(inputTick);
        if (canonicalVelocity.getType() == VelocityType.NORMAL) {
            for (final Vec3 teleportVelocity : teleportVelocities) {
                if (possibleVelocities.stream().noneMatch(candidate ->
                        teleportVelocity.squaredDistanceTo(candidate.getVelocity()) <= 1.0E-12F)) {


                    possibleVelocities.add(new VelocityCandidate(VelocityType.NORMAL, teleportVelocity));
                }
            }
        }
        player.certainVelocity = null;

        float closetDistance = Float.MAX_VALUE;

        if (possibleVelocities.size() == 1) {

            player.bestPossibility = possibleVelocities.get(0);
        } else {
            final Vec3 oldInput = player.input.clone();



            for (VelocityCandidate possibility : possibleVelocities) {
                player.input = PlayerTicker.scaleMovementInput(player, oldInput, false);
                Vec3 vec3 = RiptidePhysics.applyImpulse(player, possibility.getVelocity().clone());
                vec3 = ac.navro.proxy.prediction.physics.FlightPhysics.applyInput(player, vec3, oldInput);
                vec3 = FluidMovement.prepareVelocity(player, vec3);
                vec3 = ScaffoldingCollision.applyAcceptedDescend(player, vec3);
                vec3 = player.jump(vec3);
                vec3 = FluidMovement.swimControl(player, vec3);
                vec3 = engine.travel(vec3);

                if (player.stuckSpeedMultiplier.lengthSquared() > 1.0E-7) {
                    vec3 = vec3.multiply(player.stuckSpeedMultiplier);
                }

                final var solved = Collider.collideMove(player, Collider.maybeBackOffFromEdge(player, vec3));
                Vec3 vec32 = solved.movement;
                boolean horizontal = !MathUtil.equal(vec3.x, vec32.x) || !MathUtil.equal(vec3.z, vec32.z);
                boolean vertical = vec3.y != vec32.y;

                float distance = player.wire.physicalInputPositionResidual(solved.aabb.feetCenter()).lengthSquared();


                if (player.wire.hasClientCollisionFlags()
                        && horizontal != player.hasInput(PlayerAuthInputData.HORIZONTAL_COLLISION)) {
                    distance += 1.0E-6f;
                }
                if (player.wire.hasClientCollisionFlags()
                        && vertical != player.hasInput(PlayerAuthInputData.VERTICAL_COLLISION)) {
                    distance += 1.0E-6f;
                }

                if (distance < closetDistance) {
                    closetDistance = distance;
                    player.bestPossibility = possibility;
                } else if (distance == closetDistance && possibility == player.uncertainVelocity) {
                    player.uncertainVelocity.setTwice(true);
                }
            }

            player.input = oldInput;
        }

        if (player.bestPossibility == null) {
            return false;
        }

        if (player.bestPossibility == player.uncertainVelocity && !player.uncertainVelocity.isTwice()) {

            player.uncertainVelocity = null;
        }



        player.velocity = player.bestPossibility.getVelocity().clone();
        if(player.bestPossibility.getType()==VelocityType.VELOCITY && player.wire.worldDiagnostics()!=null)
            player.wire.worldDiagnostics().event("external_motion_prediction_consumed",
                    WorldCollisionDiagnostics.fields("predictionInputTick",inputTick,
                            "motion",player.velocity.toVector3f(),"wireInputTick",player.wire.tick()));

        player.collisionPhysics.selectedStartY(player.velocity.y);
        return true;
    }

}
