package ac.navro.anticheat.player;

import ac.navro.anticheat.collision.CollisionPhysicsState;
import ac.navro.anticheat.collision.PlayerCollisionWorld;
import ac.navro.anticheat.compensated.CompensatedInventory;
import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.data.input.PredictionData;
import ac.navro.anticheat.data.vanilla.StatusEffect;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.player.data.tracker.MovementFlags;
import ac.navro.anticheat.player.item.ItemSlowdownState;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.block.StickyBlockPhysics;
import ac.navro.anticheat.prediction.data.OmittedVelocityFrame;
import ac.navro.anticheat.prediction.data.VelocityCandidate;
import ac.navro.anticheat.prediction.fluid.FluidPredictionState;
import ac.navro.anticheat.prediction.physics.GroundAirMovement;
import ac.navro.anticheat.prediction.physics.JumpPhysics;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.prediction.physics.RiptidePhysics;
import ac.navro.anticheat.teleport.PlayerTeleportAccess;
import ac.navro.anticheat.util.math.*;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.*;

import java.util.*;




public final class PlayerSimulation extends MovementState {
    public final PlayerSession session;
    public final NavroPlayer livePlayer;
    public final PlayerCollisionWorld compensatedWorld;
    public final CompensatedInventory compensatedInventory;
    public final CollisionPhysicsState collisionPhysics;
    public final MovementFlags flags;
    public final FluidPredictionState fluidPrediction = new FluidPredictionState();
    public final ItemSlowdownState usingItem;
    public Vec3 input = Vec3.ZERO.clone(),
            stuckSpeedMultiplier = Vec3.ZERO.clone(),
            lastTickFinalVelocity = Vec3.ZERO.clone();
    public VelocityCandidate uncertainVelocity, certainVelocity;
    public boolean horizontalCollision;
    public Vec3 collisionStartVelocity;
    public boolean collisionStartOnGround, collisionStartSlowed;
    public float collisionAirSlipperiness = Float.NaN;
    public float yaw, pitch, prevYaw, prevPitch, sneakingAttributeModifier, fallDistance;
    public boolean doingInventoryAction,
            scaffoldingSneakDown,
            scaffoldingSneaking,
            scaffoldDescend,
            dirtySpinStop,
            dirtyRiptide,
            thisTickSpinAttack,
            thisTickOnGroundSpinAttack,
            riptideWasInWater,
            hasDepthStrider;
    public int ticksSinceCanSlowdown,
            scaffoldingSneakHoldTicks,
            climbJumpDelay,
            autoSpinAttackTicks,
            thisTickRiptideLevel,
            glideBoostTicks;
    public Object inBlockState;
    public Vector3i cachedOnPos;
    public InputMode inputMode;
    public float missingInputResidual;
    public int omittedMovementTicks;
    public OmittedVelocityFrame omittedVelocityFrame;


    public int legacyFlightInputMask = -1;

    public float legacyFlightFrictionModifier = 1F;
    public StickyBlockPhysics.GravityCorrection bounceGravityCorrection;
    public RiptidePhysics.Snapshot riptideTickStartState;
    public org.cloudburstmc.protocol.bedrock.data.inventory.ItemData riptideItem =
            org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR;
    public PredictionData predictionResult =
            new PredictionData(Vec3.ZERO.clone(), Vec3.ZERO.clone(), Vec3.ZERO.clone());

    public PlayerSimulation(PlayerSession s) {
        this(s, new PlayerCollisionWorld(s.world()), new ItemSlowdownState());
    }

    private PlayerSimulation(PlayerSession s, PlayerCollisionWorld w, ItemSlowdownState use) {
        super(w, new PlayerTeleportAccess(s), use);
        session = s;
        livePlayer = s.player();
        flags = new MovementFlags(livePlayer);
        compensatedWorld = w;
        w.bindPlayer(this);
        usingItem = use;
        compensatedInventory = s.inventory();
        collisionPhysics = livePlayer.collisionPhysics;
        maxOffset = 1.0E-4F;
        alertThreshold = 0;
    }

    public void begin() {
        missingInputResidual = 0;
        omittedMovementTicks = 0;
        legacyFlightInputMask = -1;
        legacyFlightFrictionModifier = 1F;
        var previous = livePlayer.previousInputRotation();
        var r = livePlayer.rawInputRotation();
        prevYaw = previous == null ? yaw : previous.y();
        prevPitch = previous == null ? pitch : previous.x();
        yaw = r == null ? 0 : r.y();
        pitch = r == null ? 0 : r.x();
        position = livePlayer.position().clone();
        boundingBox = livePlayer.boundingBox().clone();
        dimensions = livePlayer.dimensions();
        input = livePlayer.input().clone();
        velocity = livePlayer.velocity().clone();
        unvalidatedPosition = livePlayer.unvalidatedPosition().clone();
        prevUnvalidatedPosition = livePlayer.previousUnvalidatedPosition();
        unvalidatedTickEnd = livePlayer.unvalidatedTickEnd();
        tick = livePlayer.tick();
        tickSinceBlockResync = livePlayer.tickSinceBlockResync;
        sinceLoadingScreen = livePlayer.sinceLoadingScreen;
        inputData = livePlayer.inputData();
        vehicleData = livePlayer.vehicleData;
        doingInventoryAction = livePlayer.doingInventoryAction;
        inputMode = livePlayer.inputMode();
        sneakingAttributeModifier = livePlayer.sneakingAttributeModifier;
        glideBoostTicks = livePlayer.glideBoostTicks();
        onGround = livePlayer.onGround();
        verticalCollision = livePlayer.verticalCollision();
        horizontalCollision = livePlayer.horizontalCollision();
        usingItem.snapshot(
                session.authInputPackets()
                        .itemUse()
                        .getItemUseTracker()
                        .getPredictionItemSlowdownFactor());
        flags.capture();
        fluidPrediction.load(session.fluidState());
    }

    public void syncWire() {
        livePlayer.setResolvedPosition(position, boundingBox, false, vehicleData != null);
        livePlayer.setVelocity(velocity);
        livePlayer.setAfterCollision(afterCollision);
        livePlayer.setCollisionResult(horizontalCollision, verticalCollision, onGround);
    }

    public void setResolvedMovement(Box box, boolean previous) {
        boundingBox = box.clone();
        position = box.feetCenter();
        syncWire();
    }

    public long aabbResizeRevision() {
        return livePlayer.aabbResizeRevision();
    }

    public boolean noClip() {
        return livePlayer.abilities().contains(Ability.NO_CLIP);
    }

    public boolean hasInput(PlayerAuthInputData action) {
        return inputData.contains(action);
    }

    public Set<PlayerAuthInputData> getInputData() {
        return inputData;
    }

    public MovementFlags getFlagTracker() {
        return flags;
    }

    public boolean isPredictionSprinting() {
        return livePlayer.predictionSprinting();
    }

    public boolean isPredictionSwimming() {
        return livePlayer.predictionSwimming();
    }

    public void setClientSwimming(boolean value) {
        livePlayer.setClientSwimming(value);
    }

    public void setPredictionSwimming(boolean value) {
        livePlayer.setPredictionSwimming(value);
    }

    public boolean hasEffect(int id) {
        return livePlayer.hasEffect(id);
    }

    public StatusEffect getEffect(int id) {
        return livePlayer.effect(id);
    }

    public boolean isInLava() {
        return tick != 1 && fluidPrediction.liquids.lava().touching();
    }

    public float getEffectiveGravity() {
        return getEffectiveGravity(velocity);
    }

    public float getEffectiveGravity(Vec3 v) {
        return v.y < 0 && hasEffect(NativeIds.Effect.SLOW_FALLING) ? Math.min(0.08F, 0.01F) : 0.08F;
    }

    private float attribute(String name, float initial) {
        var a = livePlayer.attributes().get(name);
        return a == null ? initial : a.getValue();
    }

    public float getSpeed() {
        var legacy = livePlayer.legacyPredictionSpeed();
        return legacy == null ? attribute("minecraft:movement", 0.1F) : legacy;
    }

    public float getUnderwaterSpeed() {
        return attribute("minecraft:underwater_movement", 0.02F);
    }

    public float getLavaSpeed() {
        return attribute("minecraft:lava_movement", 0.02F);
    }

    public float getFrictionInfluencedSpeed(float f) {
        if (MovementPhysics.usesNativeGroundArithmetic(livePlayer.protocolVersion())) {
            if (livePlayer.protocolVersion() == 282 && onGround) {
                var position = getBlockPosBelowThatAffectsMyMovement();
                var surface = compensatedWorld.getBlockState(position, 0);
                if (surface.isAir()) surface = compensatedWorld.getBlockState(position.sub(0, 1, 0), 0);
                f = surface.isAir() ? 0.6F : surface.getFriction();
            }
            boolean soulSand =
                    compensatedWorld
                                    .getBlockState(getBlockPosBelowThatAffectsMyMovement(), 0)
                                    .nativeId()
                            == NativeIds.BlockID.SOUL_SAND;
            return onGround
                    ? MovementPhysics.movementSpeed(
                            livePlayer.protocolVersion(), getSpeed(), f, soulSand)
                    : MovementPhysics.airSpeed(
                            livePlayer.protocolVersion(),
                            isPredictionSprinting(),
                            getFlagTracker().isFlying());
        }
        if (!onGround)
            return ac.navro.anticheat.prediction.physics.GroundAirMovement.airSpeed(
                    isPredictionSprinting());
        boolean soulSand =
                compensatedWorld
                                .getBlockState(GroundAirMovement.frictionPosition(position), 0)
                                .nativeId()
                        == NativeIds.BlockID.SOUL_SAND;
        boolean soulSpeed =
                CompensatedInventory.getEnchantments(
                                nativeItem(compensatedInventory.armorContainer.get(3).getData()))
                        .containsKey(NativeIds.Enchantment.ID_SOUL_SPEED);
        boolean flying = getFlagTracker().isFlying();
        boolean retainGeneric =
                flying && MovementPhysics.usesNativeGroundSpeed(livePlayer.protocolVersion())
                        || MovementPhysics.usesNativeGroundSpeedRounding(
                                        livePlayer.protocolVersion())
                                && (flying || vehicleData != null || flags.has("RIDING"));
        return retainGeneric
                ? ac.navro.anticheat.prediction.physics.GroundAirMovement.movementSpeed(
                        getSpeed(), f, soulSand, soulSpeed)
                : MovementPhysics.movementSpeed(
                        livePlayer.protocolVersion(), getSpeed(), f, soulSand, soulSpeed);
    }

    public org.cloudburstmc.protocol.bedrock.data.inventory.ItemData nativeItem(
            org.cloudburstmc.protocol.bedrock.data.inventory.ItemData item) {
        return session.authInputPackets().itemUse().nativeItem(item);
    }

    public boolean onClimbable() {
        return ClimbableBlockPhysics.isClimbing(this);
    }

    public Vec3 jump(Vec3 velocity) {
        return JumpPhysics.jump(this, velocity);
    }

    public float getBlockJumpFactor() {
        return JumpPhysics.blockJumpFactor(this);
    }

    public float getJumpPower() {
        return 0.42F * getBlockJumpFactor() + getJumpBoostPower();
    }

    public float getJumpBoostPower() {
        return hasEffect(NativeIds.Effect.JUMP_BOOST)
                ? MovementPhysics.jumpBoostPower(
                        livePlayer.protocolVersion(),
                        getEffect(NativeIds.Effect.JUMP_BOOST).amplifier())
                : 0;
    }

    public boolean canStandOnSnow() {
        var b = compensatedInventory.armorContainer.get(3).getData();
        return b != null
                && session.authInputPackets().itemUse().nativeItemId(b)
                        == NativeIds.ItemID.LEATHER_BOOTS;
    }

    public ItemSlowdownState getItemUseTracker() {
        return usingItem;
    }

    public void prepareClosestSpace() {
        syncWire();
        ac.navro.anticheat.collision.MoveTowardsClosestSpace.prepare(
                livePlayer, session.collisionWorld(), vehicleData != null);
        velocity = livePlayer.velocity().clone();
    }

    public void finishShulkerPush() {
        syncWire();
        ac.navro.anticheat.collision.ShulkerPushPhysics.finish(
                livePlayer, session.collisionWorld(), vehicleData != null);
        position = livePlayer.position().clone();
        boundingBox = livePlayer.boundingBox().clone();
        afterCollision = livePlayer.afterCollision();
        onGround = livePlayer.onGround();
        verticalCollision = livePlayer.verticalCollision();
        horizontalCollision = livePlayer.horizontalCollision();
    }

    public float inputPositionDistance(Vec3 value) {
        return livePlayer.inputPositionDistance(value);
    }

    public Vec3 inputPositionResidual(Vec3 value) {
        return livePlayer.inputPositionResidual(value);
    }

    public boolean doesNotCollide(float x, float y, float z) {
        Box b = boundingBox.offset(x, y, z);


        boolean clear =
                livePlayer.protocolVersion() == 340
                        ? compensatedWorld.collectBlockCollisionEntries(b).isEmpty()
                        : compensatedWorld.noCollision(b);
        return clear && !containsFluid(b);
    }

    public boolean containsFluid(Box b) {
        for (int x = (int) Math.floor(b.minX); x < (int) Math.ceil(b.maxX); x++)
            for (int y = (int) Math.floor(b.minY); y < (int) Math.ceil(b.maxY); y++)
                for (int z = (int) Math.floor(b.minZ); z < (int) Math.ceil(b.maxZ); z++)
                    if (session.world().fluidAt(x, y, z, session.world().dimension()).isFluid())
                        return true;
        return false;
    }

    public void stopRiptide() {
        dirtyRiptide = dirtySpinStop = false;
        autoSpinAttackTicks = 0;
        riptideItem = org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR;
        thisTickRiptideLevel = 0;
        thisTickSpinAttack = thisTickOnGroundSpinAttack = riptideWasInWater = false;
        flags.set("SPIN_ATTACK", false);
        livePlayer.refreshPoseBoundingBox();
    }

    @Override
    public PlayerTeleportAccess getTeleportUtil() {
        return (PlayerTeleportAccess) teleports;
    }

    public org.cloudburstmc.math.vector.Vector3i getBlockPosBelowThatAffectsMyMovement() {
        if (MovementPhysics.usesNativeGroundArithmetic(livePlayer.protocolVersion())) {
            return MovementPhysics.frictionPosition(
                    livePlayer.protocolVersion(), position, boundingBox);
        }
        return PlayerCollisionWorld.blockPosition(position.down(0.1F));
    }
}
