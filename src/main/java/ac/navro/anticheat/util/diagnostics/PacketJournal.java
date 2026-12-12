package ac.navro.anticheat.util.diagnostics;

import ac.navro.anticheat.ack.PacketAcknowledgment;

import org.cloudburstmc.protocol.bedrock.packet.*;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;


public final class PacketJournal {
    private long eventSequence;
    private final Deque<PacketTrace> eventJournal = new ArrayDeque<>();
    private final Deque<PacketAcknowledgment> acknowledgments = new ArrayDeque<>();
    private final Deque<PacketAnomaly> anomalies = new ArrayDeque<>();

    public long recordEvent(PacketTrace.Direction direction, BedrockPacket packet) {
        long tick = -1;
        if (packet instanceof PlayerAuthInputPacket value) tick = value.getTick();
        else if (packet instanceof MovePlayerPacket value) tick = value.getTick();
        else if (packet instanceof CorrectPlayerMovePredictionPacket value) tick = value.getTick();
        else if (packet instanceof NetworkStackLatencyPacket value) tick = value.getTimestamp();
        PacketTrace event =
                new PacketTrace(
                        ++eventSequence,
                        direction,
                        packet.getClass().getSimpleName(),
                        tick,
                        System.nanoTime());
        eventJournal.addLast(event);
        while (eventJournal.size() > 16384) eventJournal.removeFirst();
        return event.sequence();
    }

    public void recordAcknowledgment(
            NetworkStackLatencyPacket packet, PacketTrace.Direction direction, long sequence) {
        acknowledgments.addLast(
                new PacketAcknowledgment(
                        packet.getTimestamp(), packet.isFromServer(), direction, sequence));
        while (acknowledgments.size() > 4096) acknowledgments.removeFirst();
    }

    public void recordAnomaly(
            PacketTrace.Direction direction, long sequence, String kind, String detail) {
        anomalies.addLast(new PacketAnomaly(sequence, direction, kind, detail));
        while (anomalies.size() > 4096) anomalies.removeFirst();
    }

    public List<PacketTrace> events() {
        return List.copyOf(eventJournal);
    }

    public List<PacketAcknowledgment> acknowledgments() {
        return List.copyOf(acknowledgments);
    }

    public List<PacketAnomaly> anomalies() {
        return List.copyOf(anomalies);
    }
}
