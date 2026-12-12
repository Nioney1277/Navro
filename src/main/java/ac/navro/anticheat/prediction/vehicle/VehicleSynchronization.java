package ac.navro.anticheat.prediction.vehicle;
import ac.navro.anticheat.check.impl.prediction.Phase;
import ac.navro.anticheat.compensated.cache.entity.EntityCache;
import ac.navro.anticheat.data.input.PacketVector3;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.VehicleData;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;

public final class VehicleSynchronization {
    public enum Phase { REMOTE, LINK_PENDING, LOCAL }
    public record ControlStart(Vec3 position, Vec3 velocity, float yaw, Boolean ground, boolean interpolated) { }

    private final EntityCache actor;
    private final NavroPlayer player;
    private VehicleData link;
    private Phase phase = Phase.REMOTE;
    private Boolean ground;
    private Float targetYaw;
    private int yawSteps;
    private long interpolationTick = Long.MIN_VALUE;
    private VehiclePhysics.Boat boat = new VehiclePhysics.Boat();

    public VehicleSynchronization(EntityCache actor, NavroPlayer player) {
        this.actor = actor;
        this.player = player;
    }

    public Phase phase() { return phase; }
    public boolean locallyControlled() { return phase == Phase.LOCAL; }
    public VehiclePhysics.Boat boat() { return boat.copy(); }
    public void publishBoat(VehiclePhysics.Boat value) { boat = value.copy(); }
    public static float controlEndYaw(float yaw) {
        float wrapped = (yaw + 180.0F) % 360.0F;
        if (wrapped < 0) wrapped += 360.0F;
        wrapped -= 180.0F;
        return (byte) ((wrapped / 360.0F) * 256.0F) * 1.40625F;
    }

    public void link(VehicleData ride) {
        if (link == ride && phase != Phase.REMOTE) return;
        link = ride;
        phase = Phase.LINK_PENDING;
    }

    public void endControl(String reason) {
        if (phase == Phase.REMOTE && link == null) return;
        var previous = phase;
        link = null;
        phase = Phase.REMOTE;
        if (targetYaw == null) {
            targetYaw = controlEndYaw(actor.yaw());
            yawSteps = 3;
        }
        var log = player.worldDiagnostics();
        if (log != null) log.event("vehicle_control_released",
                ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                        "vehicle", actor.runtimeId(), "reason", reason, "previousPhase", previous.name(),
                        "position", actor.getCurrent().getPos().toString(), "clientFrame", player.simulationFrame()));
    }

    public void move(Float yaw, boolean ground, boolean interpolate, int steps) {
        this.ground = ground;
        if (yaw == null) return;
        if (interpolate) {
            targetYaw = yaw;
            yawSteps = steps;
        } else {
            actor.yaw(yaw);
            targetYaw = null;
            yawSteps = 0;
        }
    }

    public void tickEntity() {
        var current = actor.getCurrent();
        int steps = current.getInterpolator().getStep();
        current.tick();
        if (steps > 0) {
            actor.motion(new PacketVector3(0, 0, 0));
            interpolationTick = player.tick();
        }
        if (targetYaw != null && yawSteps > 0) {
            actor.yaw(yawSteps == 1 ? targetYaw
                    : actor.yaw() + MathUtil.wrapDegrees(targetYaw - actor.yaw()) * (1.0F / yawSteps));
            if (--yawSteps == 0) targetYaw = null;
        }
        var ride = player.vehicleData;
        if (link != null && (ride != link || !ride.driver || ride.vehicleRuntimeId != actor.runtimeId()
                || ride.vehicleUniqueId != actor.uniqueId())) {
            endControl("ownership_changed");
        }
    }

    public ControlStart takeControl() {
        if (phase != Phase.LINK_PENDING || player.vehicleData != link || link == null || !link.driver
                || link.vehicleRuntimeId != actor.runtimeId() || link.vehicleUniqueId != actor.uniqueId()) return null;
        var motion = actor.motion();
        Vec3 velocity = motion == null ? Vec3.ZERO.clone() : new Vec3(motion.x(), motion.y(), motion.z());
        var start = new ControlStart(actor.getCurrent().getPos().clone(), velocity, actor.yaw(), ground,
                interpolationTick == player.tick());
        actor.getCurrent().getInterpolator().clear();
        targetYaw = null;
        yawSteps = 0;
        phase = Phase.LOCAL;
        return start;
    }

    public void publish(boolean ground) { this.ground = ground; }
}
