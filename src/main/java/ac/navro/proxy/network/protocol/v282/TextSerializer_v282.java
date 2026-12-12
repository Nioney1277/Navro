package ac.navro.proxy.network.protocol.v282;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.common.util.VarInts;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketSerializer;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.common.util.TextConverter;

public class TextSerializer_v282 implements BedrockPacketSerializer<TextPacket> {
    public static final TextSerializer_v282 INSTANCE = new TextSerializer_v282();

    @Override
    public void serialize(ByteBuf buffer, BedrockCodecHelper helper, TextPacket packet) {
        TextPacket.Type type = packet.getType();
        buffer.writeByte(type.ordinal());
        TextConverter converter = helper.getTextConverter();
        CharSequence message = packet.getMessage(CharSequence.class);
        Boolean needsTranslation = converter.needsTranslation(message);
        buffer.writeBoolean(needsTranslation != null ? needsTranslation : packet.isNeedsTranslation());

        switch (type) {
            case CHAT:
            case WHISPER:
            case ANNOUNCEMENT:
                helper.writeString(buffer, packet.getSourceName());
                var identity = packet instanceof Bedrock_v282.Text legacy ? legacy.thirdParty : ThirdPartyIdentity.EMPTY;
                helper.writeString(buffer, identity.name());
                VarInts.writeInt(buffer, identity.platform());
            case RAW:
            case TIP:
            case SYSTEM:
                helper.writeString(buffer, converter.serialize(message));
                break;
            case TRANSLATION:
            case POPUP:
            case JUKEBOX_POPUP:
                String text = converter.serializeWithArguments(message, packet.getParameters());
                helper.writeString(buffer, text);
                helper.writeArray(buffer, packet.getParameters(), helper::writeString);
                break;
            default:
                throw new UnsupportedOperationException("Unsupported TextType " + type);
        }

        helper.writeString(buffer, packet.getXuid());
        helper.writeString(buffer, packet.getPlatformChatId());
    }

    @Override
    public void deserialize(ByteBuf buffer, BedrockCodecHelper helper, TextPacket packet) {
        TextPacket.Type type = TextPacket.Type.values()[buffer.readUnsignedByte()];
        packet.setType(type);
        TextConverter converter = helper.getTextConverter();
        boolean needsTranslation = buffer.readBoolean();
        packet.setNeedsTranslation(needsTranslation);

        switch (type) {
            case CHAT:
            case WHISPER:
            case ANNOUNCEMENT:
                packet.setSourceName(helper.readString(buffer));
                ((Bedrock_v282.Text) packet).thirdParty = new ThirdPartyIdentity(helper.readString(buffer), VarInts.readInt(buffer));
            case RAW:
            case TIP:
            case SYSTEM:
                packet.setMessage(converter.deserialize(helper.readString(buffer), needsTranslation));
                break;
            case TRANSLATION:
            case POPUP:
            case JUKEBOX_POPUP:
                String text = helper.readString(buffer);
                ObjectList<String> parameters = new ObjectArrayList<>();
                helper.readArray(buffer, parameters, helper::readString);
                CharSequence message2 = converter.deserializeWithArguments(text, parameters, needsTranslation);
                packet.setMessage(message2);
                packet.setParameters(parameters);
                break;
            default:
                throw new UnsupportedOperationException("Unsupported TextType " + type);
        }

        packet.setXuid(helper.readString(buffer));
        packet.setPlatformChatId(helper.readString(buffer));
    }
}
