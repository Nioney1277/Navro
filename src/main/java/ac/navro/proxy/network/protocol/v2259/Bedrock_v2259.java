package ac.navro.proxy.network.protocol.v2259;

import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.packet.*;


public final class Bedrock_v2259 {
    private Bedrock_v2259() { }

    public static final BedrockCodec CODEC = org.cloudburstmc.protocol.bedrock.codec.v2259.Bedrock_v2259.CODEC.toBuilder()
            .protocolVersion(2259).minecraftVersion("1.26.70")
            .updateSerializer(NetworkSettingsPacket.class, new NetworkSettingsSerializer_v2259())
            .updateFactory(NetworkSettingsPacket.class, NetworkSettings::new)
            .aliasPacket(NetworkSettings.class, NetworkSettingsPacket.class)
            .updateSerializer(DisconnectPacket.class, new DisconnectSerializer_v2259())
            .updateFactory(DisconnectPacket.class, Disconnect::new)
            .aliasPacket(Disconnect.class, DisconnectPacket.class)
            .build();

    public static final class NetworkSettings extends NetworkSettingsPacket {
        private int wireRecoveryProfile = -1;

        public int getWireRecoveryProfile() { return wireRecoveryProfile < 0 ? getSctpRecoveryProfile().ordinal() : wireRecoveryProfile; }

        public void setWireRecoveryProfile(int profile) {
            if (profile < 0 || profile > 255) throw new IllegalArgumentException("Invalid SCTP recovery profile");
            wireRecoveryProfile = profile;
            if (profile < SctpRecoveryProfile.values().length) setSctpRecoveryProfile(SctpRecoveryProfile.values()[profile]);
        }
    }

    public static final class Disconnect extends DisconnectPacket {
        private int wireReason = -1;

        public int getWireReason() { return wireReason; }
        public void setWireReason(int reason) { wireReason = reason; }
    }
}
