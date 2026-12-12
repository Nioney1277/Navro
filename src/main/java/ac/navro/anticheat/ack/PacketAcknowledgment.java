package ac.navro.anticheat.ack;
import ac.navro.anticheat.util.diagnostics.PacketTrace;

public record PacketAcknowledgment(long timestamp, boolean fromServer,
                                 PacketTrace.Direction direction, long sequence) {
}
