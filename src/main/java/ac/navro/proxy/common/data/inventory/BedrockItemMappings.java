package ac.navro.proxy.common.data.inventory;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;


public final class BedrockItemMappings {
    static final int UNKNOWN_ID = Integer.MIN_VALUE;
    public record Legacy(int id, int damage) { }
    private static final JsonObject DATA = load();
    private static final Map<Integer, String> NUMERIC = new HashMap<>();
    private static final Map<String, Legacy> LEGACY = new HashMap<>();
    private static final Map<Integer, Map<String, Integer>> PALETTES = new HashMap<>();
    static {
        DATA.getAsJsonObject("numeric").entrySet().forEach(e -> NUMERIC.put(Integer.parseInt(e.getKey()), e.getValue().getAsString()));
        NUMERIC.forEach((id, name) -> LEGACY.putIfAbsent(upgrade(name, 0), new Legacy(id, 0)));
        DATA.getAsJsonObject("complex").entrySet().forEach(e -> {
            Integer id = NUMERIC.entrySet().stream().filter(n -> n.getValue().equals(e.getKey())).map(Map.Entry::getKey).findFirst().orElse(null);
            if (id != null) e.getValue().getAsJsonObject().entrySet().forEach(v ->
                    LEGACY.put(v.getValue().getAsString(), new Legacy(id, Integer.parseInt(v.getKey()))));
        });
        LEGACY.put("minecraft:air", new Legacy(0, 0));
        DATA.getAsJsonObject("protocols").entrySet().forEach(e -> {
            var rows = new HashMap<String, Integer>();
            for (var item : e.getValue().getAsJsonArray()) {
                var row = item.getAsJsonObject();
                if (rows.putIfAbsent(row.get("name").getAsString(), row.get("id").getAsInt()) != null)
                    throw new IllegalStateException("Duplicate Geyser item name");
            }
            PALETTES.put(Integer.parseInt(e.getKey()), Map.copyOf(rows));
        });
    }
    private BedrockItemMappings() { }
    private static JsonObject load() {
        try (var raw = BedrockItemMappings.class.getResourceAsStream("/navro/items/geyser-mappings.json.gz")) {
            if (raw == null) throw new IOException("Missing Geyser item mappings");
            try (var reader = new InputStreamReader(new GZIPInputStream(raw), StandardCharsets.UTF_8)) {
                var data = JsonParser.parseReader(reader).getAsJsonObject();
                if (data.get("schema").getAsInt() != 1) throw new IOException("Unsupported item mapping schema");
                return data;
            }
        } catch (IOException e) { throw new IllegalStateException("Cannot load Bedrock item mappings", e); }
    }
    public static Set<Integer> protocols() { return Collections.unmodifiableSet(PALETTES.keySet()); }
    static Set<Integer> numericIds() { return Collections.unmodifiableSet(NUMERIC.keySet()); }
    public static Map<String, Integer> palette(int protocol) {
        if (protocol < 419) return Map.of();
        var rows = PALETTES.get(protocol);
        if (rows == null) throw new IllegalArgumentException("No Geyser item palette for protocol " + protocol);
        return rows;
    }
    static String normalize(String name) {
        if (name == null) return "";
        String value = name.trim().replace(' ', '_').toLowerCase(Locale.ROOT);
        return value.indexOf(':') < 0 ? "minecraft:" + value : value;
    }
    static String numericName(int id) { return NUMERIC.getOrDefault(id, "minecraft:legacy_numeric_" + id); }
    static String upgrade(String name, int damage) {
        name = normalize(name);
        var variants = DATA.getAsJsonObject("complex").get(name);
        if (variants != null) {
            var variant = variants.getAsJsonObject().get(Integer.toString(damage));
            if (variant != null) return variant.getAsString();
        }
        var simple = DATA.getAsJsonObject("simple").get(name);
        return simple == null ? name : simple.getAsString();
    }
    static Legacy legacy(String name, int damage) {
        String normalized = normalize(name);
        Legacy exact = LEGACY.get(normalized);
        if (exact != null && exact.damage() != 0) return exact;
        Legacy upgraded = LEGACY.get(upgrade(normalized, damage));
        return upgraded == null ? new Legacy(UNKNOWN_ID, damage) : new Legacy(upgraded.id(),
                DATA.getAsJsonObject("complex").has(normalized) ? damage : upgraded.damage() == 0 ? damage : upgraded.damage());
    }
    static String wireName(int protocol, int id, int damage) {
        String old = numericName(id), current = upgrade(old, damage);
        if (protocol < 419) return old;
        var palette = palette(protocol);
        if (palette.containsKey(current)) return current;
        if (palette.containsKey(old)) return old;
        return palette.keySet().stream().filter(n -> upgrade(n, damage).equals(current)).sorted().findFirst().orElse(current);
    }
}
