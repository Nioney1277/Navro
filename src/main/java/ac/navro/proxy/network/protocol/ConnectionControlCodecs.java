package ac.navro.proxy.network.protocol;

import ac.navro.proxy.network.ConnectionProtocols;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;


public final class ConnectionControlCodecs {
    private ConnectionControlCodecs() { }

    public static boolean accepts(int protocol) {
        return ConnectionProtocols.accepts(protocol);
    }

    public static BedrockCodec codec(int protocol) {
        return ConnectionProtocols.codec(protocol);
    }
}
