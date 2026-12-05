package ac.navro.proxy.network.session;


public record PacketAnomaly(long sequence, PacketTrace.Direction direction,
                          String kind, String detail) {
}
