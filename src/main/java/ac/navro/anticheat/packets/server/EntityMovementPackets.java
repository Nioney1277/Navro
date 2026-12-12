package ac.navro.anticheat.packets.server;

import ac.navro.anticheat.compensated.cache.entity.EntityCache;
import ac.navro.anticheat.data.input.PacketVector3;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics;
import ac.navro.anticheat.util.math.Vec3;
import java.util.IdentityHashMap;
import java.util.Map;
import org.cloudburstmc.protocol.bedrock.packet.*;

public final class EntityMovementPackets {
    public record Movement(Vec3 position, Float yaw, boolean onGround, boolean teleport,
                           boolean forceLocal, boolean forceCompletion, boolean interpolate,
                           int steps, float snapDistanceSquared, long sourceTick) {
        public boolean forced() { return teleport || forceLocal; }
    }

    private final NavroPlayer player;
    private final Map<Long, EntityCache> entities;
    private final Map<BedrockPacket, Runnable> sentUpdates = new IdentityHashMap<>();

    public EntityMovementPackets(NavroPlayer player, Map<Long, EntityCache> entities) {
        this.player = player;
        this.entities = entities;
    }

    public static Movement decode(BedrockPacket packet, EntityCache actor, int protocol) {
        if (packet instanceof MoveEntityDeltaPacket move) {
            var flags = move.getFlags();
            boolean modern = protocol >= 2168;
            boolean ground = modern ? move.isOnGround() : flags.contains(MoveEntityDeltaPacket.Flag.ON_GROUND);
            boolean teleport = modern ? move.isForceMove() : flags.contains(MoveEntityDeltaPacket.Flag.TELEPORTING);
            boolean forceLocal = modern ? move.isForceMoveLocalEntity() : flags.contains(MoveEntityDeltaPacket.Flag.FORCE_MOVE_LOCAL_ENTITY);
            boolean completion = modern ? move.isForceCompletion() : flags.contains(MoveEntityDeltaPacket.Flag.FORCE_COMPLETION);
            Vec3 last = actor.getServerPosition();
            var position = new Vec3(flags.contains(MoveEntityDeltaPacket.Flag.HAS_X) ? move.getX() : last.x,
                    flags.contains(MoveEntityDeltaPacket.Flag.HAS_Y) ? move.getY() - actor.getYOffset() : last.y,
                    flags.contains(MoveEntityDeltaPacket.Flag.HAS_Z) ? move.getZ() : last.z);
            Float yaw = null;
            if (flags.contains(MoveEntityDeltaPacket.Flag.HAS_YAW)) yaw = move.getYaw();
            else if (actor.boat()) yaw = actor.serverYaw();
            return new Movement(position, yaw, ground, teleport, forceLocal, completion,
                    !teleport && !forceLocal, (int) Math.max(3L, Math.min(8L, move.getTicks())), 4096, move.getTicks());
        }
        if (packet instanceof MoveEntityAbsolutePacket move) {
            return new Movement(new Vec3(move.getPosition()).down(actor.getYOffset()),
                    move.getRotation() == null ? null : move.getRotation().getY(), move.isOnGround(),
                    move.isTeleported(), move.isForceMove(), move.isForceCompletion(),
                    !move.isTeleported() && !move.isForceMove(), 3, .25F, 0);
        }
        if (packet instanceof MovePlayerPacket move && move.getMode() != MovePlayerPacket.Mode.HEAD_ROTATION
                && actor.getYOffset() == 0) {
            return new Movement(new Vec3(move.getPosition()), null, move.isOnGround(), false, false, false,
                    move.getMode() == MovePlayerPacket.Mode.NORMAL, 3, 4096, move.getTick());
        }
        return null;
    }

    public boolean onPacket(BedrockPacket packet) {
        long runtime;
        if (packet instanceof MoveEntityDeltaPacket move) runtime = move.getRuntimeEntityId();
        else if (packet instanceof MoveEntityAbsolutePacket move) runtime = move.getRuntimeEntityId();
        else if (packet instanceof MovePlayerPacket move) runtime = move.getRuntimeEntityId();
        else if (packet instanceof SetEntityMotionPacket motion) {
            motion(packet, motion);
            return true;
        } else return false;
        var actor = entities.get(runtime);
        if (actor == null || runtime == player.runtimeId()) return true;
        Movement update = decode(packet, actor, player.protocolVersion());
        if (update == null) return true;
        boolean controlledAtSend = controlled(actor);
        long[] sequence = {0};
        long receivedNs = System.nanoTime();
        long[] sentNs = {receivedNs};
        player.queueAcknowledgment(packet, new ac.navro.anticheat.ack.types.EntityInterpolateAck(
                actor.boat() ? actor : null, !update.forced(), false, afterRideCleared -> {
            if (entities.get(runtime) != actor) return;
            boolean applied = update.forced() || !afterRideCleared
                    && (actor.boat() ? !controlled(actor) : !controlledAtSend && !controlled(actor));
            if (applied) applyMovement(actor, update, sequence[0]);
            var log = player.worldDiagnostics();
            if (log != null && (actor.boat() || actor.horse())) log.event("vehicle_entity_move_ack",
                    WorldCollisionDiagnostics.fields("vehicle", runtime, "packet", packet.getClass().getSimpleName(),
                            "position", update.position().toString(), "yaw", update.yaw(), "onGround", update.onGround(),
                            "teleport", update.teleport(), "forceLocal", update.forceLocal(), "forceCompletion", update.forceCompletion(),
                            "applied", applied, "controlledAtSend", controlledAtSend, "controlledAtAck", controlled(actor),
                            "controlPhase", actor.boat() ? actor.vehicleSynchronization().phase().name() : "ride",
                            "receivedNs", receivedNs, "sentNs", sentNs[0], "ackNs", System.nanoTime(),
                            "clientFrame", player.simulationFrame(),
                            "steps", actor.getCurrent().getInterpolator().getStep(), "ackId", player.getLatencyTracker().currentAcknowledgmentId()));
        }));
        sentUpdates.put(packet, () -> {
            sentNs[0] = System.nanoTime();
            if (entities.get(runtime) != actor) return;
            actor.setServerPosition(update.position().clone());
            if (actor.boat() && update.yaw() != null) actor.serverYaw(update.yaw());
            sequence[0] = actor.nextPositionUpdateSequence();
        });
        actor.lastWireTick(update.sourceTick());
        return true;
    }

    private boolean controlled(EntityCache actor) {
        if (actor.boat()) return actor.vehicleSynchronization().locallyControlled();
        return player.vehicleData != null && player.vehicleData.driver && player.vehicleData.vehicleRuntimeId == actor.runtimeId();
    }

    private void applyMovement(EntityCache actor, Movement update, long sequence) {
        if (update.forced()) actor.forcePosition();
        boolean interpolate = update.interpolate()
                && actor.getCurrent().getPos().squaredDistanceTo(update.position()) < update.snapDistanceSquared();
        if (actor.boat()) actor.vehicleSynchronization().move(update.yaw(), update.onGround(), interpolate, update.steps());
        else if (update.yaw() != null) actor.yaw(update.yaw());
        actor.interpolate(update.position().clone(), interpolate, sequence, update.steps());
    }

    public boolean sendVehicleReset(java.util.List<BedrockPacket> packets,
                                    java.util.function.Function<java.util.List<BedrockPacket>, Boolean> transport) {
        MoveEntityAbsolutePacket move = null;
        SetEntityMotionPacket motion = null;
        for (var packet : packets) {
            if (packet instanceof MoveEntityAbsolutePacket value) move = value;
            if (packet instanceof SetEntityMotionPacket value) motion = value;
        }
        var actor = move == null ? null : entities.get(move.getRuntimeEntityId());
        if (actor == null || motion == null || motion.getRuntimeEntityId() != actor.runtimeId())
            return transport.apply(packets);
        Movement raw = decode(move, actor, player.protocolVersion());
        Float yaw = raw.yaw() == null ? null : (byte) (raw.yaw() / 1.40625F) * 1.40625F;
        var update = new Movement(raw.position(), yaw, raw.onGround(), raw.teleport(), raw.forceLocal(),
                raw.forceCompletion(), raw.interpolate(), raw.steps(), raw.snapDistanceSquared(), raw.sourceTick());
        var velocity = PacketVector3.of(motion.getMotion());
        long[] sequence = {0};
        boolean[] state = {false, false, false};
        Runnable apply = () -> {
            if (state[2] || entities.get(actor.runtimeId()) != actor || velocity == null || !velocity.finite()) return;
            state[2] = true;
            applyMovement(actor, update, sequence[0]);
            actor.motion(velocity);
            var log = player.worldDiagnostics();
            if (log != null) log.event("vehicle_proxy_reset_ack", WorldCollisionDiagnostics.fields(
                    "vehicle", actor.runtimeId(), "position", update.position().toString(), "velocity", velocity.toString(),
                    "yaw", update.yaw(), "ackId", player.getLatencyTracker().currentAcknowledgmentId()));
        };
        player.queueAcknowledgment(motion, () -> {
            state[1] = true;
            if (state[0]) apply.run();
        });
        boolean sent = transport.apply(packets);
        if (sent && entities.get(actor.runtimeId()) == actor) {
            actor.setServerPosition(update.position().clone());
            if (actor.boat() && update.yaw() != null) actor.serverYaw(update.yaw());
            sequence[0] = actor.nextPositionUpdateSequence();
        } else if (!sent && player.getEntityBatchEncoder() != null) player.getEntityBatchEncoder().discard(motion);
        state[0] = sent;
        if (sent && state[1]) apply.run();
        return sent;
    }

    private void motion(BedrockPacket packet, SetEntityMotionPacket motion) {
        var actor = entities.get(motion.getRuntimeEntityId());
        if (actor == null || actor.runtimeId() == player.runtimeId()) return;
        var velocity = PacketVector3.of(motion.getMotion());
        long sourceTick = motion.getTick();
        long receivedNs = System.nanoTime();
        player.queueAcknowledgment(packet, () -> {
            if (entities.get(actor.runtimeId()) != actor || velocity == null || !velocity.finite()) return;
            actor.motion(velocity);
            var log = player.worldDiagnostics();
            if (log != null && (actor.boat() || actor.horse())) log.event("vehicle_server_motion",
                    WorldCollisionDiagnostics.fields("vehicle", actor.runtimeId(), "sourceTick", sourceTick,
                            "clientFrame", player.simulationFrame(), "replayed", false, "velocity", velocity.toString(),
                            "receivedNs", receivedNs, "ackNs", System.nanoTime(),
                            "ackId", player.getLatencyTracker().currentAcknowledgmentId()));
        });
        actor.lastWireTick(sourceTick);
    }

    public void afterSend(BedrockPacket packet) {
        Runnable update = sentUpdates.remove(packet);
        if (update != null) update.run();
    }
}
