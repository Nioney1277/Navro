package ac.navro.anticheat.data.protocol;

import java.lang.ref.SoftReference;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;


public final class ProtocolDataCache<T> {
    private final ConcurrentHashMap<Integer,SoftReference<T>> entries=new ConcurrentHashMap<>();

    public T get(int protocol,IntFunction<T> loader) {
        var reference=entries.get(protocol);
        T value=reference==null?null:reference.get();
        if(value!=null)return value;
        return load(protocol,loader);
    }

    private synchronized T load(int protocol,IntFunction<T> loader) {
        var reference=entries.get(protocol);
        T value=reference==null?null:reference.get();
        if(value==null) {
            value=java.util.Objects.requireNonNull(loader.apply(protocol));
            entries.put(protocol,new SoftReference<>(value));
        }
        return value;
    }
}
