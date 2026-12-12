package ac.navro.proxy.network.protocol;

import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.v486.serializer.ScriptMessageSerializer_v486;
import org.cloudburstmc.protocol.bedrock.data.PacketRecipient;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;


public final class BackendBridgeCodec {
    public static final int MESSAGE_ID = 0xb1;

    private BackendBridgeCodec() { }

    static BedrockCodec adapt(BedrockCodec codec) {
        if (codec.getPacketDefinition(ScriptMessagePacket.class) != null) return codec;
        if (codec.getPacketDefinition(MESSAGE_ID) != null)
            throw new IllegalStateException("Bridge packet ID occupied in protocol " + codec.getProtocolVersion());
        return codec.toBuilder().registerPacket(ScriptMessagePacket::new,
                ScriptMessageSerializer_v486.INSTANCE, MESSAGE_ID, PacketRecipient.BOTH).build();
    }


    public static boolean unsupportedClientPacket(BedrockCodec clientCodec, BedrockPacket packet) {
        return packet instanceof UnknownPacket unknown && unknown.getPacketId() == MESSAGE_ID
                || packet instanceof ScriptMessagePacket
                && clientCodec.getPacketDefinition(ScriptMessagePacket.class) == null;
    }
}
