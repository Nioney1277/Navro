package ac.navro.proxy.network.packets.input;

import ac.navro.anticheat.util.math.*;
import ac.navro.proxy.check.api.impl.OffsetHandlerCheck;
import ac.navro.proxy.prediction.collision.Collider;
import ac.navro.proxy.prediction.collision.ProtocolEntityTolerance;
import ac.navro.proxy.prediction.compensated.world.base.CompensatedWorld;
import ac.navro.proxy.common.data.input.PredictionData;
import ac.navro.proxy.common.data.vanilla.GameType;
import ac.navro.proxy.network.packets.input.legacy.LegacyAuthInputPackets;
import ac.navro.proxy.network.packets.player.PlayerVelocityPackets;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.prediction.engine.PredictionRunner;
import ac.navro.proxy.prediction.engine.VelocityCandidate;
import ac.navro.proxy.prediction.environment.FluidMovement;
import ac.navro.proxy.prediction.state.ItemUsePrediction;
import ac.navro.proxy.prediction.state.PredictionContext;
import ac.navro.proxy.network.session.SessionState;
import ac.navro.proxy.check.validator.blockbreak.ServerBreakBlockValidator;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.ChangeDimensionPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public final class AuthInputPackets {
    private final SessionState session;
    private final PredictionContext player;
    private final ItemUsePrediction itemUse;
    private final ac.navro.proxy.prediction.vehicle.VehiclePrediction vehicles;
    private Result lastResult;
    private final PlayerVelocityPackets velocityPackets;
    private final ServerBreakBlockValidator blockBreakValidator;

    public AuthInputPackets(SessionState session) {
        this.session=session;
        this.vehicles=new ac.navro.proxy.prediction.vehicle.VehiclePrediction(session);
        this.player=new PredictionContext(session);
        this.velocityPackets=new PlayerVelocityPackets(session, player);
        this.blockBreakValidator=new ServerBreakBlockValidator(new ServerBreakBlockValidator.Context() {
            public CompensatedWorld world(){return session.world();}
            public Vec3 position(){return session.player().position();}
            public ac.navro.proxy.common.data.vanilla.GameType gameType(){return session.player().gameType();}
            public String name(){return session.player().getName();}
            public void restoreCorrectBlock(org.cloudburstmc.math.vector.Vector3i position){session.restoreCorrectBlock(position);}
        });
        this.itemUse=new ItemUsePrediction(session);
        this.player.phaseObserver=(sample,reason,offset,entry)->{var trace=session.player().worldDiagnostics();if(trace!=null)trace.phase(sample,reason,offset,entry);};
        session.player().setPredictionInputHandler(input -> LegacyAuthInputPackets.processAuthInput(player, itemUse, input));
        session.player().setMovementMetadataContext(new ac.navro.proxy.player.MovementMetadataAdapter(session, itemUse));
        session.player().setPredictionRewind(session::rewindPrediction);
        session.player().getCheckHolder().registerPredictionHandlers(player);
    }
    public ac.navro.proxy.prediction.vehicle.VehiclePrediction vehicles(){return vehicles;}
    public PredictionContext context(){return player;}
    public Result lastResult(){return lastResult;}

    public ItemUsePrediction itemUse(){return itemUse;}
    public void reset(){
        vehicles.reset();
        player.uncertainVelocity=player.certainVelocity=null;
        player.stuckSpeedMultiplier=Vec3.ZERO.clone();player.lastTickFinalVelocity=session.player().velocity().clone();
        player.climbJumpDelay=player.scaffoldingSneakHoldTicks=player.ticksSinceCanSlowdown=0;
        player.bounceGravityCorrection=null;
        player.stopRiptide();
        player.beforeCollision=player.afterCollision=Vec3.ZERO.clone();
        player.velocity=session.player().velocity().clone();
        player.position=session.player().position().clone();player.boundingBox=session.player().boundingBox().clone();player.dimensions=session.player().dimensions();
        player.predictionStartBoundingBox=player.boundingBox.clone();
        player.predictionResult=new PredictionData(Vec3.ZERO.clone(),Vec3.ZERO.clone(),player.velocity.clone());
        player.bestPossibility=new VelocityCandidate(ac.navro.proxy.prediction.engine.VelocityType.NORMAL,Vec3.ZERO.clone());
        lastResult=null;
    }

    public void run(PlayerAuthInputPacket input){
        if (session.player().awaitingRespawnHealth() || session.awaitingBackendSpawnPosition()) return;
        player.begin();
        if(session.vehicleTransitions().blocked()) {vehicles.tickBlockedInput(input);lastResult=null;session.player().completePredictionInput();return;}
        if(session.vehicleTransitions().skipTravel()) {finishPrediction(input);return;}
        if(session.teleports().isTeleporting() || session.teleports().hasPendingBackendRewind() || !session.spawned())return;
        if(player.vehicleData!=null){
            lastResult=vehicles.run(input);
            return;
        }
        vehicles.reset();
        if(session.player().predictionFlag(org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag.SLEEPING))return;
        var predictionStart = session.player().protocolVersion() == 313
                ? ac.navro.proxy.prediction.state.PredictionSnapshot.capture(player) : null;
        try {
        if(session.player().isMovementExempted()){
            if (session.player().protocolVersion() != 313) session.teleports().finishCorrectionCooldown();
            processExemptedMovement(session.player());
            if (session.player().protocolVersion() == 313) session.teleports().finishCorrectionCooldown();
        }else if((!session.player().inLoadingScreen && session.player().sinceLoadingScreen>=2)
                || player.unvalidatedTickEnd.lengthSquared()>0){
            session.vehicleTransitions().beginPlayerPrediction();
            new PredictionRunner(player).run();
            player.syncWire();
        }else{
            player.velocity=Vec3.ZERO.clone();
            player.syncWire();
        }
        } catch (ac.navro.proxy.prediction.environment.FluidModelUnavailable unknown) {
            if (predictionStart != null) predictionStart.restore(player);
            observeUnavailableFluid(unknown);
            return;
        }
        finishPrediction(input);
    }

    private void observeUnavailableFluid(ac.navro.proxy.prediction.environment.FluidModelUnavailable unknown) {
        var wire = session.player();
        session.fluidState().markUnavailable(unknown.result());
        player.fluidPrediction.load(session.fluidState());
        wire.rebasePosition(wire.inputPositionTarget(), false);
        player.position = wire.position().clone();
        player.boundingBox = wire.boundingBox().clone();
        wire.completePredictionInput();
        lastResult = new Result(player.tick, Float.NaN, Float.NaN, null, null,
                false, true, false, unknown.getMessage());
        if (wire.worldDiagnostics() != null) wire.worldDiagnostics().event("fluid_prediction_unavailable",
                ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields(
                        "inputTick", player.tick, "reason", unknown.getMessage()));
    }

    public void processExemptedMovement(){
        var wire=session.player();
        if (session.teleports().isTeleporting() || wire.awaitingRespawnHealth() || session.awaitingBackendSpawnPosition() || !session.spawned()
                || wire.vehicleData!=null || wire.predictionFlag(org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag.SLEEPING)) return;
        player.begin();
        try {
            processExemptedMovement(wire);
        } catch (ac.navro.proxy.prediction.environment.FluidModelUnavailable unknown) {
            observeUnavailableFluid(unknown);
        }
    }

    private void processExemptedMovement(PlayerState wire){
        if(!wire.inLoadingScreen && player.boundingBox.isValid() && !player.noClip()
                && wire.gameType()!=GameType.SPECTATOR
                && (ac.navro.proxy.prediction.physics.FlightPhysics.usesHistoricalFlight(wire.protocolVersion())
                    && wire.flying() || !wire.flying() && !wire.wasFlying())){
            new PredictionRunner(player).run();
            Vec3 target=wire.inputPositionTarget();
            if(player.inputPositionDistance(player.position)<player.maxOffset)
                Collider.acceptInputPosition(wire,session.collisionWorld(),target);
            else wire.rebasePosition(target,false);
            player.lastTickFinalVelocity=wire.hasClientVelocity()?player.unvalidatedTickEnd.clone():player.velocity.clone();
            player.predictionResult=new PredictionData(player.beforeCollision.clone(),player.afterCollision.clone(),
                    player.lastTickFinalVelocity.clone());
        }else{
            wire.setCollisionPenetratingFrames(0);
            player.collisionPhysics.reset();
            player.fallDistance=0;
            FluidMovement.finishInput(player);
            session.fluidState().resetMovement();
            player.fluidPrediction.load(session.fluidState());
            player.fluidPrediction.inputActive=false;
            player.fluidPrediction.swimSpeedMultiplier=1F;
            player.fluidPrediction.waterDrag=0.8F;
            player.bounceGravityCorrection=null;
            player.movementCollisionEntries=java.util.List.of();
            wire.setMovementCollisionEntries(java.util.List.of());
            wire.acceptPosition(player.unvalidatedPosition.clone());
            player.inBlockState=null;
            Vec3 after=player.velocity.y<0 && player.hasInput(PlayerAuthInputData.VERTICAL_COLLISION)
                    ? new Vec3(0,1,0) : Vec3.ZERO.clone();
            player.predictionResult=new PredictionData(Vec3.ZERO.clone(),after,
                    wire.hasClientVelocity()?player.unvalidatedTickEnd.clone():player.velocity.clone());
        }
        player.position=wire.position().clone();
        player.boundingBox=wire.boundingBox().clone();
        player.certainVelocity=null;
        if(wire.hasClientVelocity())player.velocity=player.unvalidatedTickEnd.clone();
        wire.setVelocity(player.velocity);
        player.bestPossibility=VelocityCandidate.NONE;
    }



    public void finishTeleportConfirmation(PlayerAuthInputPacket input) {
        player.begin();
        if(session.player().vehicleData!=null) {
            session.player().completePredictionInput();
            lastResult=new Result(player.tick,player.position.distanceTo(player.unvalidatedPosition),0,
                    player.position.clone(),player.velocity.clone(),true);
            return;
        }
        finishPrediction(input);
    }

    private void finishPrediction(PlayerAuthInputPacket input) {
        if(!session.spawned()) return;
        if (session.player().deferClientStateChecks()) {
            float raw = player.inputPositionDistance(player.position);
            float offset = Math.max(raw, player.missingInputResidual);
            if (session.player().worldDiagnostics() != null) session.player().worldDiagnostics().frame(player, offset);
            var debug = session.player().getCheckHolder().get(ac.navro.proxy.check.impl.prediction.DebugOffsetA.class);
            if (debug instanceof OffsetHandlerCheck handler && session.player().checkEnabled(debug.getClass()))
                handler.onPredictionComplete(offset, false);
            Vec3 predicted = player.position.clone();
            Vec3 velocity = player.lastTickFinalVelocity.clone();


            session.player().rebasePosition(session.player().inputPositionTarget(), false);
            player.position = session.player().position().clone();
            player.boundingBox = session.player().boundingBox().clone();
            session.player().completePredictionInput();
            lastResult = new Result(player.tick, raw, offset, predicted, velocity, true, true);
            return;
        }
        player.insideUnloadedChunk=!player.compensatedWorld.isChunkLoadedAt(player.position.x,player.position.z);
        if(player.insideUnloadedChunk){
            if(session.player().worldDiagnostics()!=null)session.player().worldDiagnostics().terrainWait(player);
            if (session.player().movementPredictionEnabled())
                session.teleports().teleport(session.teleports().getLastKnowValid());
        }
        if(session.teleports().isTeleporting() || session.player().inLoadingScreen)return;


        session.cachePredictionFrame(player);
        float raw=player.inputPositionDistance(player.position),offset=raw;
        player.entityTolerance=session.sampleEntityTolerance().tolerance();
        ac.navro.proxy.prediction.collision.HistoricalEntityTolerance.Result historicalResult=null;
        if(offset>=player.maxOffset) {
            historicalResult=ac.navro.proxy.prediction.collision.HistoricalEntityTolerance.evaluate(session,player);
            if(historicalResult!=null) {
                offset=historicalResult.offset();
                var diagnostics=session.player().worldDiagnostics();
                if(diagnostics!=null) {
                    var candidateBoxes=historicalResult.boxes().entrySet().stream().map(entry->{
                        var box=entry.getValue();
                        return ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields("entity",entry.getKey(),
                                "box",java.util.List.of(box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ));
                    }).toList();
                    diagnostics.event("historical_entity_collision_candidate",
                            ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields(
                                    "inputTick",player.tick,"entities",candidateBoxes,"residual",offset,
                                    "histories",player.collisionPhysics.actors().stream()
                                            .filter(actor->candidateBoxes.stream().anyMatch(box->java.util.Objects.equals(box.get("entity"),actor.runtimeId())))
                                            .map(actor->ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields(
                                                    "entity",actor.runtimeId(),"current",actor.current().toString(),
                                                    "poses",actor.history().stream().map(Object::toString).toList())).toList(),
                                    "predictedPosition",historicalResult.position().toVector3f(),
                                    "predictedVelocity",historicalResult.velocity().toVector3f()));
                }
            }
            else if(player.entityTolerance.collided()) {
                Vec3 boundedPosition=ProtocolEntityTolerance.clampAccepted(player.position,
                        session.player().inputPositionTarget(),player.entityTolerance);
                offset=Math.max(player.inputPositionDistance(boundedPosition),
                        session.player().hasClientVelocity()?ProtocolEntityTolerance.adjustedMotionOffset(
                                player.lastTickFinalVelocity,player.unvalidatedTickEnd,player.entityTolerance):0);
            }
        }
        offset=Math.max(offset,player.missingInputResidual);
        if(session.player().worldDiagnostics()!=null)session.player().worldDiagnostics().frame(player,offset);
        if(session.player().isMovementExempted()){
            session.player().completePredictionInput();
            lastResult=new Result(player.tick,raw,offset,player.position.clone(),player.lastTickFinalVelocity.clone(),true);
            return;
        }
        var elytra=(ac.navro.proxy.check.impl.elytra.ElytraA)session.player().getCheckHolder().get(
                ac.navro.proxy.check.impl.elytra.ElytraA.class);
        if(elytra!=null&&session.player().checkEnabled(elytra.getClass())&&elytra.onPredictionComplete(input)){
            LegacyAuthInputPackets.correctInputData(session.player(),input);
            session.player().completePredictionInput();
            lastResult=new Result(player.tick,raw,offset,player.position.clone(),player.lastTickFinalVelocity.clone(),false);
            return;
        }
        boolean checked=!player.insideUnloadedChunk && player.vehicleData==null
                && session.player().gameType()!=GameType.SPECTATOR && !session.teleports().isTeleporting();
        for(var check:session.player().getCheckHolder().values()){
            if(check instanceof OffsetHandlerCheck handler && session.player().checkEnabled(check.getClass()))
                handler.onPredictionComplete(offset,checked);
        }
        boolean blockPush=player.collisionPhysics.pushedByBlock();
        boolean canAcceptClientMovement=session.teleports().canAcceptClientMovement();
        boolean acceptedHistoricalCollision=false;
        if(historicalResult!=null && offset<player.maxOffset && canAcceptClientMovement && !blockPush){
            Vec3 position=historicalResult.position(),motion=historicalResult.velocity();
            session.player().rebasePosition(position,false);session.player().setVelocity(motion);
            player.collisionPhysics.acceptClientPosition();player.velocity=motion.clone();
            player.lastTickFinalVelocity=motion.clone();
            player.position=position.clone();player.boundingBox=session.player().boundingBox().clone();
            player.horizontalCollision=historicalResult.horizontal();player.verticalCollision=historicalResult.vertical();
            player.onGround=historicalResult.grounded();player.afterCollision=historicalResult.movement().clone();
            session.player().setCollisionResult(player.horizontalCollision,player.verticalCollision,player.onGround);
            session.player().setAfterCollision(player.afterCollision);
            player.predictionResult=new PredictionData(player.beforeCollision.clone(),player.afterCollision.clone(),motion.clone());
            session.acceptValidatedMovementBaseline(session.player().snapshotAabb(),session.playerYOffset());
            acceptedHistoricalCollision=true;
        }else if(player.entityTolerance.collided()){
            if(canAcceptClientMovement&&!blockPush){
                Vec3 position=ProtocolEntityTolerance.clampAccepted(player.position,player.unvalidatedPosition,player.entityTolerance);
                Vec3 motion=session.player().hasClientVelocity()?ProtocolEntityTolerance.clampAccepted(
                        player.lastTickFinalVelocity,player.unvalidatedTickEnd,player.entityTolerance):player.lastTickFinalVelocity.clone();
                session.player().rebasePosition(position,false);session.player().setVelocity(motion);
                player.collisionPhysics.acceptClientPosition();player.velocity=motion.clone();player.lastTickFinalVelocity=motion.clone();
                session.acceptValidatedMovementBaseline(session.player().snapshotAabb(),session.playerYOffset());
            }
        }else if(canAcceptClientMovement && session.player().hasClientVelocity()
                && player.velocity.distanceTo(player.unvalidatedTickEnd)<player.maxOffset){
            player.velocity=player.unvalidatedTickEnd.clone();session.player().setVelocity(player.velocity);
        }
        if (!session.player().movementPredictionEnabled() && canAcceptClientMovement) {
            session.player().rebasePosition(session.player().inputPositionTarget(), false);
            if (session.player().hasClientVelocity()) session.player().setVelocity(player.unvalidatedTickEnd.clone());
        }
        LegacyAuthInputPackets.correctInputData(session.player(), input);
        if(!acceptedHistoricalCollision && !player.entityTolerance.collided() && offset<player.maxOffset && canAcceptClientMovement)
            ac.navro.proxy.prediction.collision.Collider.acceptInputPosition(session.player(),session.collisionWorld(),session.player().inputPositionTarget());
        session.teleports().finishCorrectionCooldown();
        session.player().completePredictionInput();
        lastResult=new Result(player.tick,raw,offset,player.position.clone(),player.lastTickFinalVelocity.clone(),!session.teleports().isTeleporting());
    }
    public record Result(long tick,float rawOffset,float checkedOffset,Vec3 predictedPosition,Vec3 predictedVelocity,
                         boolean accepted,boolean observational,boolean modelAvailable,String unavailableReason){
        public Result(long tick,float rawOffset,float checkedOffset,Vec3 predictedPosition,Vec3 predictedVelocity,boolean accepted,boolean observational){
            this(tick,rawOffset,checkedOffset,predictedPosition,predictedVelocity,accepted,observational,true,null);
        }
        public Result(long tick,float rawOffset,float checkedOffset,Vec3 predictedPosition,Vec3 predictedVelocity,boolean accepted){
            this(tick,rawOffset,checkedOffset,predictedPosition,predictedVelocity,accepted,false);
        }
    }
    public PlayerVelocityPackets velocityPackets(){return velocityPackets;}



    public void beforeInput(PlayerAuthInputPacket input){
        boolean digging=input.getInputData().contains(PlayerAuthInputData.PERFORM_BLOCK_ACTIONS);
        long revision=session.world().bucketPredictionRevision();
        blockBreakValidator.handle(input);
        var log=session.player().worldDiagnostics();
        if(digging && log!=null)log.event("block_break_validated",
                ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields(
                        "inputTick",input.getTick(),"actions",input.getPlayerActions().toString(),
                        "revisionBefore",revision,"revisionAfter",session.world().bucketPredictionRevision()));
        var report = session.player().predictionSync().consume();
        if (report != null && log != null) log.predictionSyncAtInput(input.getTick(), report);
    }

    public static void onPacketSend(PlayerState player, CompensatedWorld world,
                                     ChangeDimensionPacket packet, Runnable acknowledgedReset) {
        final int dimension = packet.getDimension();
        final Integer loadingScreenId = packet.getLoadingScreenId();
        player.queueAcknowledgment(packet, () -> {
            if (dimension != world.dimension()) {
                player.currentLoadingScreen = loadingScreenId;
                player.inLoadingScreen = true;
                player.loadingScreenStartMs=System.currentTimeMillis();
            }


            acknowledgedReset.run();
        });
    }
}
