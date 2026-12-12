package ac.navro.anticheat.data.block;

import ac.navro.anticheat.data.protocol.ProtocolDataCache;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;


final class OriginalBlockStateTables {
    private static final String ROOT = "/navro/original-palette/";
    private static final ProtocolDataCache<List<NbtMap>> STATES = new ProtocolDataCache<>();
    private static final ProtocolDataCache<Map<NbtMap, Integer>> LEGACY = new ProtocolDataCache<>();

    private OriginalBlockStateTables() { }

    static boolean available(int protocol) {
        return OriginalBlockStateTables.class.getResource(ROOT + "runtime-block-states-" + protocol + ".dat") != null;
    }

    static List<NbtMap> states(int protocol) {
        return STATES.get(protocol, OriginalBlockStateTables::load);
    }

    private static List<NbtMap> load(int protocol) {
        String resource = ROOT + "runtime-block-states-" + protocol + ".dat";
        try (var raw = OriginalBlockStateTables.class.getResourceAsStream(resource)) {
            if (raw == null) throw new IllegalArgumentException("No original state table for protocol " + protocol);
            try (var reader = NbtUtils.createGZIPReader(raw, 24L * 1024 * 1024)) {
                if (!(reader.readTag() instanceof NbtList<?> values) || values.isEmpty() || values.size() > 131072)
                    throw new IOException("Invalid original block table");
                var result = new java.util.ArrayList<NbtMap>(values.size());
                for (var value : values) {
                    if (!(value instanceof NbtMap state) || state.getInt("runtimeId", -1) != result.size())
                        throw new IOException("Incomplete original table order");
                    result.add(state);
                }
                return List.copyOf(result);
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load original state table: " + resource, error);
        }
    }

    static Map<NbtMap, Integer> legacy(int protocol) {
        return LEGACY.get(protocol, OriginalBlockStateTables::loadLegacy);
    }

    private static Map<NbtMap, Integer> loadLegacy(int protocol) {



        String resource = ROOT + (protocol == 282 ? "compatibility-legacy-runtime-table-" : (protocol == 354 || protocol == 361) ? "geyser-legacy-runtime-table-" : "native-legacy-runtime-table-")
                + protocol + ".json.gz";
        try (var raw = OriginalBlockStateTables.class.getResourceAsStream(resource)) {
            if (raw == null) return Map.of();
            try (var reader = new InputStreamReader(new GZIPInputStream(raw), StandardCharsets.UTF_8)) {
                var result = new HashMap<NbtMap, Integer>();
                var reverse = new HashMap<Integer, NbtMap>();
                for (var value : JsonParser.parseReader(reader).getAsJsonArray()) {
                    var row = value.getAsJsonObject();
                    int id = protocol == 354 || protocol == 361 ? row.get("id").getAsBigDecimal().intValueExact()
                            : row.get("id").getAsInt();
                    short data = row.get("data").getAsBigDecimal().shortValueExact();
                    if (id < 0 || data < 0 || data > BlockStateEncoding.DATA_MASK)
                        throw new IOException("Invalid legacy block ID or metadata");
                    String name = row.get("name").getAsString();
                    if ((protocol == 354 || protocol == 361) && (id > (Integer.MAX_VALUE >>> BlockStateEncoding.DATA_BITS)
                            || !name.matches("minecraft:[A-Za-z0-9_]+")))
                        throw new IOException("Invalid Geyser compatibility identity");
                    var state = NbtMap.builder().putString("name", name).putShort("val", data).build();
                    int fullId = BlockStateEncoding.fullId(id, data);
                    var previous = result.putIfAbsent(state, fullId);
                    if (previous != null && previous != fullId)
                        throw new IOException("Ambiguous name/val legacy mapping");
                    if (protocol == 354 || protocol == 361) {
                        var previousState = reverse.putIfAbsent(fullId, state);
                        if (previousState != null && !previousState.equals(state))
                            throw new IOException("Ambiguous Geyser compatibility ID");
                    }
                }
                return Map.copyOf(result);
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load independent legacy mapping: " + resource, error);
        }
    }
}
