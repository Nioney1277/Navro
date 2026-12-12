package ac.navro.anticheat.prediction;

import ac.navro.anticheat.collision.CollisionPhysicsState;
import ac.navro.anticheat.collision.CollisionShapeEntry;
import ac.navro.anticheat.collision.ProtocolEntityTolerance;
import ac.navro.anticheat.data.EntityDimensions;
import ac.navro.anticheat.data.input.PredictionData;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.player.data.PlayerTickState;
import ac.navro.anticheat.prediction.block.StickyBlockPhysics;
import ac.navro.anticheat.prediction.data.OmittedVelocityFrame;
import ac.navro.anticheat.prediction.data.VelocityCandidate;
import ac.navro.anticheat.prediction.fluid.LiquidPhysics;
import ac.navro.anticheat.prediction.physics.RiptidePhysics;
import ac.navro.anticheat.util.ItemUtil;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;


public final class PredictionState {
    private final PlayerTickState wire;
    private final ProtocolEntityTolerance.Sample sessionTolerance;
    private final Boolean pendingVehicleSprintUncertainty;
    private final CollisionPhysicsState.RuntimeSnapshot collision;
    private final Map<String, Boolean> flags;
    private final float itemSlowdown;
    private final Map<VelocityCandidate, Boolean> vectorUsage = new IdentityHashMap<>();
    private final Vec3 afterCollision;
    private final float alertThreshold;
    private final int autoSpinAttackTicks;
    private final Vec3 beforeCollision;
    private final MovementState.Possibility bestPossibility;
    private final StickyBlockPhysics.GravityCorrection bounceGravityCorrection;
    private final Box boundingBox;
    private final Vector3i cachedOnPos;
    private final VelocityCandidate certainVelocity;
    private final int climbJumpDelay;
    private final int legacyFlightInputMask;
    private final float legacyFlightFrictionModifier;
    private final float collisionAirSlipperiness;
    private final boolean collisionStartOnGround;
    private final boolean collisionStartSlowed;
    private final Vec3 collisionStartVelocity;
    private final EntityDimensions dimensions;
    private final boolean dirtyRiptide;
    private final boolean dirtySpinStop;
    private final boolean doingInventoryAction;
    private final ProtocolEntityTolerance.Tolerance entityTolerance;
    private final float fallDistance;
    private final int glideBoostTicks;
    private final boolean hasDepthStrider;
    private final boolean horizontalCollision;
    private final Object inBlockState;
    private final Vec3 input;
    private final Set<PlayerAuthInputData> inputData;
    private final InputMode inputMode;
    private final boolean insideUnloadedChunk;
    private final Vec3 lastTickFinalVelocity;
    private final float maxOffset;
    private final float missingInputResidual;
    private final int omittedMovementTicks;
    private final OmittedVelocityFrame omittedVelocityFrame;
    private final List<CollisionShapeEntry> movementCollisionEntries;
    private final boolean onGround;
    private final MovementState.PhaseObserver phaseObserver;
    private final float pitch;
    private final Vec3 position;
    private final PredictionData predictionResult;
    private final Box predictionStartBoundingBox;
    private final float prevPitch;
    private final Vec3 prevUnvalidatedPosition;
    private final float prevYaw;
    private final ItemData riptideItem;
    private final RiptidePhysics.Snapshot riptideTickStartState;
    private final boolean riptideWasInWater;
    private final boolean scaffoldDescend;
    private final boolean scaffoldingSneakDown;
    private final int scaffoldingSneakHoldTicks;
    private final boolean scaffoldingSneaking;
    private final int sinceLoadingScreen;
    private final float sneakingAttributeModifier;
    private final Vec3 stuckSpeedMultiplier;
    private final boolean thisTickOnGroundSpinAttack;
    private final int thisTickRiptideLevel;
    private final boolean thisTickSpinAttack;
    private final long tick;
    private final int tickSinceBlockResync;
    private final int ticksSinceCanSlowdown;
    private final VelocityCandidate uncertainVelocity;
    private final Vec3 unvalidatedPosition;
    private final Vec3 unvalidatedTickEnd;
    private final Object vehicleData;
    private final Vec3 velocity;
    private final boolean verticalCollision;
    private final float yaw;
    private final boolean fluid_breathingInAir;
    private final boolean fluid_breathingInLiquid;
    private final boolean fluid_headInWater;
    private final boolean fluid_inputActive;
    private final LiquidPhysics.Result fluid_liquids;
    private final float fluid_swimAmount;
    private final float fluid_swimSpeedMultiplier;
    private final boolean fluid_wasCrawling;
    private final boolean fluid_wasInWater;
    private final float fluid_waterDrag;
    private final boolean fluid_waterTravel;

    private PredictionState(PlayerSimulation player) {
        wire = player.livePlayer.snapshot(player.session.fluidState());
        sessionTolerance =
                player.livePlayer.protocolVersion() == 313
                        ? new ProtocolEntityTolerance.Sample(
                                player.session.entityToleranceState(),
                                player.session.enforceBoatStep())
                        : null;
        pendingVehicleSprintUncertainty =
                player.livePlayer.protocolVersion() == 313
                        ? player.session.vehicleTransitions().pendingPlayerSprintUncertainty()
                        : null;
        collision = player.collisionPhysics.runtimeSnapshot();
        flags = player.flags.snapshot();
        itemSlowdown = player.usingItem.getPredictionItemSlowdownFactor();
        remember(player.certainVelocity);
        remember(player.uncertainVelocity);
        remember(player.bestPossibility);
        afterCollision = player.afterCollision == null ? null : player.afterCollision.clone();
        alertThreshold = player.alertThreshold;
        autoSpinAttackTicks = player.autoSpinAttackTicks;
        beforeCollision = player.beforeCollision == null ? null : player.beforeCollision.clone();
        bestPossibility = player.bestPossibility;
        bounceGravityCorrection = player.bounceGravityCorrection;
        boundingBox = player.boundingBox == null ? null : player.boundingBox.clone();
        cachedOnPos = player.cachedOnPos;
        certainVelocity = player.certainVelocity;
        climbJumpDelay = player.climbJumpDelay;
        legacyFlightInputMask = player.legacyFlightInputMask;
        legacyFlightFrictionModifier = player.legacyFlightFrictionModifier;
        collisionAirSlipperiness = player.collisionAirSlipperiness;
        collisionStartOnGround = player.collisionStartOnGround;
        collisionStartSlowed = player.collisionStartSlowed;
        collisionStartVelocity =
                player.collisionStartVelocity == null
                        ? null
                        : player.collisionStartVelocity.clone();
        dimensions = player.dimensions;
        dirtyRiptide = player.dirtyRiptide;
        dirtySpinStop = player.dirtySpinStop;
        doingInventoryAction = player.doingInventoryAction;
        entityTolerance = player.entityTolerance;
        fallDistance = player.fallDistance;
        glideBoostTicks = player.glideBoostTicks;
        hasDepthStrider = player.hasDepthStrider;
        horizontalCollision = player.horizontalCollision;
        inBlockState = player.inBlockState;
        input = player.input == null ? null : player.input.clone();
        inputData = player.inputData == null ? null : Set.copyOf(player.inputData);
        inputMode = player.inputMode;
        insideUnloadedChunk = player.insideUnloadedChunk;
        lastTickFinalVelocity =
                player.lastTickFinalVelocity == null ? null : player.lastTickFinalVelocity.clone();
        maxOffset = player.maxOffset;
        missingInputResidual = player.missingInputResidual;
        omittedMovementTicks = player.omittedMovementTicks;
        omittedVelocityFrame = player.omittedVelocityFrame;
        movementCollisionEntries =
                player.movementCollisionEntries == null
                        ? null
                        : List.copyOf(player.movementCollisionEntries);
        onGround = player.onGround;
        phaseObserver = player.phaseObserver;
        pitch = player.pitch;
        position = player.position == null ? null : player.position.clone();
        predictionResult = player.predictionResult;
        predictionStartBoundingBox =
                player.predictionStartBoundingBox == null
                        ? null
                        : player.predictionStartBoundingBox.clone();
        prevPitch = player.prevPitch;
        prevUnvalidatedPosition =
                player.prevUnvalidatedPosition == null
                        ? null
                        : player.prevUnvalidatedPosition.clone();
        prevYaw = player.prevYaw;
        riptideItem = ItemUtil.copy(player.riptideItem);
        riptideTickStartState = player.riptideTickStartState;
        riptideWasInWater = player.riptideWasInWater;
        scaffoldDescend = player.scaffoldDescend;
        scaffoldingSneakDown = player.scaffoldingSneakDown;
        scaffoldingSneakHoldTicks = player.scaffoldingSneakHoldTicks;
        scaffoldingSneaking = player.scaffoldingSneaking;
        sinceLoadingScreen = player.sinceLoadingScreen;
        sneakingAttributeModifier = player.sneakingAttributeModifier;
        stuckSpeedMultiplier =
                player.stuckSpeedMultiplier == null ? null : player.stuckSpeedMultiplier.clone();
        thisTickOnGroundSpinAttack = player.thisTickOnGroundSpinAttack;
        thisTickRiptideLevel = player.thisTickRiptideLevel;
        thisTickSpinAttack = player.thisTickSpinAttack;
        tick = player.tick;
        tickSinceBlockResync = player.tickSinceBlockResync;
        ticksSinceCanSlowdown = player.ticksSinceCanSlowdown;
        uncertainVelocity = player.uncertainVelocity;
        unvalidatedPosition =
                player.unvalidatedPosition == null ? null : player.unvalidatedPosition.clone();
        unvalidatedTickEnd =
                player.unvalidatedTickEnd == null ? null : player.unvalidatedTickEnd.clone();
        vehicleData = player.vehicleData;
        velocity = player.velocity == null ? null : player.velocity.clone();
        verticalCollision = player.verticalCollision;
        yaw = player.yaw;
        fluid_breathingInAir = player.fluidPrediction.breathingInAir;
        fluid_breathingInLiquid = player.fluidPrediction.breathingInLiquid;
        fluid_headInWater = player.fluidPrediction.headInWater;
        fluid_inputActive = player.fluidPrediction.inputActive;
        fluid_liquids = player.fluidPrediction.liquids;
        fluid_swimAmount = player.fluidPrediction.swimAmount;
        fluid_swimSpeedMultiplier = player.fluidPrediction.swimSpeedMultiplier;
        fluid_wasCrawling = player.fluidPrediction.wasCrawling;
        fluid_wasInWater = player.fluidPrediction.wasInWater;
        fluid_waterDrag = player.fluidPrediction.waterDrag;
        fluid_waterTravel = player.fluidPrediction.waterTravel;
    }

    private void remember(MovementState.Possibility value) {
        if (value instanceof VelocityCandidate vector) vectorUsage.put(vector, vector.isTwice());
    }

    public static PredictionState capture(PlayerSimulation player) {
        return new PredictionState(player);
    }

    public void restore(PlayerSimulation player) {
        player.livePlayer.restore(wire, player.session.fluidState());
        if (sessionTolerance != null) player.session.restoreEntityToleranceState(sessionTolerance);
        if (pendingVehicleSprintUncertainty != null)
            player.session
                    .vehicleTransitions()
                    .restorePendingPlayerSprintUncertainty(pendingVehicleSprintUncertainty);
        player.afterCollision = afterCollision == null ? null : afterCollision.clone();
        player.alertThreshold = alertThreshold;
        player.autoSpinAttackTicks = autoSpinAttackTicks;
        player.beforeCollision = beforeCollision == null ? null : beforeCollision.clone();
        player.bestPossibility = bestPossibility;
        player.bounceGravityCorrection = bounceGravityCorrection;
        player.boundingBox = boundingBox == null ? null : boundingBox.clone();
        player.cachedOnPos = cachedOnPos;
        player.certainVelocity = certainVelocity;
        player.climbJumpDelay = climbJumpDelay;
        player.legacyFlightInputMask = legacyFlightInputMask;
        player.legacyFlightFrictionModifier = legacyFlightFrictionModifier;
        player.collisionAirSlipperiness = collisionAirSlipperiness;
        player.collisionStartOnGround = collisionStartOnGround;
        player.collisionStartSlowed = collisionStartSlowed;
        player.collisionStartVelocity =
                collisionStartVelocity == null ? null : collisionStartVelocity.clone();
        player.dimensions = dimensions;
        player.dirtyRiptide = dirtyRiptide;
        player.dirtySpinStop = dirtySpinStop;
        player.doingInventoryAction = doingInventoryAction;
        player.entityTolerance = entityTolerance;
        player.fallDistance = fallDistance;
        player.glideBoostTicks = glideBoostTicks;
        player.hasDepthStrider = hasDepthStrider;
        player.horizontalCollision = horizontalCollision;
        player.inBlockState = inBlockState;
        player.input = input == null ? null : input.clone();
        player.inputData = inputData == null ? null : Set.copyOf(inputData);
        player.inputMode = inputMode;
        player.insideUnloadedChunk = insideUnloadedChunk;
        player.lastTickFinalVelocity =
                lastTickFinalVelocity == null ? null : lastTickFinalVelocity.clone();
        player.maxOffset = maxOffset;
        player.missingInputResidual = missingInputResidual;
        player.omittedMovementTicks = omittedMovementTicks;
        player.omittedVelocityFrame = omittedVelocityFrame;
        player.movementCollisionEntries =
                movementCollisionEntries == null ? null : List.copyOf(movementCollisionEntries);
        player.onGround = onGround;
        player.phaseObserver = phaseObserver;
        player.pitch = pitch;
        player.position = position == null ? null : position.clone();
        player.predictionResult = predictionResult;
        player.predictionStartBoundingBox =
                predictionStartBoundingBox == null ? null : predictionStartBoundingBox.clone();
        player.prevPitch = prevPitch;
        player.prevUnvalidatedPosition =
                prevUnvalidatedPosition == null ? null : prevUnvalidatedPosition.clone();
        player.prevYaw = prevYaw;
        player.riptideItem = ItemUtil.copy(riptideItem);
        player.riptideTickStartState = riptideTickStartState;
        player.riptideWasInWater = riptideWasInWater;
        player.scaffoldDescend = scaffoldDescend;
        player.scaffoldingSneakDown = scaffoldingSneakDown;
        player.scaffoldingSneakHoldTicks = scaffoldingSneakHoldTicks;
        player.scaffoldingSneaking = scaffoldingSneaking;
        player.sinceLoadingScreen = sinceLoadingScreen;
        player.sneakingAttributeModifier = sneakingAttributeModifier;
        player.stuckSpeedMultiplier =
                stuckSpeedMultiplier == null ? null : stuckSpeedMultiplier.clone();
        player.thisTickOnGroundSpinAttack = thisTickOnGroundSpinAttack;
        player.thisTickRiptideLevel = thisTickRiptideLevel;
        player.thisTickSpinAttack = thisTickSpinAttack;
        player.tick = tick;
        player.tickSinceBlockResync = tickSinceBlockResync;
        player.ticksSinceCanSlowdown = ticksSinceCanSlowdown;
        player.uncertainVelocity = uncertainVelocity;
        player.unvalidatedPosition =
                unvalidatedPosition == null ? null : unvalidatedPosition.clone();
        player.unvalidatedTickEnd = unvalidatedTickEnd == null ? null : unvalidatedTickEnd.clone();
        player.vehicleData = vehicleData;
        player.velocity = velocity == null ? null : velocity.clone();
        player.verticalCollision = verticalCollision;
        player.yaw = yaw;
        player.fluidPrediction.breathingInAir = fluid_breathingInAir;
        player.fluidPrediction.breathingInLiquid = fluid_breathingInLiquid;
        player.fluidPrediction.headInWater = fluid_headInWater;
        player.fluidPrediction.inputActive = fluid_inputActive;
        player.fluidPrediction.liquids = fluid_liquids;
        player.fluidPrediction.swimAmount = fluid_swimAmount;
        player.fluidPrediction.swimSpeedMultiplier = fluid_swimSpeedMultiplier;
        player.fluidPrediction.wasCrawling = fluid_wasCrawling;
        player.fluidPrediction.wasInWater = fluid_wasInWater;
        player.fluidPrediction.waterDrag = fluid_waterDrag;
        player.fluidPrediction.waterTravel = fluid_waterTravel;
        player.flags.restore(flags);
        player.usingItem.snapshot(itemSlowdown);
        player.collisionPhysics.restoreRuntimeSnapshot(collision);
        vectorUsage.forEach((vector, twice) -> vector.setTwice(twice));
    }
}
