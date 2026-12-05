package ac.navro.proxy.network.protocol;

import org.cloudburstmc.protocol.bedrock.data.auth.AuthPayload;
import org.cloudburstmc.protocol.bedrock.util.ChainValidationResult;

@FunctionalInterface
public interface LoginChainValidator {
    ChainValidationResult validate(AuthPayload payload) throws Exception;
}
