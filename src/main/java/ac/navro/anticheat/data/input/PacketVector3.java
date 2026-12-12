package ac.navro.anticheat.data.input;


public record PacketVector3(float x, float y, float z) {
    public static PacketVector3 of(org.cloudburstmc.math.vector.Vector3f value) {
        return value == null ? null : new PacketVector3(value.getX(), value.getY(), value.getZ());
    }

    public boolean finite() {
        return Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z);
    }
}
