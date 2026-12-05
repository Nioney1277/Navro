package ac.navro.proxy.network.packets.other;

import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.network.protocol.ClientSynchronization;
import ac.navro.proxy.common.util.LatencyUtil;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;

public final class NetworkLatencyPackets {
    public static final long LATENCY_MAGNITUDE = 1_000_000L;
    public static final long PS5_LATENCY_MAGNITUDE = 1_000L;
    private static final int DEVICE_OS_PLAYSTATION = 11;
    private static final int V1_19_60 = 567;

    private NetworkLatencyPackets() { }

    public static void onPacketSend(PlayerState player, NetworkStackLatencyPacket packet) {
        if (!ClientSynchronization.supportsResponseBarrier(player.protocolVersion())) return;

        if (!ClientSynchronization.isLatencyBarrier(player.protocolVersion(), packet.isFromServer())) return;
        LatencyUtil latency = player.getLatencyUtil();
        if (player.getEntityBatchEncoder() != null) {
            packet.setFromServer(true);
            return;
        }
        boolean alreadyQueuedAsOurs = latency.hasPending(packet.getTimestamp(), true);
        packet.setFromServer(true);
        if (!alreadyQueuedAsOurs) latency.queue(packet.getTimestamp(), false);
    }

    public static boolean onPacket(PlayerState player, NetworkStackLatencyPacket packet) {


        if (!ClientSynchronization.supportsResponseBarrier(player.protocolVersion())) return false;

        if (!ClientSynchronization.isLatencyBarrier(player.protocolVersion(), packet.isFromServer())) return false;
        LatencyUtil latency = player.getLatencyUtil();
        long id = responseId(player,packet);
        return player.protocolVersion() < V1_19_60
                ? latency.onOrderedResponse() : latency.onResponse(id);
    }

    public static long responseId(PlayerState player, NetworkStackLatencyPacket packet) {
        long magnitude = player.deviceOs() == DEVICE_OS_PLAYSTATION
                ? PS5_LATENCY_MAGNITUDE : LATENCY_MAGNITUDE;
        return packet.getTimestamp() / magnitude;
    }
}
