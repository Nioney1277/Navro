package ac.navro.proxy.network.protocol;

import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.EntityDataTypeMap;
import org.cloudburstmc.protocol.bedrock.codec.v340.BedrockCodecHelper_v340;
import org.cloudburstmc.protocol.bedrock.codec.v354.Bedrock_v354;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataFormat;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataType;


final class HistoricalActorMetadata extends Bedrock_v354 {
    static final EntityDataType<String> NPC_SKIN_ID = new EntityDataType<>(String.class, "NPC_SKIN_ID");



    private static final EntityDataTypeMap NATIVE_ENTITY_DATA = ENTITY_DATA.toBuilder()
            .shift(41, 1)
            .insert(NPC_SKIN_ID, 41, EntityDataFormat.STRING)
            .build();

    private HistoricalActorMetadata() { }

    static BedrockCodecHelper createHelper() {
        return new BedrockCodecHelper_v340(NATIVE_ENTITY_DATA, GAME_RULE_TYPES);
    }
}
