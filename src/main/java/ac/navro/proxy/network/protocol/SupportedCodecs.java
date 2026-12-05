package ac.navro.proxy.network.protocol;

import java.util.Comparator;
import java.util.List;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.v898.Bedrock_v898;

public final class SupportedCodecs {
    private static final List<BedrockCodec> CODECS = java.util.stream.IntStream.of(
            291, 313, 332, 340, 354, 361, 388, 389, 390, 407, 408, 419, 422, 428, 431, 440, 448, 465, 471, 475, 486, 503, 527, 534, 544, 545, 554, 557, 560, 567, 568, 575, 582, 589, 594, 618, 622, 630, 649, 662, 671, 685, 686, 712, 729, 748, 766, 776, 786, 800, 818, 819, 827, 844, 859, 860, 898, 924, 944, 975, 1001, 2168, 2169, 2193, 2225)
            .mapToObj(ac.navro.proxy.network.ConnectionProtocols::codec).map(SupportedCodecs::adapt)
            .sorted(Comparator.comparingInt(BedrockCodec::getProtocolVersion)).toList();

    private static BedrockCodec adapt(BedrockCodec codec) {
        var builder = codec.toBuilder();
        if (codec.getProtocolVersion() == 291) {
            builder.helper(FireworkMetadata_v291::createHelper);
        }
        if (codec.getProtocolVersion() == 354) {
            builder.helper(HistoricalActorMetadata::createHelper);
        }
        if (BedrockProtocolCapabilities.hasMovementPredictionSync(codec.getProtocolVersion())) {
            builder.updateSerializer(org.cloudburstmc.protocol.bedrock.packet.MovementPredictionSyncPacket.class,
                            new ac.navro.proxy.network.protocol.MovementPredictionSyncSerializer(codec.getProtocolVersion()))
                    .updateFactory(org.cloudburstmc.protocol.bedrock.packet.MovementPredictionSyncPacket.class,
                            ac.navro.proxy.network.packets.input.ClientMovementPredictionSyncPacket::new)
                    .aliasPacket(ac.navro.proxy.network.packets.input.ClientMovementPredictionSyncPacket.class,
                            org.cloudburstmc.protocol.bedrock.packet.MovementPredictionSyncPacket.class);
        }
        if (codec.getProtocolVersion() >= 898) {
            builder.updateSerializer(org.cloudburstmc.protocol.bedrock.packet.AvailableCommandsPacket.class,
                    new ac.navro.proxy.network.protocol.LosslessAvailableCommandsSerializer(codec.getProtocolVersion()));
        }
        return builder.build();
    }

    private SupportedCodecs() {
    }

    public static BedrockCodec forProtocol(int protocolVersion) {


        if (protocolVersion == 2192) {
            return forProtocol(2193);
        }
        return CODECS.stream()
                .filter(codec -> codec.getProtocolVersion() == protocolVersion)
                .findFirst()
                .orElse(null);
    }

    public static BedrockCodec forBackend(int protocolVersion, BackendType backend) {
        java.util.Objects.requireNonNull(backend);
        return forProtocol(protocolVersion);
    }

    public static BedrockCodec fallback(int protocolVersion) {
        BedrockCodec configured = forProtocol(protocolVersion);
        return configured != null ? configured : CODECS.get(CODECS.size() - 1);
    }

    public static int defaultRaknetProtocol() {
        return Bedrock_v898.CODEC.getRaknetProtocolVersion();
    }
}
