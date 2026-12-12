package ac.navro.anticheat.data.input;


public record PacketVector2(float x, float y) {
    public static PacketVector2 of(org.cloudburstmc.math.vector.Vector2f value) {
        return value == null ? null : new PacketVector2(value.getX(), value.getY());
    }

    public boolean finite() {
        return Float.isFinite(x) && Float.isFinite(y);
    }
}
