package ac.navro.proxy.permission;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class ProxyPermissions {
    private static final Set<String> OPERATOR_DEFAULTS=Set.of("navro.alert","navro.reload","navro.debug","navro.proxyping");
    private static final long REFRESH_NANOS=TimeUnit.SECONDS.toNanos(1);
    private final Path file;
    private final Consumer<String> log;
    private final LongSupplier clock;
    private volatile Snapshot snapshot=new Snapshot(Map.of(),false);
    private volatile long nextRefresh;
    private FileStamp stamp;
    private record Snapshot(Map<String,Map<String,Boolean>> players,boolean valid) { }
    private record FileStamp(FileTime modified,long size,Object key) { }

    public ProxyPermissions(Path file, Consumer<String> log) {
        this(file,log,System::nanoTime);
    }
    ProxyPermissions(Path file, Consumer<String> log,LongSupplier clock) {
        this.file=file;this.log=log;this.clock=clock;
        try { if(!Files.exists(file))Files.writeString(file,"{\n  \"players\": {}\n}\n",StandardOpenOption.CREATE_NEW); }
        catch(IOException e){log.accept("Could not load permissions: "+e.getMessage());}
        reload();
    }

    public synchronized void reload() {
        refresh(true);
        nextRefresh=clock.getAsLong()+REFRESH_NANOS;
    }
    private void refreshIfNeeded() {
        long now=clock.getAsLong();
        if(now-nextRefresh<0)return;
        synchronized(this) {
            now=clock.getAsLong();
            if(now-nextRefresh<0)return;
            refresh(false);
            nextRefresh=clock.getAsLong()+REFRESH_NANOS;
        }
    }
    private void refresh(boolean force) {
        try {
            var attributes=Files.readAttributes(file,BasicFileAttributes.class);
            var current=new FileStamp(attributes.lastModifiedTime(),attributes.size(),attributes.fileKey());
            if(!force&&current.equals(stamp))return;
            stamp=current;
            JsonObject root=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            JsonObject players=root.getAsJsonObject("players");
            var loaded=new HashMap<String,Map<String,Boolean>>();
            if(players!=null)for(var player:players.entrySet()) {
                var nodes=new HashMap<String,Boolean>();
                for(var node:player.getValue().getAsJsonObject().entrySet()) {
                    JsonElement value=node.getValue();
                    if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isBoolean())
                        throw new IOException("Permission value must be boolean");
                    nodes.put(node.getKey(),value.getAsBoolean());
                }
                loaded.put(player.getKey(),Map.copyOf(nodes));
            }
            snapshot=new Snapshot(Map.copyOf(loaded),true);
        } catch(IOException|RuntimeException e) {
            snapshot=new Snapshot(Map.of(),false);
            log.accept("Could not load permissions: "+e.getMessage());
        }
    }
    public boolean hasPermission(UUID identity,String node,boolean operator) {
        if(identity==null)return false;
        refreshIfNeeded();
        Snapshot current=snapshot;
        if(!current.valid)return false;
        Boolean value=current.players.getOrDefault(identity.toString(),Map.of()).get(node);
        return value!=null?value:operator&&OPERATOR_DEFAULTS.contains(node);
    }
}
