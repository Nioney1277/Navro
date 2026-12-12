package ac.navro.proxy.network.protocol.v2259;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.v554.serializer.NetworkSettingsSerializer_v554;
import org.cloudburstmc.protocol.bedrock.packet.NetworkSettingsPacket;


final class NetworkSettingsSerializer_v2259 extends NetworkSettingsSerializer_v554 {
    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, NetworkSettingsPacket packet) {
        super.serialize(buffer, helper, packet);
        buffer.writeByte(packet instanceof Bedrock_v2259.NetworkSettings settings
                ? settings.getWireRecoveryProfile() : packet.getSctpRecoveryProfile().ordinal());
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, NetworkSettingsPacket packet) {
        super.deserialize(buffer, helper, packet);
        ((Bedrock_v2259.NetworkSettings) packet).setWireRecoveryProfile(buffer.readUnsignedByte());
    }
}
