package ac.navro.proxy.network.protocol;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketSerializer;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.data.LevelEventType;
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket;
import org.cloudburstmc.protocol.common.util.VarInts;


final class LegacyBreakingLevelEventSerializer implements BedrockPacketSerializer<LevelEventPacket> {
    private final BedrockPacketSerializer<LevelEventPacket> delegate;

    LegacyBreakingLevelEventSerializer(BedrockPacketSerializer<LevelEventPacket> delegate) {
        this.delegate = delegate;
    }

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, LevelEventPacket packet) {
        int id = packet.getType() == LevelEvent.BLOCK_START_BREAK ? 3600
                : packet.getType() == LevelEvent.BLOCK_STOP_BREAK ? 3601
                : packet.getType() == LevelEvent.BLOCK_UPDATE_BREAK ? 3602 : -1;
        if (id == -1) {
            delegate.serialize(buffer, helper, packet);
            return;
        }
        VarInts.writeInt(buffer, id);
        helper.writeVector3f(buffer, packet.getPosition());
        VarInts.writeInt(buffer, packet.getData());
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, LevelEventPacket packet) {
        int start = buffer.readerIndex();
        LevelEventType type = switch (VarInts.readInt(buffer)) {
            case 3600 -> LevelEvent.BLOCK_START_BREAK;
            case 3601 -> LevelEvent.BLOCK_STOP_BREAK;
            case 3602 -> LevelEvent.BLOCK_UPDATE_BREAK;
            default -> null;
        };
        if (type == null) {
            buffer.readerIndex(start);
            delegate.deserialize(buffer, helper, packet);
            return;
        }
        packet.setType(type);
        packet.setPosition(helper.readVector3f(buffer));
        packet.setData(VarInts.readInt(buffer));
    }
}
