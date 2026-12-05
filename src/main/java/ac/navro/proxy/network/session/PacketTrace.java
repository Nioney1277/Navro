package ac.navro.proxy.network.session;


public record PacketTrace(long sequence, Direction direction, String packetType,
                        long wireTick, long timestampNanos) {
    public enum Direction { CLIENT, BACKEND, PROXY }
}
