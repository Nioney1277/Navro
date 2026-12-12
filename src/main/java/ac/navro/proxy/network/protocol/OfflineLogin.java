package ac.navro.proxy.network.protocol;

import java.security.MessageDigest;
import java.util.LinkedHashMap;
import org.cloudburstmc.protocol.bedrock.data.auth.CertificateChainPayload;
import org.cloudburstmc.protocol.bedrock.packet.LoginPacket;
import org.cloudburstmc.protocol.bedrock.util.ChainValidationResult;
import org.cloudburstmc.protocol.bedrock.util.EncryptionUtils;
import org.jose4j.json.JsonUtil;
import org.jose4j.jws.JsonWebSignature;


public final class OfflineLogin {
    private OfflineLogin() { }

    public static ChainValidationResult validate(LoginPacket login) throws Exception {
        if (login.getProtocolVersion() >= 944
                || !(login.getAuthPayload() instanceof CertificateChainPayload payload)
                || payload.getChain().size() != 1)
            throw new IllegalArgumentException("Offline login requires a single legacy self-signed certificate");
        var jwt = new JsonWebSignature();
        jwt.setCompactSerialization(payload.getChain().getFirst());
        if (!"ES384".equals(jwt.getAlgorithmHeaderValue()))
            throw new IllegalArgumentException("Invalid offline login algorithm");
        var signer = EncryptionUtils.parseKey(jwt.getHeader("x5u"));
        jwt.setKey(signer);
        if (!jwt.verifySignature()) throw new IllegalArgumentException("Invalid offline login signature");
        var claims = new LinkedHashMap<>(JsonUtil.parseJson(jwt.getPayload()));
        var identityKey = EncryptionUtils.parseKey((String) claims.get("identityPublicKey"));
        if (!MessageDigest.isEqual(signer.getEncoded(), identityKey.getEncoded()))
            throw new IllegalArgumentException("Offline login signer differs from identity key");
        if (!(claims.get("extraData") instanceof java.util.Map<?, ?> extra))
            throw new IllegalArgumentException("Missing offline identity");
        var identity = new LinkedHashMap<String, Object>();
        for (var entry : extra.entrySet()) identity.put((String) entry.getKey(), entry.getValue());

        identity.put("XUID", "");
        claims.put("extraData", identity);
        claims.remove("xid");
        return new ChainValidationResult(false, claims);
    }

    public static LoginIdentity identity(ChainValidationResult chain) {
        var data = chain.identityClaims().extraData;
        return new LoginIdentity(java.util.Objects.requireNonNull(data.identity, "Missing offline UUID"),
                java.util.Objects.requireNonNull(data.displayName, "Missing offline display name"));
    }
}
