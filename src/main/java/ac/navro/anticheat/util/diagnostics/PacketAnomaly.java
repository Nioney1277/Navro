package ac.navro.anticheat.util.diagnostics;


public record PacketAnomaly(long sequence, PacketTrace.Direction direction,
                          String kind, String detail) {
}
