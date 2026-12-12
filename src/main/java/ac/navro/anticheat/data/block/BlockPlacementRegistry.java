package ac.navro.anticheat.data.block;

import ac.navro.anticheat.data.protocol.ProtocolDataCache;
import ac.navro.anticheat.util.NbtUtil;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.DataInputStream;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;


public final class BlockPlacementRegistry {
    public record Identity(String identifier, int legacyFullId) {
        public int blockId() { return legacyFullId < 0 ? -1 : legacyFullId >> BlockStateEncoding.DATA_BITS; }
        public int blockData() { return legacyFullId < 0 ? 0 : legacyFullId & BlockStateEncoding.DATA_MASK; }
    }
    private record Forward(int legacy, int runtime) { }
    private static final ProtocolDataCache<BlockPlacementRegistry> REGISTRIES = new ProtocolDataCache<>();
    private final Map<String, Identity> defaults;
    private final Map<Integer, Identity> legacyStates;
    private final boolean legacy;

    private BlockPlacementRegistry(Map<Integer, Identity> states, Map<Integer, Identity> legacyStates, boolean legacy) {
        var defaults = new HashMap<String, Identity>();

        for (var state : states.values()) defaults.merge(state.identifier(), state,
                (a,b) -> a.blockData() <= b.blockData() ? a : b);
        this.defaults = Map.copyOf(defaults);
        this.legacyStates = Map.copyOf(legacyStates);
        this.legacy = legacy;
    }

    private BlockPlacementRegistry(Map<String, Identity> defaults, Map<Integer, Identity> legacyStates) {
        this.defaults = Map.copyOf(defaults);
        this.legacyStates = Map.copyOf(legacyStates);
        this.legacy = false;
    }

    public static BlockPlacementRegistry forProtocol(int protocol) {
        return REGISTRIES.get(protocol, BlockPlacementRegistry::load);
    }

    public Identity byName(String name) { return defaults.get(name); }

    public Identity forLegacy(int id, int damage) {
        int full = BlockStateEncoding.fullId(id,damage);
        var result = legacyStates.get(full);
        if (legacy) return result == null ? legacyStates.get(BlockStateEncoding.fullId(id,0)) : result;
        int metadata = full & BlockStateEncoding.DATA_MASK;
        if (result == null && metadata > 7) result = legacyStates.get(BlockStateEncoding.fullId(id, metadata & 15));
        if (result == null && metadata > 3) result = legacyStates.get(BlockStateEncoding.fullId(id, metadata & 7));
        if (result == null) result = legacyStates.get(BlockStateEncoding.fullId(id,0));
        if (result == null) result = legacyStates.get(BlockStateEncoding.fullId(248,0));
        return result;
    }

    private static BlockPlacementRegistry load(int protocol) {
        if (protocol < 419) {

            var states = new HashMap<Integer, Identity>();
            NetworkBlockStateRegistry.legacyPlacementStates(protocol).forEach((key,state) ->
                    states.put(key,new Identity(state.identifier(),state.legacyFullId())));
            var frozen = Map.copyOf(states);
            return new BlockPlacementRegistry(frozen,frozen,true);
        }
        return readIndex(protocol);
    }

    private static int count(DataInputStream input) throws IOException {
        int count = input.readInt();
        if (count < 0 || count > 131072) throw new IOException("Invalid placement index count");
        return count;
    }

    private static Identity identity(DataInputStream input, List<Identity> identities) throws IOException {
        int index = input.readInt();
        if (index < 0 || index >= identities.size()) throw new IOException("Invalid placement identity index");
        return identities.get(index);
    }

    private static BlockPlacementRegistry readIndex(int protocol) {
        int palette = NetworkBlockStateRegistry.paletteProtocol(protocol);
        String resource = "/navro/placement/block-identities-" + palette + ".bin.gz";
        try (var raw = BlockPlacementRegistry.class.getResourceAsStream(resource)) {
            if (raw == null) throw new IOException("Missing placement identity index: " + palette);
            try (var input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw)))) {
                if (input.readInt() != 0x4e504931 || input.readInt() != palette)
                    throw new IOException("Invalid placement identity index header");
                int size = count(input);
                var identities = new ArrayList<Identity>(size);
                for (int i=0;i<size;i++) identities.add(new Identity(input.readUTF(),input.readInt()));
                var defaults = new HashMap<String,Identity>();
                int names = count(input);
                for (int i=0;i<names;i++) {
                    var state = identity(input,identities);
                    if (defaults.putIfAbsent(state.identifier(),state) != null)
                        throw new IOException("Duplicate placement default");
                }
                var legacy = new HashMap<Integer,Identity>();
                int keys = count(input);
                for (int i=0;i<keys;i++) {
                    int full = input.readInt();
                    if (full < 0 || legacy.putIfAbsent(full,identity(input,identities)) != null)
                        throw new IOException("Invalid placement legacy key");
                }
                if (input.read() != -1) throw new IOException("Trailing placement identity data");
                return new BlockPlacementRegistry(defaults,legacy);
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load block placement identities for " + protocol,error);
        }
    }


    static BlockPlacementRegistry loadPalette(int protocol) {
        String resource = "/navro/palette/runtime_block_states_" + NetworkBlockStateRegistry.paletteProtocol(protocol) + ".dat";
        var states = new HashMap<Integer, Identity>();
        var forward = new HashMap<Integer, Integer>();
        var overloads = new ArrayList<Forward>();
        try (var raw = BlockPlacementRegistry.class.getResourceAsStream(resource)) {
            if (raw == null) throw new IOException("Missing placement palette: " + resource);
            try (var reader = NbtUtils.createGZIPReader(new BufferedInputStream(raw))) {
                if (!(reader.readTag() instanceof NbtList<?> rows)) throw new IOException("Invalid placement palette");
                for (var row : rows) {
                    if (!(row instanceof NbtMap source)) continue;
                    int runtime = source.getInt("runtimeId");
                    int fullId = source.containsKey("id") ? NetworkBlockStateRegistry.legacyId(source) : -1;
                    var tag = source.get("block") instanceof NbtMap block ? block : source;
                    states.putIfAbsent(runtime,new Identity(tag.getString("name"),fullId));
                    if (fullId >= 0) {
                        if (NbtUtil.getInt(source,"stateOverload") != 0) overloads.add(new Forward(fullId,runtime));
                        else forward.put(fullId,runtime);
                    }
                }
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load block placement identities for " + protocol,error);
        }
        for (var entry : overloads) forward.put(entry.legacy(),entry.runtime());
        var legacyStates = new HashMap<Integer, Identity>();
        forward.forEach((full,runtime) -> legacyStates.put(full,states.get(runtime)));
        return new BlockPlacementRegistry(Map.copyOf(states),legacyStates,false);
    }
}
