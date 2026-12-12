package ac.navro.anticheat.packets.player;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.data.VelocityCandidate;
import ac.navro.anticheat.util.math.Vec3;

public final class PlayerVelocityPackets {
    private final PlayerSession session;
    private final PlayerSimulation player;
    public PlayerVelocityPackets(PlayerSession session, PlayerSimulation player) {
        this.session=session;
        this.player=player;
    }
    private Vec3 pendingExternalMotion;
    private long externalMotionSequence,consumedExternalMotionSequence=-1;
    private long latestMotionPacketTick;

    private static final class Motion {
        final long sequence, packetTick;
        final VelocityCandidate candidate;
        boolean acknowledged, superseded, predicted;
        Motion(long sequence, long packetTick, VelocityCandidate candidate) {
            this.sequence = sequence; this.packetTick = packetTick; this.candidate = candidate;
        }
    }
    private final java.util.List<Motion> bdsMotions = new java.util.ArrayList<>();

    private final java.util.List<Motion> legacyMotions = new java.util.ArrayList<>();

    public void clearExternalMotion() {
        pendingExternalMotion = null;
        consumedExternalMotionSequence = ++externalMotionSequence;
        bdsMotions.clear();
        legacyMotions.clear();
        var checks = session.player().getCheckHolder();
        if (checks.get(ac.navro.anticheat.check.impl.velocity.VelocityB.class)
                instanceof ac.navro.anticheat.check.impl.velocity.VelocityB check) check.reset();
        if (checks.get(ac.navro.anticheat.check.impl.velocity.VelocityC.class)
                instanceof ac.navro.anticheat.check.impl.velocity.VelocityC check) check.reset();
    }
    public long externalMotionSequence() { return externalMotionSequence; }



    public void excludeBdsCorrectedCandidates(long included, long correctionTick) {
        if (session.backendType() != ac.navro.proxy.network.protocol.BackendType.BDS || included < 0) return;
        for (var motion : bdsMotions) {
            if (motion.sequence > included || motion.packetTick > correctionTick) continue;
            if (player.certainVelocity == motion.candidate) player.certainVelocity = null;
            if (player.uncertainVelocity == motion.candidate) player.uncertainVelocity = null;
        }
    }

    public void consumeBdsCorrectedExternalMotion(long included, long correctionTick) {
        if (session.backendType() != ac.navro.proxy.network.protocol.BackendType.BDS || included < 0) return;
        if (externalMotionSequence <= included && latestMotionPacketTick <= correctionTick)
            pendingExternalMotion = null;
        bdsMotions.removeIf(motion -> {
            boolean includedInBaseline = motion.sequence <= included && motion.packetTick <= correctionTick;
            if (includedInBaseline) {
                motion.superseded = true;
                if (player.certainVelocity == motion.candidate) player.certainVelocity = null;
                if (player.uncertainVelocity == motion.candidate) player.uncertainVelocity = null;
            }
            return includedInBaseline || motion.acknowledged
                    && player.certainVelocity != motion.candidate && player.uncertainVelocity != motion.candidate;
        });
    }
    public Vec3 setbackVelocity(ac.navro.anticheat.teleport.data.RewindHistory frame){
        if(pendingExternalMotion!=null)return pendingExternalMotion.clone();
        return player.certainVelocity!=null?player.certainVelocity.getVelocity().clone():frame.data().tickEnd();
    }
    public void consumeSetbackExternalMotion(ac.navro.anticheat.teleport.data.CorrectionResetData correction){
        long included=correction.externalMotionSequence();consumedExternalMotionSequence=Math.max(consumedExternalMotionSequence,included);
        if(externalMotionSequence<=included)pendingExternalMotion=null;
        if(player.certainVelocity==correction.includedExternalImpulse())player.certainVelocity=null;
    }
    private boolean legacyPositionOnly() {
        int protocol=session.player().protocolVersion();
        return (protocol==282 || protocol==291 || protocol==313 || protocol==332 || protocol==340)
                && session.player().isPositionOnlyInput() && player.vehicleData==null;
    }


    public void predict(Runnable prediction) {
        legacyMotions.removeIf(m -> m.acknowledged || m.superseded || m.sequence<=consumedExternalMotionSequence);
        if (!legacyPositionOnly() || player.certainVelocity!=null || legacyMotions.isEmpty()) {
            prediction.run();return;
        }
        var start=ac.navro.anticheat.prediction.PredictionState.capture(player);
        prediction.run();
        float baseline=Math.max(player.inputPositionDistance(player.position),player.missingInputResidual);
        if (Float.isFinite(baseline) && baseline<player.maxOffset) return;
        var ordinary=ac.navro.anticheat.prediction.PredictionState.capture(player);

        for(var motion:legacyMotions) {
            if(motion.predicted || motion.superseded)continue;
            start.restore(player);player.certainVelocity=motion.candidate;
            prediction.run();
            float error=Math.max(player.inputPositionDistance(player.position),player.missingInputResidual);
            if(!Float.isFinite(error) || error>=player.maxOffset)continue;
            motion.predicted=true;

            for(var older:legacyMotions)if(older.sequence<motion.sequence)older.superseded=true;
            if(motion.sequence==externalMotionSequence)pendingExternalMotion=null;
            trace("external_motion_selected_before_ack",motion.packetTick,motion.sequence,motion.candidate.getVelocity());
            return;
        }
        ordinary.restore(player);
    }

    public void onPacketSend(org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket packet){
        long backendTick=packet.getTick();
        latestMotionPacketTick=backendTick;
        packet.setTick(0);
        final Vec3 motion=new Vec3(packet.getMotion());pendingExternalMotion=motion.clone();long sequence=++externalMotionSequence;
        if(session.player().worldDiagnostics()!=null)session.player().worldDiagnostics().beginMotionTrace();
        trace("external_motion_queued",backendTick,sequence,motion);
        if(motion.x==0 && motion.y==0 && motion.z==0){
            session.player().queueAcknowledgment(packet,()->{if(sequence==externalMotionSequence)pendingExternalMotion=null;});return;
        }
        var velocity=new VelocityCandidate(ac.navro.anticheat.prediction.data.VelocityType.VELOCITY,motion);
        var origin = new Motion(sequence, backendTick, velocity);
        var checks = session.player().getCheckHolder();
        var jumpReset = (ac.navro.anticheat.check.impl.velocity.VelocityB)
                checks.get(ac.navro.anticheat.check.impl.velocity.VelocityB.class);
        var ackDelay = (ac.navro.anticheat.check.impl.velocity.VelocityC)
                checks.get(ac.navro.anticheat.check.impl.velocity.VelocityC.class);
        var delaySample = ackDelay == null ? null : ackDelay.onMotionSent();
        if (session.backendType() == ac.navro.proxy.network.protocol.BackendType.BDS) {
            bdsMotions.removeIf(m -> m.acknowledged && player.certainVelocity != m.candidate
                    && player.uncertainVelocity != m.candidate);
            bdsMotions.add(origin);
        }
        int protocol=session.player().protocolVersion();
        if(protocol==282 || protocol==291 || protocol==313 || protocol==332 || protocol==340) {

            if(legacyMotions.size()>=8)legacyMotions.remove(0);
            legacyMotions.add(origin);
        }
        session.player().queueAcknowledgment(packet,()->{
            origin.acknowledged = true;
            if(sequence==externalMotionSequence)pendingExternalMotion=null;
            if (ackDelay != null) ackDelay.onMotionAcknowledged(delaySample);
            if(sequence>consumedExternalMotionSequence&&!origin.superseded&&!origin.predicted){
                player.certainVelocity=velocity;trace("external_motion_acknowledged",backendTick,sequence,motion);
                if (jumpReset != null) jumpReset.onMotionAcknowledged();
            }
        });
    }
    private void trace(String event,long packetTick,long sequence,Vec3 motion){
        var diagnostics=session.player().worldDiagnostics();
        if(diagnostics!=null)diagnostics.event(event,ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                "packetTick",packetTick,"motionSequence",sequence,"motion",motion.toVector3f(),
                "ackId",session.player().getLatencyTracker().currentAcknowledgmentId()));
    }
}
