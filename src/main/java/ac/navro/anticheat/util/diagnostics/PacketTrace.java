package ac.navro.anticheat.util.diagnostics;
import ac.navro.anticheat.util.math.Direction;

public record PacketTrace(long sequence, Direction direction, String packetType,
                        long wireTick, long timestampNanos) {
    public enum Direction { CLIENT, BACKEND, PROXY }
}
