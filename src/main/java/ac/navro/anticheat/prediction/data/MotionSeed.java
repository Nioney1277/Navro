package ac.navro.anticheat.prediction.data;

import ac.navro.anticheat.util.math.Vec3;

public record MotionSeed(String source, long tick, Vec3 velocity, boolean authoritative) {
    public MotionSeed {
        velocity = velocity == null ? null : velocity.clone();
    }

    @Override public Vec3 velocity() { return velocity == null ? null : velocity.clone(); }
}
