package ac.navro.anticheat.prediction;

import ac.navro.anticheat.collision.Collider;
import ac.navro.anticheat.collision.CollisionPhysicsState;
import ac.navro.anticheat.collision.ScaffoldingCollision;
import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.data.input.PredictionData;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.data.VelocityCandidate;
import ac.navro.anticheat.prediction.data.VelocityType;
import ac.navro.anticheat.prediction.engine.base.PredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.GlidingPredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.GroundAndAirPredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.fluid.LavaPredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.fluid.WaterPredictionEngine;
import ac.navro.anticheat.prediction.fluid.FluidMovement;
import ac.navro.anticheat.prediction.input.MissingInputPrediction;
import ac.navro.anticheat.prediction.physics.GlidingMovement;
import ac.navro.anticheat.prediction.physics.RiptidePhysics;
import ac.navro.anticheat.prediction.ticker.PlayerTicker;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class PredictionRunner {
    private final PlayerSimulation player;

    public PredictionRunner(final PlayerSimulation player) {
        this.player = player;
    }

    public void run() {
        run(player.tick, null);
    }

    public void run(final long inputTick, final CollisionPhysicsState.Snapshot replayFrame) {
        var start =
                player.livePlayer.protocolVersion() == 313 ? PredictionState.capture(player) : null;
        try {
            if (MissingInputPrediction.needed(player)) {
                MissingInputPrediction.run(
                        player, inputTick, replayFrame, this::runWithSprintUncertainty);
            } else {
                runWithSprintUncertainty(inputTick, replayFrame, false);
            }
        } catch (ac.navro.anticheat.prediction.fluid.LiquidPhysics.ModelUnavailable unknown) {
            if (start != null) start.restore(player);
            player.session.fluidState().markUnavailable(unknown.result());
            player.fluidPrediction.load(player.session.fluidState());
            throw unknown;
        }
    }

    private void runWithSprintUncertainty(
            final long inputTick,
            final CollisionPhysicsState.Snapshot replayFrame,
            final boolean continuation) {
        var legacy = player.livePlayer.legacySprintCandidates();
        if (!legacy.isEmpty()) {
            runWithLegacySprintTiming(inputTick, replayFrame, continuation, legacy);
            return;
        }
        var uncertainty =
                player.vehicleData == null && !player.livePlayer.isMovementExempted()
                        ? player.livePlayer.sprintUncertainty()
                        : null;
        var start = uncertainty == null ? null : PredictionState.capture(player);
        boolean primarySprinting = player.livePlayer.predictionSprinting();
        runTick(inputTick, replayFrame, continuation);
        if (start == null) return;

        boolean primaryMatches = matchesInput();
        if (primaryMatches && primarySprinting == uncertainty.preferred()) {
            player.livePlayer.acceptPredictionSprinting(primarySprinting);
            player.livePlayer.finishSprintUncertaintyTick();
            return;
        }
        var primary = PredictionState.capture(player);
        var collisions = player.collisionPhysics.snapshot();
        boolean alternative = uncertainty.alternative(primarySprinting);
        start.restore(player);
        player.livePlayer.snapshotPredictionMovementState(
                alternative, player.livePlayer.predictionSwimming());
        runTick(inputTick, collisions, continuation);
        if (matchesInput() && (!primaryMatches || alternative == uncertainty.preferred())) {
            player.livePlayer.acceptPredictionSprinting(alternative);
            if (player.livePlayer.worldDiagnostics() != null)
                player.livePlayer
                        .worldDiagnostics()
                        .event(
                                "sprint_uncertainty_selected",
                                WorldCollisionDiagnostics.fields(
                                        "sprinting",
                                        alternative,
                                        "remainingTicks",
                                        uncertainty.remainingTicks()));
        } else {
            primary.restore(player);
            if (primaryMatches) player.livePlayer.acceptPredictionSprinting(primarySprinting);
            else player.livePlayer.endSprintUncertainty();
        }
        player.livePlayer.finishSprintUncertaintyTick();
    }

    private void runWithLegacySprintTiming(
            long tick,
            CollisionPhysicsState.Snapshot replay,
            boolean continuation,
            List<ac.navro.anticheat.player.NavroPlayer.LegacySprintState> candidates) {
        var start = PredictionState.capture(player);
        var results = new ArrayList<PredictionState>();
        var positions = new ArrayList<Vec3>();
        var velocities = new ArrayList<Vec3>();
        var matches = new ArrayList<Boolean>();
        float bestError = Float.POSITIVE_INFINITY;
        int best = 0;
        var simulated = new java.util.HashMap<Long, Integer>();
        for (int i = 0; i < candidates.size(); i++) {
            var state = candidates.get(i);
            long key =
                    Integer.toUnsignedLong(Float.floatToRawIntBits(state.value()))
                            | (state.sprinting() ? 1L << 32 : 0);
            Integer samePhysics = simulated.get(key);
            if (samePhysics != null) {
                results.add(results.get(samePhysics));
                positions.add(positions.get(samePhysics));
                velocities.add(velocities.get(samePhysics));
                matches.add(matches.get(samePhysics));
                continue;
            }
            simulated.put(key, i);
            start.restore(player);
            player.livePlayer.trialLegacySprint(candidates.get(i));
            runTick(tick, replay, continuation);
            if (replay == null) replay = player.collisionPhysics.snapshot();
            float error = player.inputPositionDistance(player.position);
            if (!Float.isFinite(error)) error = Float.POSITIVE_INFINITY;
            if (error < bestError) {
                bestError = error;
                best = i;
            }
            results.add(PredictionState.capture(player));
            positions.add(player.position.clone());
            velocities.add(player.velocity.clone());
            matches.add(matchesInput());
        }
        results.get(best).restore(player);
        var compatible = new ArrayList<ac.navro.anticheat.player.NavroPlayer.LegacySprintState>();
        if (matches.get(best))
            for (int i = 0; i < candidates.size(); i++) {


                if (matches.get(i)
                        && positions.get(i).squaredDistanceTo(player.position) <= 1e-12F
                        && velocities.get(i).squaredDistanceTo(player.velocity) <= 1e-12F)
                    compatible.add(candidates.get(i));
            }
        if (compatible.isEmpty()) compatible.add(candidates.get(best));
        player.livePlayer.acceptLegacySprint(compatible, candidates.get(best));
    }

    private boolean matchesInput() {
        float error =
                Math.max(
                        player.inputPositionDistance(player.position),
                        player.livePlayer.hasClientVelocity()
                                ? player.velocity.distanceTo(player.unvalidatedTickEnd)
                                : 0);
        return Float.isFinite(error)
                && error < player.maxOffset
                && (!player.livePlayer.hasClientCollisionFlags()
                        || player.horizontalCollision
                                        == player.hasInput(PlayerAuthInputData.HORIZONTAL_COLLISION)
                                && player.verticalCollision
                                        == player.hasInput(PlayerAuthInputData.VERTICAL_COLLISION));
    }

    private void runTick(
            final long inputTick,
            final CollisionPhysicsState.Snapshot replayFrame,
            final boolean continuation) {

        player.collisionStartVelocity = null;
        player.collisionAirSlipperiness = Float.NaN;
        player.collisionStartSlowed = false;
        player.predictionStartBoundingBox = player.boundingBox.clone();
        player.collisionPhysics.begin(
                player.session.world(), player.session.entities(), inputTick, replayFrame);
        player.bounceGravityCorrection = null;
        player.movementCollisionEntries = List.of();
        player.prepareClosestSpace();
        player.riptideTickStartState = RiptidePhysics.snapshot(player);
        player.riptideWasInWater = player.fluidPrediction.wasInWater;
        FluidMovement.prepare(player);
        ClimbableBlockPhysics.refreshFlags(player);
        ScaffoldingCollision.prepareInput(player);
        if (player.climbJumpDelay > 0) --player.climbJumpDelay;
        GlidingMovement.filterInvalidState(player);
        RiptidePhysics.prepare(player);
        if (player.thisTickSpinAttack) {
            FluidMovement.sampleTravelLiquids(player, null);
        }
        if (!this.findBestTickStartVelocity(inputTick, continuation)) {
            FluidMovement.finishInput(player);
            return;
        }

        new PlayerTicker(player).tick();
        collectInsideOneWayBlocks();
        player.finishShulkerPush();
        player.predictionResult =
                new PredictionData(
                        player.beforeCollision.clone(),
                        player.afterCollision.clone(),
                        player.velocity.clone());
        player.lastTickFinalVelocity = player.velocity.clone();
        FluidMovement.finishInput(player);
    }

    private void collectInsideOneWayBlocks() {

        if (player.livePlayer.protocolVersion() == 618) return;
        final var box = player.boundingBox;
        for (int x = (int) Math.floor(box.minX);
                x <= (int) Math.floor(Math.nextDown(box.maxX));
                x++) {
            for (int y = (int) Math.floor(box.minY);
                    y <= (int) Math.floor(Math.nextDown(box.maxY));
                    y++) {
                for (int z = (int) Math.floor(box.minZ);
                        z <= (int) Math.floor(Math.nextDown(box.maxZ));
                        z++) {
                    final var state = player.compensatedWorld.getBlockState(x, y, z, 0);
                    if (state.nativeId() == NativeIds.BlockID.SCAFFOLDING
                            || state.getNetworkState().is("minecraft:scaffolding")) {
                        player.collisionPhysics.addInsideOneWay(
                                new ac.navro.anticheat.util.math.Box(x, y, z, x + 1, y + 1, z + 1));
                    }
                }
            }
        }
    }

    private boolean findBestTickStartVelocity(final long inputTick, final boolean continuation) {
        final PredictionEngine engine;

        if (FluidMovement.travelInLava(player)) {
            engine = new LavaPredictionEngine(player);
        } else if (FluidMovement.travelInWater(player)) {
            engine = new WaterPredictionEngine(player);
        } else if (player.getFlagTracker().has("GLIDING")) {
            engine = new GlidingPredictionEngine(player);
        } else {
            engine = new GroundAndAirPredictionEngine(player);
        }

        final List<VelocityCandidate> possibleVelocities = new ArrayList<>();
        if (player.uncertainVelocity != null) {
            possibleVelocities.add(player.uncertainVelocity);
            if (player.uncertainVelocity.isTwice()) {

                player.uncertainVelocity = null;
            }
        }
        final VelocityCandidate canonicalVelocity =
                Objects.requireNonNullElseGet(
                        player.certainVelocity,
                        () -> new VelocityCandidate(VelocityType.NORMAL, player.velocity.clone()));
        possibleVelocities.add(canonicalVelocity);



        final List<Vec3> teleportVelocities =
                continuation
                        ? List.of()
                        : player.getTeleportUtil().getTeleportStartVelocities(inputTick);
        if (canonicalVelocity.getType() == VelocityType.NORMAL) {
            for (final Vec3 teleportVelocity : teleportVelocities) {
                if (possibleVelocities.stream()
                        .noneMatch(
                                candidate ->
                                        teleportVelocity.squaredDistanceTo(candidate.getVelocity())
                                                <= 1.0E-12F)) {

                    possibleVelocities.add(
                            new VelocityCandidate(VelocityType.NORMAL, teleportVelocity));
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
                vec3 =
                        ac.navro.anticheat.prediction.physics.FlightPhysics.applyInput(
                                player, vec3, oldInput);
                vec3 = FluidMovement.prepareVelocity(player, vec3);
                vec3 = ScaffoldingCollision.applyAcceptedDescend(player, vec3);
                vec3 = player.jump(vec3);
                vec3 = FluidMovement.swimControl(player, vec3);
                vec3 = engine.travel(vec3);

                if (player.stuckSpeedMultiplier.lengthSquared() > 1.0E-7) {
                    vec3 = vec3.multiply(player.stuckSpeedMultiplier);
                }

                final var solved =
                        Collider.collideMove(player, Collider.maybeBackOffFromEdge(player, vec3));
                Vec3 vec32 = solved.movement;
                boolean horizontal =
                        !MathUtil.equal(vec3.x, vec32.x) || !MathUtil.equal(vec3.z, vec32.z);
                boolean vertical = vec3.y != vec32.y;

                float distance =
                        player.livePlayer
                                .physicalInputPositionResidual(solved.aabb.feetCenter())
                                .lengthSquared();

                if (player.livePlayer.hasClientCollisionFlags()
                        && horizontal
                                != player.hasInput(PlayerAuthInputData.HORIZONTAL_COLLISION)) {
                    distance += 1.0E-6f;
                }
                if (player.livePlayer.hasClientCollisionFlags()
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

        if (player.bestPossibility == player.uncertainVelocity
                && !player.uncertainVelocity.isTwice()) {

            player.uncertainVelocity = null;
        }

        player.velocity = player.bestPossibility.getVelocity().clone();
        if (player.bestPossibility.getType() == VelocityType.VELOCITY
                && player.livePlayer.worldDiagnostics() != null)
            player.livePlayer
                    .worldDiagnostics()
                    .event(
                            "external_motion_prediction_consumed",
                            WorldCollisionDiagnostics.fields(
                                    "predictionInputTick",
                                    inputTick,
                                    "motion",
                                    player.velocity.toVector3f(),
                                    "wireInputTick",
                                    player.livePlayer.tick()));

        player.collisionPhysics.selectedStartY(player.velocity.y);
        return true;
    }
}
