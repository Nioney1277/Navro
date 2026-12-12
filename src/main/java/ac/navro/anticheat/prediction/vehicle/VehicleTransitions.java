package ac.navro.anticheat.prediction.vehicle;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.player.data.VehicleData;
import ac.navro.anticheat.teleport.data.TeleportData;
import ac.navro.anticheat.util.math.Vec3;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public final class VehicleTransitions {
    private static final float PLAYER_OFFSET = 1.62001F;
    private final PlayerSession session;
    private VehicleData mount;
    private VehicleData announcedMount;
    private boolean hasAnnouncedMount;
    private TeleportData rideTeleport;
    private TeleportData appliedTeleport;
    private boolean leaveRequested, detached, removalSent;
    private boolean blocked, skipTravel, teleportPlaced;
    private long leaveRevision;
    private boolean awaitingPlacement;
    private boolean nativeBoatExit;
    private Vec3 acknowledgedExit;
    private Vec3 passengerVelocity;
    private boolean passengerGrounded;
    private long passengerInputTick = Long.MIN_VALUE;
    private boolean pendingSprintUncertainty;

    public boolean pendingPlayerSprintUncertainty() { return pendingSprintUncertainty; }
    public void restorePendingPlayerSprintUncertainty(boolean pending) { pendingSprintUncertainty = pending; }

    public void beginPlayerPrediction() {
        if (!pendingSprintUncertainty) return;
        pendingSprintUncertainty = false;
        session.player().beginVehicleSprintUncertainty();
    }

    public VehicleTransitions(PlayerSession session) { this.session = session; }
    public boolean blocked() { return blocked; }
    public boolean skipTravel() { return skipTravel; }
    public TeleportData lastTeleport() { return rideTeleport; }
    public boolean awaitingPlacement() { return awaitingPlacement; }
    public long leaveRevision() { return leaveRevision; }

    public void clear() {
        session.player().clearValidatedSprinting();
        pendingSprintUncertainty = false;
        announcedMount=null;
        hasAnnouncedMount=false;
        awaitingPlacement = false;
        nativeBoatExit = false;
        acknowledgedExit = null;
        passengerVelocity = null;
        passengerInputTick = Long.MIN_VALUE;
        mount = null;
        rideTeleport = null;
        appliedTeleport = null;
        leaveRequested = detached = removalSent = blocked = skipTravel = teleportPlaced = false;
    }

    public void mounted(VehicleData value) {
        session.vehicleHardSetback().mountApplied(value);
        var announced=announcedMount;boolean hasAnnounced=hasAnnouncedMount;
        clear();
        mount = value;
        announcedMount=announced;hasAnnouncedMount=hasAnnounced;
    }


    public VehicleData announceMount(long runtimeId,long uniqueId,boolean driver) {
        var previous=hasAnnouncedMount?announcedMount:session.player().vehicleData;
        if(previous!=null&&previous.vehicleRuntimeId==runtimeId&&previous.vehicleUniqueId==uniqueId&&previous.driver==driver)
            return previous;
        var next=new VehicleData();next.vehicleRuntimeId=runtimeId;next.vehicleUniqueId=uniqueId;next.driver=driver;
        announcedMount=next;hasAnnouncedMount=true;return next;
    }

    public VehicleData announceRemoval(long uniqueId) {
        var previous=hasAnnouncedMount?announcedMount:session.player().vehicleData;
        if(previous==null||previous.vehicleUniqueId!=uniqueId)return null;
        announcedMount=null;hasAnnouncedMount=true;return previous;
    }

    private void trackMount() {
        if (session.player().vehicleData != null && session.player().vehicleData != mount)
            mounted(session.player().vehicleData);
    }

    public void requestExit(long target) {
        trackMount();
        if (mount == null || detached || target != mount.vehicleRuntimeId && target != session.player().runtimeId()) return;
        leaveRequested = true;
        leaveRevision++;
    }


    public void refused(VehicleData expected, long revision) {
        if (mount == expected && session.player().vehicleData == expected && leaveRevision == revision) {
            leaveRequested = false;
            acknowledgedExit = null;
            var actor = session.entity(mount.vehicleRuntimeId);
            if (mount.driver && actor != null && actor.uniqueId() == mount.vehicleUniqueId && actor.boat())
                actor.vehicleSynchronization().link(mount);
        }
    }

    public void teleport(TeleportData data) {
        trackMount();
        rideTeleport = data;
    }

    public void removalSent(long vehicleUniqueId, long riderUniqueId) {
        trackMount();
        if (mount != null && mount.vehicleUniqueId == vehicleUniqueId && riderUniqueId == session.player().uniqueId())
            removalSent = true;
    }


    public void acknowledged(long vehicleUniqueId, VehicleData expected, TeleportData lastTeleport) {
        if(session.vehicleHardSetback().removed(vehicleUniqueId,expected))return;
        trackMount();
        if (nativeBoatExit && mount == expected && expected != null && expected.vehicleUniqueId == vehicleUniqueId
                && session.player().vehicleData == null) {
            trace("vehicle_exit_native_ack", session.player().position());
            return;
        }
        if (mount == null || expected == null || detached || mount.vehicleUniqueId != vehicleUniqueId
                || mount != expected || session.player().vehicleData != mount) return;
        var actor = session.entity(mount.vehicleRuntimeId);
        if (leaveRequested && rideTeleport == null && mount.driver && actor != null
                && actor.uniqueId() == mount.vehicleUniqueId && actor.boat()) {
            acknowledgedExit = BoatDismountPhysics.supportedExit(session, actor);
            if (acknowledgedExit != null) {
                trace("vehicle_exit_native_wait_input", acknowledgedExit);
                return;
            }
        }
        Vec3 position = session.player().position().clone();
        detach(position, false);

        if (rideTeleport != null && rideTeleport.isAccepted()) {
            session.resetVehiclePassengerVelocity();
            placeTeleport();
        } else {


            if (rideTeleport != null) {
                awaitingPlacement = true;
            } else {
                awaitingPlacement = !session.sendVehicleExitPlacement(position);
            }
            trace(awaitingPlacement ? "vehicle_exit_ack_wait_placement" : "vehicle_exit_resync", position);
        }
    }

    private void detach(Vec3 feet, boolean ground) {
        detach(feet, ground, Vec3.ZERO.clone());
    }
    private void detach(Vec3 feet, boolean ground, Vec3 motion) {
        var wire = session.player();
        wire.vehicleData = null;
        wire.setPredictionFlag(EntityFlag.RIDING, false);


        wire.acceptTeleport(feet, ground);
        wire.setVelocity(motion);
        session.resetMovementHistory();
        session.discardVehicleCorrections();
        session.authInputPackets().velocityPackets().clearExternalMotion();
        session.authInputPackets().reset();
        session.authInputPackets().simulation().inBlockState = null;
        session.authInputPackets().simulation().cachedOnPos = null;
        session.authInputPackets().simulation().fallDistance = 0;
        detached = true;
        pendingSprintUncertainty = mount != null;
    }

    public void forceDetach(Vec3 feet,boolean ground) {
        detach(feet,ground);rideTeleport=null;appliedTeleport=null;awaitingPlacement=false;teleportPlaced=false;acknowledgedExit=null;nativeBoatExit=false;
    }
    private void placeTeleport() {
        var destination = rideTeleport;
        detach(destination.getPosition().down(PLAYER_OFFSET), destination.isOnGround());
        session.teleports().setLastKnowValid(destination.getPosition().clone());
        trace("vehicle_exit_teleport", session.player().position());
        rideTeleport = null;
        awaitingPlacement = false;
        teleportPlaced = true;
        appliedTeleport = destination;
    }


    public void prepare(PlayerAuthInputPacket input) {
        blocked = skipTravel = false;
        boolean vehicleInput = input.getInputData().contains(PlayerAuthInputData.IN_CLIENT_PREDICTED_IN_VEHICLE);
        if(session.vehicleHardSetback().waitingForRemoval()){
            blocked=true;
            if (!vehicleInput) endBoatControl();
            return;
        }
        trackMount();
        if (mount == null) return;
        if (vehicleInput) {
            blocked = detached || acknowledgedExit != null;

            if (!detached && rideTeleport != null && rideTeleport.isAccepted()) rideTeleport = null;
            var actor = session.entity(mount.vehicleRuntimeId);
            if (!blocked && mount.driver && actor != null && actor.boat()
                    && actor.uniqueId() == mount.vehicleUniqueId
                    && input.getPredictedVehicle() == mount.vehicleRuntimeId
                    && VehicleControlInput.valid(input) && passengerInputTick != input.getTick()) {
                if (passengerVelocity == null) {
                    passengerVelocity = session.player().velocity().clone();
                    passengerGrounded = session.player().onGround();
                } else passengerVelocity = Vec3.ZERO.clone();
                passengerInputTick = input.getTick();
            }
            return;
        }
        if (detached && teleportPlaced) {
            skipTravel = confirmsPlacement(input);
            teleportPlaced = false;
            return;
        }
        if (rideTeleport != null) {
            if (!rideTeleport.isAccepted()) {
                blocked = true;
                trace("vehicle_exit_wait_teleport", null);
                return;
            }
            placeTeleport();
            teleportPlaced = false;
            skipTravel = confirmsPlacement(input);
            return;
        }
        if (detached) {
            blocked = awaitingPlacement;
            if (blocked) trace("vehicle_exit_wait_placement", null);
            return;
        }


        if (leaveRequested || removalSent) {
            var ride = session.player().vehicleData;
            var actor = ride == null ? null : session.entity(ride.vehicleRuntimeId);
            Vec3 exit = acknowledgedExit != null ? acknowledgedExit.clone() : leaveRequested && ride != null && ride.driver && actor != null
                    && actor.uniqueId() == ride.vehicleUniqueId && actor.boat()
                    && actor.vehicleSynchronization().locallyControlled()
                    ? BoatDismountPhysics.supportedExit(session, actor) : null;
            endBoatControl();
            if (exit != null) {
                Vec3 motion = passengerVelocity == null ? Vec3.ZERO.clone() : passengerVelocity.clone();
                boolean ground = passengerVelocity == null || passengerGrounded;
                detach(exit, ground, motion);
                nativeBoatExit = true;
                acknowledgedExit = null;
                trace("vehicle_exit_native_start", exit);
                return;
            }
            blocked = true;
            trace("vehicle_exit_wait", null);
        }
    }

    private void endBoatControl() {
        var ride = session.player().vehicleData;
        var actor = ride == null ? null : session.entity(ride.vehicleRuntimeId);
        if (ride != null && ride.driver && actor != null && actor.uniqueId() == ride.vehicleUniqueId && actor.boat())
            actor.vehicleSynchronization().endControl("exit_input");
    }

    private boolean confirmsPlacement(PlayerAuthInputPacket input) {
        boolean requiresFlag = ac.navro.proxy.network.protocol.BedrockProtocolCapabilities.requiresHandledTeleport(
                session.player().protocolVersion(),
                input instanceof ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerInput);
        return appliedTeleport!=null&&input.getPosition()!=null&&appliedTeleport.matchesConfirmation(
                new Vec3(input.getPosition()), !requiresFlag || input.getInputData().contains(PlayerAuthInputData.HANDLE_TELEPORT));
    }

    private void trace(String event, Vec3 feet) {
        var log = session.player().worldDiagnostics();
        if (log != null) log.event(event, ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                "vehicle", mount.vehicleRuntimeId, "feet", feet == null ? null : feet.toString(),
                "passengerMotion", passengerVelocity == null ? null : passengerVelocity.toString(),
                "passengerGrounded", passengerGrounded, "passengerInputTick", passengerInputTick));
    }
}
