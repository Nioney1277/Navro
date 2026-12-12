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


public final class OriginalBdsBlockTables {
    private static final String ROOT = "/navro/original-bds/";
    private static final ProtocolDataCache<Table> TABLES = new ProtocolDataCache<>();
    private static final Map<Integer, Entry> INDEX = index();

    private OriginalBdsBlockTables() { }

    private record Key(String name, NbtMap states, Short legacyData) {
        @Override public int hashCode() { return BlockStateIdentityHash.of(name, states, legacyData); }
        static Key of(NbtMap tag) {
            boolean modern = tag.get("states") instanceof NbtMap;
            boolean legacy = tag.get("val") instanceof Short;
            if (modern == legacy || tag.containsKey("val") && !legacy
                    || tag.containsKey("states") && !modern) return null;
            return new Key(tag.getString("name"), modern ? tag.getCompound("states") : null,
                    legacy ? (Short) tag.get("val") : null);
        }
    }

    private record Entry(String file, String sha256, String binarySha256, int count) { }


    static final class Table {
        private final Map<Key,Float> entries;
        private Table(Map<Key,Float> entries) { this.entries=entries; }
        int size() { return entries.size(); }
        Float hardness(NbtMap state) {
            Key key=Key.of(state);
            return key==null?null:entries.get(key);
        }
    }
    static Table forProtocol(int protocol) { return TABLES.get(protocol,OriginalBdsBlockTables::load); }

    public static boolean available(int protocol) { return INDEX.containsKey(protocol); }

    public static int size(int protocol) { return forProtocol(protocol).size(); }

    public static Float hardness(int protocol, NbtMap state) {
        if (state == null || !available(protocol)) return null;
        return forProtocol(protocol).hardness(state);
    }

    private static Map<Integer, Entry> index() {
        try (var raw = OriginalBdsBlockTables.class.getResourceAsStream(ROOT + "index.json")) {
            if (raw == null) throw new IOException("Missing original BDS source index");
            var result = new HashMap<Integer, Entry>();
            try (var reader = new InputStreamReader(raw, StandardCharsets.UTF_8)) {
                for (var value : JsonParser.parseReader(reader).getAsJsonArray()) {
                    var row = value.getAsJsonObject();
                    int protocol = row.get("protocol").getAsInt();
                    String file = "block-properties-" + protocol + ".json.gz";
                    var entry = new Entry(file, row.get("sha256").getAsString(),
                            row.get("binarySha256").getAsString(), row.get("stateRows").getAsInt());
                    if (protocol <= 0 || entry.count < 1 || entry.count > 131072
                            || !entry.sha256.matches("[0-9a-f]{64}")
                            || !entry.binarySha256.matches("[0-9a-f]{64}")
                            || result.putIfAbsent(protocol, entry) != null)
                        throw new IOException("Invalid original BDS source index");
                }
            }
            return Map.copyOf(result);
        } catch (IOException | RuntimeException error) {
            throw new IllegalStateException("Cannot read original BDS source index", error);
        }
    }

    private static Table load(int protocol) {
        Entry entry = INDEX.get(protocol);
        if (entry == null) return new Table(Map.of());
        try (var raw = OriginalBdsBlockTables.class.getResourceAsStream(ROOT + entry.file)) {
            if (raw == null) throw new IOException("Missing indexed BDS table");
            byte[] bytes = raw.readAllBytes();
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(entry.sha256))
                throw new IOException("Changed original BDS table");
            var document=new JsonObject();
            var result = new HashMap<Key, Float>();
            try (var reader = new JsonReader(new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(bytes)), StandardCharsets.UTF_8))) {
                reader.beginObject();
                while(reader.hasNext()) {
                    String field=reader.nextName();
                    if(!field.equals("blocks")) {
                        if(field.equals("schema")||field.equals("source")||field.equals("stateRows"))
                            document.add(field,JsonParser.parseReader(reader));
                        else reader.skipValue();
                        continue;
                    }
                    reader.beginArray();
                    while(reader.hasNext()) {
                        var row=JsonParser.parseReader(reader).getAsJsonObject();
                        if (!(typed(row.getAsJsonObject("nbt")) instanceof NbtMap tag))
                            throw new IOException("Invalid original BDS state");
                        Key key = Key.of(tag);
                        float hardness = row.get("hardness").getAsFloat();
                        if (key == null || !key.name.startsWith("minecraft:") || !Float.isFinite(hardness)
                                || result.putIfAbsent(key, hardness) != null)
                            throw new IOException("Invalid or duplicate original BDS hardness entry");
                    }
                    reader.endArray();
                }
                reader.endObject();
                if(reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException("Trailing original BDS data");
            }
            var source = document.getAsJsonObject("source");
            if (!"navro-original-bds-block-properties/v1".equals(document.get("schema").getAsString())
                    || source.get("protocol").getAsInt() != protocol
                    || !source.get("binarySha256").getAsString().equals(entry.binarySha256)
                    || document.get("stateRows").getAsInt() != entry.count)
                throw new IOException("Incompatible original BDS table");
            if (result.size() != entry.count) throw new IOException("Incomplete original BDS table");
            return new Table(Map.copyOf(result));
        } catch (IOException | NoSuchAlgorithmException | RuntimeException error) {
            throw new IllegalStateException("Cannot load original BDS hardness for protocol " + protocol, error);
        }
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
            default -> throw new IOException("Unsupported native BDS NBT type");
        };
    }
}
