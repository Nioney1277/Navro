package ac.navro.proxy.network.session;


public record PacketAcknowledgment(long timestamp, boolean fromServer,
                                 PacketTrace.Direction direction, long sequence) {
}
