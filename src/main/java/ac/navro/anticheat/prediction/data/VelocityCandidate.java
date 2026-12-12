package ac.navro.anticheat.prediction.data;

import ac.navro.anticheat.util.math.Vec3;

public final class VelocityCandidate
        implements ac.navro.anticheat.player.data.MovementState.Possibility {
    public static final VelocityCandidate NONE =
            new VelocityCandidate(VelocityType.NORMAL, Vec3.ZERO);
    private final VelocityType type;
    private final Vec3 velocity;
    private boolean twice;

    public VelocityCandidate(VelocityType type, Vec3 velocity) {
        this.type = type;
        this.velocity = velocity;
    }

    public VelocityType getType() {
        return type;
    }

    public Vec3 getVelocity() {
        return velocity;
    }

    public boolean isTwice() {
        return twice;
    }

    public void setTwice(boolean value) {
        twice = value;
    }
}
