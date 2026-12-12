package ac.navro.proxy.network.protocol;

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.EntityDataTypeMap;
import org.cloudburstmc.protocol.bedrock.codec.v291.BedrockCodecHelper_v291;
import org.cloudburstmc.protocol.bedrock.codec.v291.Bedrock_v291;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataFormat;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;


final class FireworkMetadata_v291 extends Bedrock_v291 {
    private static final EntityDataTypeMap FIREWORK_ENTITY_DATA = ENTITY_DATA.toBuilder()
            .insert(EntityDataTypes.FIREWORK_DIRECTION, 17, EntityDataFormat.VECTOR3F)

            .insert(EntityDataTypes.FIREWORK_SHOOTER_ID, 18, EntityDataFormat.LONG)
            .build();

    private FireworkMetadata_v291() { }

    static BedrockCodecHelper createHelper() {
        return createSingleWordHelper(FIREWORK_ENTITY_DATA);
    }


    static BedrockCodecHelper createBaseHelper() {
        return createSingleWordHelper(ENTITY_DATA);
    }

    private static BedrockCodecHelper createSingleWordHelper(EntityDataTypeMap types) {
        return new BedrockCodecHelper_v291(types, GAME_RULE_TYPES) {
            @Override
            public void writeEntityData(ByteBuf buffer, EntityDataMap metadata) {


                if (!metadata.containsKey(EntityDataTypes.FLAGS_2)) {
                    super.writeEntityData(buffer, metadata);
                    return;
                }
                var legacy = new EntityDataMap();
                legacy.putAll(metadata);
                legacy.remove(EntityDataTypes.FLAGS_2);
                super.writeEntityData(buffer, legacy);
            }
        };
    }
}
