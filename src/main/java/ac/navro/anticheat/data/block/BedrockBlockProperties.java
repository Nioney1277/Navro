package ac.navro.anticheat.data.block;

import ac.navro.anticheat.data.protocol.ProtocolDataCache;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.cloudburstmc.nbt.NbtMap;


public final class BedrockBlockProperties {
    public static final long PREVENT_JUMPING = 0x40000000L;
    public static final long CHECK_BELOW = 0x80L;
    private static final String ROOT = "/navro/physical-properties/";
    private static final ProtocolDataCache<Map<Key, Properties>> TABLES = new ProtocolDataCache<>();
    private static final Map<Integer, Entry> INDEX = index();

    private BedrockBlockProperties() { }

    public record FieldOrigins(String friction, String hardness, String propertyMask, String material) { }

    public record Properties(long propertyMask, float friction, int materialType, int materialFlags, float hardness,
                             FieldOrigins origins, Long nativePropertyMask) {

        public Properties(long propertyMask, float friction, int materialType, int materialFlags, float hardness) {
            this(propertyMask, friction, materialType, materialFlags, hardness,
                    new FieldOrigins("unspecified", "unspecified", "unspecified", "unspecified"), null);
        }
        public boolean has(long property) { return (propertyMask & property) != 0; }
        public boolean blocksMotion() { return (materialFlags & 4) != 0; }
        public boolean solid() { return (materialFlags & 16) != 0; }
        public boolean liquid() { return (materialFlags & 2) != 0; }
    }

    private record Key(String name, NbtMap states, Short legacyData) {
        @Override public int hashCode() { return BlockStateIdentityHash.of(name, states, legacyData); }
        static Key of(NbtMap tag) {
            boolean modern = tag.get("states") instanceof NbtMap;
            boolean legacy = tag.get("val") instanceof Short;
            if (modern == legacy || tag.containsKey("val") && !legacy
                    || tag.containsKey("states") && !modern || !(tag.get("name") instanceof String)) return null;
            return new Key(tag.getString("name"), modern ? tag.getCompound("states") : null,
                    legacy ? (Short) tag.get("val") : null);
        }
    }
    private record Entry(String sha256, String binarySha256, int count) { }

    public static boolean available(int protocol) { return INDEX.containsKey(protocol); }
    public static int size(int protocol) { return TABLES.get(protocol, BedrockBlockProperties::load).size(); }

    static Properties forState(int protocol, NbtMap state) {
        if (state == null || !available(protocol)) return null;
        Key key = Key.of(state);
        return key == null ? null : TABLES.get(protocol, BedrockBlockProperties::load).get(key);
    }


    static java.util.function.Function<NbtMap,Properties> lookup(int protocol) {
        if(!available(protocol))return state->null;
        var table=TABLES.get(protocol,BedrockBlockProperties::load);
        return state->{
            Key key=Key.of(state);
            return key==null?null:table.get(key);
        };
    }

    private static Map<Integer, Entry> index() {
        try (var raw = BedrockBlockProperties.class.getResourceAsStream(ROOT + "index.json")) {
            if (raw == null) throw new IOException("Missing physical property index");
            var result = new HashMap<Integer, Entry>();
            try (var reader = new InputStreamReader(raw, StandardCharsets.UTF_8)) {
                for (var value : JsonParser.parseReader(reader).getAsJsonArray()) {
                    var row = value.getAsJsonObject();
                    int protocol = row.get("protocol").getAsBigDecimal().intValueExact();
                    var entry = new Entry(row.get("sha256").getAsString(), row.get("binarySha256").getAsString(),
                            row.get("stateRows").getAsBigDecimal().intValueExact());
                    if (protocol <= 0 || !OriginalBdsBlockTables.available(protocol)
                            || entry.count < 1 || entry.count > 131072
                            || !entry.sha256.matches("[0-9a-f]{64}") || !entry.binarySha256.matches("[0-9a-f]{64}")
                            || result.putIfAbsent(protocol, entry) != null)
                        throw new IOException("Invalid physical property index");
                }
            }
            return Map.copyOf(result);
        } catch (IOException | RuntimeException error) {
            throw new IllegalStateException("Cannot read Bedrock physical property index", error);
        }
    }

    private static Map<Key, Properties> load(int protocol) {
        Entry entry = INDEX.get(protocol);
        if (entry == null) return Map.of();
        try (var raw = BedrockBlockProperties.class.getResourceAsStream(ROOT + "block-properties-" + protocol + ".json.gz")) {
            if (raw == null) throw new IOException("Missing indexed physical property table");
            byte[] bytes = raw.readAllBytes();
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(entry.sha256))
                throw new IOException("Changed physical property table");


            var original=OriginalBdsBlockTables.forProtocol(protocol);
            var document=new JsonObject();
            var table = new HashMap<Key, Properties>(entry.count * 2);
            var fieldOrigins = new HashMap<FieldOrigins, FieldOrigins>();
            try (var reader = new JsonReader(new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(bytes)), StandardCharsets.UTF_8))) {
                reader.beginObject();
                while(reader.hasNext()) {
                    String field=reader.nextName();
                    if(!field.equals("records")) {
                        if(field.equals("schema")||field.equals("protocol")||field.equals("binarySha256")||field.equals("stateRows"))
                            document.add(field,JsonParser.parseReader(reader));
                        else reader.skipValue();
                        continue;
                    }
                    reader.beginArray();
                    while(reader.hasNext()) {
                        var row=JsonParser.parseReader(reader).getAsJsonObject();
                        readEntry(row,table,fieldOrigins,original);
                    }
                    reader.endArray();
                }
                reader.endObject();
                if(reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException("Trailing physical property data");
            }
            if (!"navro-physical-properties/v1".equals(document.get("schema").getAsString())
                    || document.get("protocol").getAsBigDecimal().intValueExact() != protocol
                    || !document.get("binarySha256").getAsString().equals(entry.binarySha256)
                    || document.get("stateRows").getAsBigDecimal().intValueExact() != entry.count
                    || original.size() != entry.count)
                throw new IOException("Incompatible physical property table");
            if (table.size() != entry.count) throw new IOException("Incomplete physical property table");
            return Map.copyOf(table);
        } catch (IOException | NoSuchAlgorithmException | RuntimeException error) {
            throw new IllegalStateException("Cannot load Bedrock physical properties for protocol " + protocol, error);
        }
    }

    private static void readEntry(JsonObject row,Map<Key,Properties> table,Map<FieldOrigins,FieldOrigins> fieldOrigins,
                          OriginalBdsBlockTables.Table original) throws IOException {
        if (!(typed(row.getAsJsonObject("nbt")) instanceof NbtMap state))
            throw new IOException("Invalid physical state");
        Key key = Key.of(state);
        long mask = row.get("propertyMask").getAsBigDecimal().longValueExact();
        Long nativeMask = row.has("nativePropertyMask") && !row.get("nativePropertyMask").isJsonNull()
                ? row.get("nativePropertyMask").getAsBigDecimal().longValueExact() : null;
        float friction = row.get("friction").getAsFloat(), hardness = row.get("hardness").getAsFloat();
        int material = row.get("materialType").getAsBigDecimal().intValueExact();
        int flags = row.get("materialFlags").getAsBigDecimal().intValueExact();
        var sources = row.getAsJsonObject("origins");
        var origins = new FieldOrigins(origin(sources,"friction"), origin(sources,"hardness"),
                origin(sources,"propertyMask"), origin(sources,"material"));
        origins = fieldOrigins.computeIfAbsent(origins, existing -> existing);
        Float originalHardness = original.hardness(state);
        if (key == null || !key.name.startsWith("minecraft:") || !Float.isFinite(friction)
                || friction < 0 || friction > 2 || material < -1 || flags < 0 || (flags & ~63) != 0
                || !Float.isFinite(hardness) || hardness < -1 || originalHardness == null
                || Float.floatToRawIntBits(originalHardness) != Float.floatToRawIntBits(hardness)
                || nativeMask != null && nativeMask.longValue() != mask)
            throw new IOException("Invalid or foreign physical property entry");
        if (table.putIfAbsent(key, new Properties(mask,friction,material,flags,hardness,origins,nativeMask)) != null)
            throw new IOException("Duplicate physical state");
    }

    private static String origin(JsonObject sources, String field) throws IOException {
        String value = sources.get(field).getAsString();
        if (value.isBlank()) throw new IOException("Missing physical field origin");
        return value;
    }

    private static Object typed(JsonObject tag) throws IOException {
        var value = tag.get("value");
        return switch (tag.get("type").getAsString()) {
            case "byte" -> value.getAsBigDecimal().byteValueExact();
            case "short" -> value.getAsBigDecimal().shortValueExact();
            case "int" -> value.getAsBigDecimal().intValueExact();
            case "long" -> value.getAsBigDecimal().longValueExact();
            case "float" -> value.getAsFloat();
            case "double" -> value.getAsDouble();
            case "string" -> value.getAsString();
            case "compound" -> {
                var builder = NbtMap.builder();
                for (var item : value.getAsJsonObject().entrySet())
                    builder.put(item.getKey(), typed(item.getValue().getAsJsonObject()));
                yield builder.build();
            }
            default -> throw new IOException("Unsupported physical state NBT type");
        };
    }
}
