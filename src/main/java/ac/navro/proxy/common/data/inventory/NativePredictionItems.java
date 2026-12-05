package ac.navro.proxy.common.data.inventory;

import ac.navro.proxy.common.util.ItemUtil;
import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;


public final class NativePredictionItems {
    public record Traits(int nativeId, boolean positiveNull, boolean canRelease, int duration, boolean food,
                         String durationError, String foodError) { }
    static final JsonObject RULES = loadRules();
    private static final Set<String> FOOD = strings(RULES.getAsJsonArray("food"));
    private static final Set<String> RELEASE = strings(RULES.getAsJsonArray("release"));
    private NativePredictionItems() { }
    public static void initialize() { NativeItemDecoder.initialize(); }
    private static JsonObject loadRules() {
        try (var stream = NativePredictionItems.class.getResourceAsStream("/navro/items/bedrock-rules.json")) {
            if (stream == null) throw new IOException("Missing local Bedrock item rules");
            try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        } catch (IOException e) { throw new IllegalStateException("Cannot read Bedrock item rules", e); }
    }
    private static Set<String> strings(JsonArray values) {
        var result = new HashSet<String>();
        values.forEach(v -> result.add("minecraft:" + v.getAsString()));
        return Set.copyOf(result);
    }
    public static Traits resolve(int protocol, ItemData item) {
        item = NativeItemDecoder.decode(protocol, item);
        if (item == null || item.getDefinition() == null) return new Traits(0, true, false, 0, false, "", "");
        int id = NativeItemDecoder.legacyId(protocol, item);
        String name = BedrockItemMappings.upgrade(ItemUtil.identifier(item), item.getDamage());
        boolean food = FOOD.contains(name);
        boolean release = food || RELEASE.contains(name);
        int duration = food ? 32 : 0;
        var override = RULES.getAsJsonObject("duration").get(name.replace("minecraft:", ""));
        if (override != null) duration = override.getAsInt();
        NbtMap root = item.getDefinition().getComponentData();
        if (root != null) {
            NbtMap components = root.get("components") instanceof NbtMap map ? map : root;
            Object use = components.get("minecraft:use_duration");
            if (use instanceof NbtMap map) use = map.get("value");
            if (!(use instanceof Number) && components.get("item_properties") instanceof NbtMap properties)
                use = properties.get("use_duration");
            if (!(use instanceof Number) && components.get("minecraft:use_modifiers") instanceof NbtMap modifiers)
                use = modifiers.get("use_duration");
            if (use instanceof Number value && Double.isFinite(value.doubleValue()) && value.doubleValue() >= 0) {
                duration = (int) Math.min(Integer.MAX_VALUE, Math.ceil(value.doubleValue() * 20));
                release = duration > 0;
            }
            if (components.containsKey("minecraft:food")) { food = true; release = true; }
            if (components.containsKey("minecraft:throwable") || components.containsKey("minecraft:shooter")) release = true;
        }
        return new Traits(id, id == 0, release, duration, food, "", "");
    }
}
