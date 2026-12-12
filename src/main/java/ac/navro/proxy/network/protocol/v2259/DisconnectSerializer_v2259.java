package ac.navro.proxy.network.protocol.v2259;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketSerializer;
import org.cloudburstmc.protocol.bedrock.data.DisconnectFailReason;
import org.cloudburstmc.protocol.bedrock.packet.DisconnectPacket;
import org.cloudburstmc.protocol.common.util.VarInts;


final class DisconnectSerializer_v2259 implements BedrockPacketSerializer<DisconnectPacket> {
    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, DisconnectPacket packet) {
        int reason = packet instanceof Bedrock_v2259.Disconnect disconnect && disconnect.getWireReason() >= 0
                ? disconnect.getWireReason() : packet.getReason().ordinal();
        VarInts.writeInt(buffer, reason);
        VarInts.writeUnsignedInt(buffer, packet.isMessageSkipped() ? 1 : 0);
        if (!packet.isMessageSkipped()) {
            var text = helper.getTextConverter();
            helper.writeString(buffer, text.serialize(packet.getKickMessage(CharSequence.class)));
            helper.writeString(buffer, text.serialize(packet.getFilteredMessage(CharSequence.class)));
        }
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, DisconnectPacket packet) {
        int reason = VarInts.readInt(buffer);
        if (reason < 0) throw new IllegalArgumentException("Invalid disconnect reason");
        ((Bedrock_v2259.Disconnect) packet).setWireReason(reason);
        var reasons = DisconnectFailReason.values();
        packet.setReason(reasons[reason < reasons.length ? reason : 0]);
        packet.setMessageSkipped(VarInts.readUnsignedInt(buffer) != 0);
        if (!packet.isMessageSkipped()) {
            var text = helper.getTextConverter();
            packet.setKickMessage(text.deserialize(helper.readString(buffer)));
            packet.setFilteredMessage(text.deserialize(helper.readString(buffer)));
        }
    }
}
