package ac.navro.proxy.network.protocol;

import ac.navro.proxy.network.ConnectionProtocols;


public final class BedrockProtocolCapabilities {
    private BedrockProtocolCapabilities() { }

    private static boolean known(int protocol) { return ConnectionProtocols.accepts(protocol); }


    public static boolean hasLoadingScreenPacket(int protocol) {
        return known(protocol) && protocol >= 712;
    }

    public static boolean usesInitializationToFinishLoading(int protocol) {
        return known(protocol) && !hasLoadingScreenPacket(protocol);
    }


    public static boolean hasLegacyFlightSettings(int protocol) {
        return protocol == 282 || protocol == 291 || protocol == 313;
    }


    public static boolean hasImplicitClientAuthority(int protocol) {
        return protocol == 282 || protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361;
    }

    public static boolean hasCollisionFlags(int protocol) {
        return known(protocol) && protocol >= 729;
    }

    public static boolean hasBlockBreakPrediction(int protocol) {
        return known(protocol) && protocol >= 428;
    }
    public static boolean usesTransactionBlockBreakPrediction(int protocol) {
        return known(protocol) && !hasBlockBreakPrediction(protocol);
    }

    public static boolean hasTransactionPredictionResult(int protocol) {
        return known(protocol) && protocol >= 712;
    }

    public static boolean hasAuthInputPredictionResult(int protocol) {
        return known(protocol) && protocol >= 712;
    }
    public static boolean usesLegacyBlockPlacePrediction(int protocol) {
        return known(protocol) && !hasTransactionPredictionResult(protocol);
    }
    public static boolean hasReportedInputMode(int protocol) {
        return known(protocol) && protocol >= 388;
    }
    public static boolean hasInteractRotation(int protocol) {
        return known(protocol) && protocol >= 748;
    }
    public static boolean hasPredictionCorrection(int protocol) {
        return known(protocol) && ConnectionProtocols.codec(protocol).getPacketDefinition(
                org.cloudburstmc.protocol.bedrock.packet.CorrectPlayerMovePredictionPacket.class) != null;
    }
    public static boolean hasHandledTeleport(int protocol) { return known(protocol) && protocol >= 567; }
    public static boolean requiresHandledTeleport(int protocol, boolean positionOnlyInput) {
        return !positionOnlyInput && (!known(protocol) || hasHandledTeleport(protocol));
    }
    public static boolean hasRawMoveVector(int protocol) { return known(protocol) && protocol >= 766; }
    public static boolean hasAnalogMoveVector(int protocol) { return known(protocol) && protocol >= 575; }
    public static boolean hasMovementEffect(int protocol) { return known(protocol) && protocol >= 748; }
    public static boolean hasMovementPredictionSync(int protocol) { return known(protocol) && protocol >= 776; }
    public static boolean predictionSyncHasFlying(int protocol) { return known(protocol) && protocol >= 786; }
    public static boolean predictionSyncHasExtraScalars(int protocol) { return known(protocol) && protocol >= 975; }
}
