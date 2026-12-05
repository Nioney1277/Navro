package ac.navro.proxy.prediction.state;

import ac.navro.proxy.prediction.physics.MovementPhysics;
import ac.navro.anticheat.data.EntityDimensions;
import ac.navro.anticheat.data.vanilla.StatusEffect;
import ac.navro.anticheat.util.math.*;
import ac.navro.proxy.prediction.collision.CollisionPhysicsState;
import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.prediction.compensated.CompensatedInventory;
import ac.navro.proxy.prediction.compensated.world.CompensatedWorldImpl;
import ac.navro.proxy.common.data.NativeIds;
import ac.navro.proxy.common.data.input.PredictionData;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.engine.VelocityCandidate;
import ac.navro.proxy.prediction.engine.VelocityType;
import ac.navro.proxy.prediction.environment.ClimbableBlockPhysics;
import ac.navro.proxy.prediction.environment.FluidMovement;
import ac.navro.proxy.prediction.environment.FluidPredictionState;
import ac.navro.proxy.prediction.environment.StickyBlockPhysics;
import ac.navro.proxy.prediction.physics.GroundTravelPhysics;
import ac.navro.proxy.prediction.physics.RiptidePhysics;
import ac.navro.proxy.prediction.physics.SprintJumpPhysics;
import ac.navro.proxy.network.session.SessionState;
import java.util.*;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.*;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

public final class PredictionContext extends PredictionState {
 public final SessionState session;public final PlayerState wire;
 public final CompensatedWorldImpl compensatedWorld;
 public final CompensatedInventory compensatedInventory;
 public final CollisionPhysicsState collisionPhysics;
 public final Flags flags=new Flags();
 public final Diagnostics movementSampler=new Diagnostics(),trapdoorSampler=movementSampler,swimDebug=movementSampler,itemUseDebug=movementSampler,lavaSampler=movementSampler,ceilingSampler=movementSampler,collisionSampler=movementSampler;
 public final FluidPredictionState fluidPrediction=new FluidPredictionState();
 public final UseState usingItem;
 public Vec3 input=Vec3.ZERO.clone(),stuckSpeedMultiplier=Vec3.ZERO.clone(),lastTickFinalVelocity=Vec3.ZERO.clone();
 public VelocityCandidate uncertainVelocity,certainVelocity;
 public boolean horizontalCollision;
 public Vec3 collisionStartVelocity;
 public boolean collisionStartOnGround,collisionStartSlowed;
 public float collisionAirSlipperiness=Float.NaN;
 public float yaw,pitch,prevYaw,prevPitch,sneakingAttributeModifier,fallDistance;
 public boolean doingInventoryAction,scaffoldingSneakDown,scaffoldingSneaking,scaffoldDescend,dirtySpinStop,dirtyRiptide,thisTickSpinAttack,thisTickOnGroundSpinAttack,riptideWasInWater,hasDepthStrider;
 public int ticksSinceCanSlowdown,scaffoldingSneakHoldTicks,climbJumpDelay,autoSpinAttackTicks,thisTickRiptideLevel,glideBoostTicks;
 public Object inBlockState;public Vector3i cachedOnPos;
 public InputMode inputMode;
 public float missingInputResidual;

 public int legacyFlightInputMask=-1;
 public float legacyFlightFrictionModifier=1F;
 public StickyBlockPhysics.GravityCorrection bounceGravityCorrection;
 public RiptidePhysics.Snapshot riptideTickStartState;
 public org.cloudburstmc.protocol.bedrock.data.inventory.ItemData riptideItem=org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR;
 public PredictionData predictionResult=new PredictionData(Vec3.ZERO.clone(),Vec3.ZERO.clone(),Vec3.ZERO.clone());
 public PredictionContext(SessionState s){this(s,new CompensatedWorldImpl(s.world()),new UseState());}
 private PredictionContext(SessionState s,CompensatedWorldImpl w,UseState use){
  super(w,new PredictionTeleports(s),use);session=s;wire=s.player();compensatedWorld=w;w.bindContext(this);usingItem=use;compensatedInventory=s.inventory();collisionPhysics=wire.collisionPhysics;maxOffset=1.0E-4F;alertThreshold=0;
 }
 public void begin(){
  missingInputResidual=0;
  legacyFlightInputMask=-1;
  legacyFlightFrictionModifier=1F;
  var previous=wire.previousInputRotation();var r=wire.rawInputRotation();
  prevYaw=previous==null?yaw:previous.y();prevPitch=previous==null?pitch:previous.x();
  yaw=r==null?0:r.y();pitch=r==null?0:r.x();
  position=wire.position().clone();boundingBox=wire.boundingBox().clone();dimensions=wire.dimensions();input=wire.input().clone();velocity=wire.velocity().clone();
  unvalidatedPosition=wire.unvalidatedPosition().clone();prevUnvalidatedPosition=wire.previousUnvalidatedPosition();unvalidatedTickEnd=wire.unvalidatedTickEnd();
  tick=wire.tick();tickSinceBlockResync=wire.tickSinceBlockResync;sinceLoadingScreen=wire.sinceLoadingScreen;inputData=wire.inputData();
  vehicleData=wire.vehicleData;doingInventoryAction=wire.doingInventoryAction;inputMode=wire.inputMode();sneakingAttributeModifier=wire.sneakingAttributeModifier;glideBoostTicks=wire.glideBoostTicks();
  onGround=wire.onGround();verticalCollision=wire.verticalCollision();horizontalCollision=wire.horizontalCollision();
  usingItem.snapshot(session.authInputPackets().itemUse().getItemUseTracker().getPredictionItemSlowdownFactor());
  flags.capture();fluidPrediction.load(session.fluidState());
 }
 public void syncWire(){wire.setResolvedPosition(position,boundingBox,false,vehicleData!=null);wire.setVelocity(velocity);wire.setAfterCollision(afterCollision);wire.setCollisionResult(horizontalCollision,verticalCollision,onGround);}
 public void setResolvedMovement(Box box,boolean previous){boundingBox=box.clone();position=box.feetCenter();syncWire();}
 public long aabbResizeRevision(){return wire.aabbResizeRevision();}
 public boolean noClip(){return wire.abilities().contains(Ability.NO_CLIP);}
 public boolean hasInput(PlayerAuthInputData action){return inputData.contains(action);}
 public Set<PlayerAuthInputData> getInputData(){return inputData;}
 public Flags getFlagTracker(){return flags;}
 public boolean isPredictionSprinting(){return wire.predictionSprinting();}
 public boolean isPredictionSwimming(){return wire.predictionSwimming();}
 public void setClientSwimming(boolean value){wire.setClientSwimming(value);}
 public void setPredictionSwimming(boolean value){wire.setPredictionSwimming(value);}
 public boolean hasEffect(int id){return wire.hasEffect(id);}public StatusEffect getEffect(int id){return wire.effect(id);}
 public boolean isInLava(){return tick!=1&&fluidPrediction.liquids.lava().touching();}
 public float getEffectiveGravity(){return getEffectiveGravity(velocity);}
 public float getEffectiveGravity(Vec3 v){return v.y<0&&hasEffect(NativeIds.Effect.SLOW_FALLING)?Math.min(0.08F,0.01F):0.08F;}
 private float attribute(String name,float initial){var a=wire.attributes().get(name);return a==null?initial:a.getValue();}
 public float getSpeed(){return attribute("minecraft:movement",0.1F);}
 public float getUnderwaterSpeed(){return attribute("minecraft:underwater_movement",0.02F);}
 public float getLavaSpeed(){return attribute("minecraft:lava_movement",0.02F);}
 public float getFrictionInfluencedSpeed(float f){
  if(MovementPhysics.usesNativeGroundArithmetic(wire.protocolVersion())) {
   boolean soulSand=compensatedWorld.getBlockState(getBlockPosBelowThatAffectsMyMovement(),0).nativeId()==NativeIds.BlockID.SOUL_SAND;
   return onGround?MovementPhysics.movementSpeed(wire.protocolVersion(), getSpeed(),f,soulSand):MovementPhysics.airSpeed(wire.protocolVersion(), isPredictionSprinting(), getFlagTracker().isFlying());
  }
  if (!onGround) return ac.navro.proxy.prediction.physics.GroundAirPhysics.airSpeed(isPredictionSprinting());
  boolean soulSand=compensatedWorld.getBlockState(GroundTravelPhysics.frictionPosition(position),0).nativeId()==NativeIds.BlockID.SOUL_SAND;
  boolean soulSpeed=CompensatedInventory.getEnchantments(nativeItem(compensatedInventory.armorContainer.get(3).getData())).containsKey(NativeIds.Enchantment.ID_SOUL_SPEED);
  boolean flying=getFlagTracker().isFlying();
  boolean retainGeneric=flying && MovementPhysics.usesNativeGroundSpeed(wire.protocolVersion())
    || MovementPhysics.usesNativeGroundSpeedRounding(wire.protocolVersion()) && (flying || vehicleData != null || flags.has("RIDING"));
  return retainGeneric?ac.navro.proxy.prediction.physics.GroundAirPhysics.movementSpeed(getSpeed(),f,soulSand,soulSpeed)
    :MovementPhysics.movementSpeed(wire.protocolVersion(),getSpeed(),f,soulSand,soulSpeed);
 }
 public org.cloudburstmc.protocol.bedrock.data.inventory.ItemData nativeItem(org.cloudburstmc.protocol.bedrock.data.inventory.ItemData item){return session.authInputPackets().itemUse().nativeItem(item);}
 public boolean onClimbable(){return ClimbableBlockPhysics.isClimbing(this);}
 public float getJumpPower(){return 0.42F*getBlockJumpFactor()+getJumpBoostPower();}
 public float getJumpBoostPower(){return hasEffect(NativeIds.Effect.JUMP_BOOST)?MovementPhysics.jumpBoostPower(wire.protocolVersion(),getEffect(NativeIds.Effect.JUMP_BOOST).amplifier()):0;}
 public boolean canStandOnSnow(){var b=compensatedInventory.armorContainer.get(3).getData();return b!=null&&session.authInputPackets().itemUse().nativeItemId(b)==NativeIds.ItemID.LEATHER_BOOTS;}
 public UseState getItemUseTracker(){return usingItem;}
 public void prepareClosestSpace(){syncWire();ac.navro.proxy.prediction.collision.MoveTowardsClosestSpace.prepare(wire,session.collisionWorld(),vehicleData!=null);velocity=wire.velocity().clone();}
 public void finishShulkerPush(){syncWire();ac.navro.proxy.prediction.collision.ShulkerPushPhysics.finish(wire,session.collisionWorld(),vehicleData!=null);position=wire.position().clone();boundingBox=wire.boundingBox().clone();afterCollision=wire.afterCollision();onGround=wire.onGround();verticalCollision=wire.verticalCollision();horizontalCollision=wire.horizontalCollision();}
 public float inputPositionDistance(Vec3 value){return wire.inputPositionDistance(value);}public Vec3 inputPositionResidual(Vec3 value){return wire.inputPositionResidual(value);}
 public boolean doesNotCollide(float x,float y,float z){
  Box b=boundingBox.offset(x,y,z);


  boolean clear=wire.protocolVersion()==340
    ? compensatedWorld.collectBlockCollisionEntries(b).isEmpty()
    : compensatedWorld.noCollision(b);
  return clear&&!containsFluid(b);
 }
 public boolean containsFluid(Box b){
  for(int x=(int)Math.floor(b.minX);x<(int)Math.ceil(b.maxX);x++)for(int y=(int)Math.floor(b.minY);y<(int)Math.ceil(b.maxY);y++)for(int z=(int)Math.floor(b.minZ);z<(int)Math.ceil(b.maxZ);z++)if(session.world().fluidAt(x,y,z,session.world().dimension()).isFluid())return true;
  return false;
 }
 public void stopRiptide(){dirtyRiptide=dirtySpinStop=false;autoSpinAttackTicks=0;riptideItem=org.cloudburstmc.protocol.bedrock.data.inventory.ItemData.AIR;thisTickRiptideLevel=0;thisTickSpinAttack=thisTickOnGroundSpinAttack=riptideWasInWater=false;flags.set("SPIN_ATTACK",false);wire.refreshPoseBoundingBox();}
 @Override public PredictionTeleports getTeleportUtil(){return (PredictionTeleports)teleports;}

 public final class Flags {
  private final Map<String,Boolean> derived=new HashMap<>();
  public void capture(){derived.clear();}
  public Map<String,Boolean> snapshot(){return Map.copyOf(derived);}
  public void restore(Map<String,Boolean> saved){derived.clear();derived.putAll(saved);}
  private EntityFlag flag(String name){return EntityFlag.valueOf("WALLCLIMBING".equals(name)?"WALL_CLIMBING":"SPIN_ATTACK".equals(name)?"DAMAGE_NEARBY_MOBS":name);}
  public boolean has(String name){return derived.containsKey(name)?derived.get(name):"SPRINTING".equals(name)?wire.predictionSprinting():wire.predictionFlag(flag(name));}
  public boolean has(int bit){if(bit==71)return has("DESCEND_THROUGH_BLOCK");throw new IllegalArgumentException("Unbound prediction flag "+bit);}
  public void set(String name,boolean v){derived.put(name,v);wire.setPredictionFlag(flag(name),v);}
  public void set(int bit,boolean v){if(bit!=71)throw new IllegalArgumentException("Unbound prediction flag "+bit);set("DESCEND_THROUGH_BLOCK",v);}
  public boolean isFlying(){return wire.flying();}
 }
 public static final class UseState implements UsingItem {
  private float factor=1F;
  public void snapshot(float value){factor=value;}
  public boolean hasPredictionItemSlowdown(){return factor!=1F;}
  public float getPredictionItemSlowdownFactor(){return factor;}
 }
 public static final class Diagnostics {
  public void stage(String n,Object...a){}public void decision(String n,Object...a){}public void trial(Object...a){}public void edgeBackoff(Object...a){}
 }
 public static final class PredictionTeleports implements Teleports {
  private final SessionState session;PredictionTeleports(SessionState s){session=s;}
  public boolean isTeleporting(){return session.teleports().isTeleporting();}
  public void rewind(long tick){session.player().requestRewind(tick);}
  public List<Vec3> getTeleportStartVelocities(long tick){return session.teleportStartVelocities(tick);}
 }
    public Vec3 jump(Vec3 vec3) {
        if (this.getFlagTracker().isFlying()) return vec3;
        if (MovementPhysics.usesNativeGroundFinalization(wire.protocolVersion()) && (vehicleData != null || flags.has("RIDING"))) return vec3;


        boolean nativeSwimmingJump = MovementPhysics.usesNativeSwimmingJump(wire.protocolVersion());
        if (wire.protocolVersion() == 332 || wire.protocolVersion() == 340 || wire.protocolVersion() == 354
                || wire.protocolVersion() == 361
                ? hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING)
                    || hasInput(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.START_JUMPING)
                : MovementPhysics.usesNativeFluidTravel(wire.protocolVersion())
                    ? FluidMovement.jumpingInLiquid(this) : ClimbableBlockPhysics.isJumping(this)) {
            final Vec3 swimmingJump = nativeSwimmingJump
                    ? ac.navro.proxy.prediction.environment.FluidPrediction.legacySwimmingJump(vec3,
                        this.isPredictionSwimming(), FluidMovement.legacySwimmingSamples(this).jumpSampleAir(),
                        this.fluidPrediction.swimAmount)
                    : FluidMovement.swimmingJump(vec3, this.fluidPrediction.wasInWater,
                        this.isPredictionSwimming(), this.fluidPrediction.headInWater,
                        this.fluidPrediction.swimAmount);
            if (swimmingJump != null) {

                return swimmingJump;
            }
        }
        final Vec3 blockJump = ClimbableBlockPhysics.applyBlockJump(this, vec3, this.onClimbable());
        if (blockJump != null) return blockJump;




        boolean autoJumping = this.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.AUTO_JUMPING_IN_WATER);
        boolean jumping = this.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.JUMPING)
                || MovementPhysics.usesNativeFluidTravel(wire.protocolVersion())
                && this.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.START_JUMPING);

        boolean canJumpInWater = this.fluidPrediction.wasInWater, canJumpInLava = this.isInLava();
        if ((jumping || autoJumping) && (canJumpInWater || canJumpInLava)) {

            final Vec3 liquidJump = FluidMovement.liquidJump(vec3, canJumpInWater, canJumpInLava,
                    true, false);

            vec3 = liquidJump;

        } else if (this.climbJumpDelay == 0 && this.onGround
                && this.getInputData().contains(org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData.START_JUMPING)) {
            vec3 = this.jumpFromGround(vec3);
        }

        return vec3;
    }

    private Vec3 jumpFromGround(Vec3 vec3) {
        if (wire.protocolVersion() == 313
                && (flags.has("IN_SCAFFOLDING") || flags.has("OVER_SCAFFOLDING"))
                && flags.has(ac.navro.proxy.prediction.collision.ScaffoldingCollision.DESCEND_THROUGH_BLOCK_FLAG)) return vec3;
        if (MovementPhysics.usesNativeGroundArithmetic(wire.protocolVersion())) {
            var effect = getEffect(NativeIds.Effect.JUMP_BOOST);
            return MovementPhysics.jumpFromGround(wire.protocolVersion(), vec3,
                    effect == null ? null : effect.amplifier(), isPredictionSprinting(), yaw);
        }
        float f = this.getJumpPower();
        if (f <= 1.0E-5f) {
            return vec3;
        }
        vec3 = new Vec3(vec3.x, Math.max(f, vec3.y), vec3.z);
        if (this.isPredictionSprinting()) {
            vec3 = SprintJumpPhysics.apply(vec3, this.yaw);
        }

        return vec3;
    }

    public float getBlockJumpFactor() {
        float f = this.compensatedWorld.getBlockState(CompensatedWorldImpl.blockPosition(this.position), 0).getJumpFactor();
        float g = this.compensatedWorld.getBlockState(this.getBlockPosBelowThatAffectsMyMovement(), 0).getJumpFactor();
        return f == 1.0 ? g : f;
    }

    public org.cloudburstmc.math.vector.Vector3i getBlockPosBelowThatAffectsMyMovement() {
        if (MovementPhysics.usesNativeGroundArithmetic(wire.protocolVersion())) {
            return MovementPhysics.frictionPosition(wire.protocolVersion(), position, boundingBox);
        }
        return CompensatedWorldImpl.blockPosition(position.down(0.1F));
    }


}
