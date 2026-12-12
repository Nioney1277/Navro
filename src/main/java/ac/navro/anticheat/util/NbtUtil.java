package ac.navro.anticheat.util;

import org.cloudburstmc.nbt.NbtMap;

public final class NbtUtil {
    private NbtUtil() { }

    public static int getInt(NbtMap tag, String key) {
        Object value = tag == null ? null : tag.get(key);
        return value == null ? 0 : ((Number) value).intValue();
    }
    public static int getShort(NbtMap tag, String key) {
        Object value = tag == null ? null : tag.get(key);

        return value == null ? 0 : ((Number) value).intValue();
    }
    public static int getByte(NbtMap tag, String key) {
        Object value = tag == null ? null : tag.get(key);
        return value == null ? 0 : ((Number) value).intValue();
    }
    public static float getFloat(NbtMap tag, String key) {
        Object value = tag == null ? null : tag.get(key);
        return value == null ? 0 : ((Number) value).floatValue();
    }
    public static String getString(NbtMap tag,String key) {
        if(!tag.containsKey(key))return "";
        Object value=tag.get(key);
        return value instanceof Number?String.valueOf(value):(String)value;
    }

}
