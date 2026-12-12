package ac.navro.proxy.network.protocol.v282;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.v291.Bedrock_v291;
import org.cloudburstmc.protocol.bedrock.packet.*;


public final class Bedrock_v282 {
    private Bedrock_v282() { }

    public static final BedrockCodec CODEC = Bedrock_v291.CODEC.toBuilder()
            .protocolVersion(282).minecraftVersion("1.6.1")
            .updateSerializer(StartGamePacket.class, StartGameSerializer_v282.INSTANCE)
            .updateSerializer(AddPlayerPacket.class, AddPlayerSerializer_v282.INSTANCE)
            .updateFactory(AddPlayerPacket.class, AddPlayer::new).aliasPacket(AddPlayer.class, AddPlayerPacket.class)
            .updateSerializer(TextPacket.class, TextSerializer_v282.INSTANCE)
            .updateFactory(TextPacket.class, Text::new).aliasPacket(Text.class, TextPacket.class)
            .updateSerializer(PlayerListPacket.class, PlayerListSerializer_v282.INSTANCE)
            .updateFactory(PlayerListPacket.class, PlayerList::new).aliasPacket(PlayerList.class, PlayerListPacket.class)
            .deregisterPacket(ScriptCustomEventPacket.class)


            .deregisterPacket(SetScorePacket.class).deregisterPacket(SetScoreboardIdentityPacket.class)
            .build();

    public static final class AddPlayer extends AddPlayerPacket {
        ThirdPartyIdentity thirdParty = ThirdPartyIdentity.EMPTY;
    }

    public static final class Text extends TextPacket {
        ThirdPartyIdentity thirdParty = ThirdPartyIdentity.EMPTY;
    }

    public static final class PlayerList extends PlayerListPacket {
        Map<UUID, ThirdPartyIdentity> thirdParty = new HashMap<>();

        @Override public PlayerList clone() {
            var copy = (PlayerList) super.clone();
            copy.thirdParty = new HashMap<>(thirdParty);
            return copy;
        }
    }
}
