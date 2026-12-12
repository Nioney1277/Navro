package ac.navro.anticheat.packets.other;

import ac.navro.anticheat.ack.LatencyTracker;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.proxy.network.protocol.ClientSynchronization;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;

public final class NetworkLatencyPackets {
    public static final long LATENCY_MAGNITUDE = 1_000_000L;
    public static final long PS5_LATENCY_MAGNITUDE = 1_000L;
    private static final int DEVICE_OS_PLAYSTATION = 11;

    private NetworkLatencyPackets() { }

    public static void onPacketSend(NavroPlayer player, NetworkStackLatencyPacket packet) {
        if (!ClientSynchronization.supportsResponseBarrier(player.protocolVersion())) return;

        if (!ClientSynchronization.isLatencyBarrier(player.protocolVersion(), packet.isFromServer())) return;
        LatencyTracker latency = player.getLatencyTracker();
        if (player.getEntityBatchEncoder() != null) {
            packet.setFromServer(true);
            return;
        }
        boolean alreadyQueuedAsOurs = latency.hasPending(sentId(player, packet.getTimestamp()), true);
        packet.setFromServer(true);
        if (!alreadyQueuedAsOurs) latency.queue(sentId(player, packet.getTimestamp()), false);
    }

    public static boolean onPacket(NavroPlayer player, NetworkStackLatencyPacket packet) {


        if (!ClientSynchronization.supportsResponseBarrier(player.protocolVersion())) return false;

        if (!ClientSynchronization.isLatencyBarrier(player.protocolVersion(), packet.isFromServer())) return false;
        LatencyTracker latency = player.getLatencyTracker();
        long id = responseId(player,packet);
        return latency.onResponse(id);
    }

    public static long responseMagnitude(NavroPlayer player) {
        return player.deviceOs() == DEVICE_OS_PLAYSTATION ? PS5_LATENCY_MAGNITUDE : LATENCY_MAGNITUDE;
    }

    public static long responseId(NavroPlayer player, NetworkStackLatencyPacket packet) {
        return packet.getTimestamp() / responseMagnitude(player);
    }

    public static long wireTimestamp(NavroPlayer player, long id) {
        return wireTimestamp(player.protocolVersion(), id, responseMagnitude(player));
    }

    public static long wireTimestamp(int protocol, long id) {
        return wireTimestamp(protocol, id, LATENCY_MAGNITUDE);
    }


    public static long wireTimestamp(int protocol, long id, long magnitude) {
        return protocol >= 354 && protocol < 594 ? id * magnitude : id;
    }

    public static long sentId(NavroPlayer player, long wireTimestamp) {
        return sentId(player.protocolVersion(), wireTimestamp, responseMagnitude(player));
    }

    public static long sentId(int protocol, long wireTimestamp) {
        return sentId(protocol, wireTimestamp, LATENCY_MAGNITUDE);
    }

    public static long sentId(int protocol, long wireTimestamp, long magnitude) {
        if (protocol >= 354 && protocol < 594) {

            long echoed = wireTimestamp - Long.remainderUnsigned(wireTimestamp, 1_000L);
            return echoed / magnitude;
        }
        return wireTimestamp;
    }
}
