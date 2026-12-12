package ac.navro.anticheat.data.block;
import ac.navro.anticheat.util.Hash;
import ac.navro.anticheat.util.ItemUtil;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.nbt.NbtUtils;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;

public final class NetworkBlockStateRegistry {
    private static final ac.navro.anticheat.data.protocol.ProtocolDataCache<Tables> REGISTRIES = new ac.navro.anticheat.data.protocol.ProtocolDataCache<>();
    private static final ac.navro.anticheat.data.protocol.ProtocolDataCache<Tables> HASH_REGISTRIES = new ac.navro.anticheat.data.protocol.ProtocolDataCache<>();
    private static final ac.navro.anticheat.data.protocol.ProtocolDataCache<Map<StateKey, Integer>> LEGACY_IDENTITIES = new ac.navro.anticheat.data.protocol.ProtocolDataCache<>();


    private static final java.util.Set<Integer> AVAILABLE_PALETTES=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Tables tables;
    private final boolean hashed;
    private final NetworkBlockComponents components;
    private ac.navro.anticheat.util.math.Box declaredBounds;
    private final Map<Integer, NetworkBlockState> declaredStates = new HashMap<>();

    private NetworkBlockStateRegistry(Tables tables, boolean hashed) {
        this(tables, hashed, new NetworkBlockComponents(java.util.List.of()));
    }

    private NetworkBlockStateRegistry(Tables tables, boolean hashed, NetworkBlockComponents components) {
        this.tables = tables;
        this.hashed = hashed;
        this.components = components;
    }


    public static int paletteProtocol(int protocol) {
        protocol = BlockDataProtocols.forProtocol(protocol);
        if(!AVAILABLE_PALETTES.contains(protocol)) {
            if (NetworkBlockStateRegistry.class.getResource("/navro/palette/runtime_block_states_" + protocol + ".dat") == null)
                throw new IllegalArgumentException("No built-in block palette for protocol " + protocol);
            AVAILABLE_PALETTES.add(protocol);
        }
        return protocol;
    }

    public static NetworkBlockStateRegistry forProtocol(int protocol, boolean hashed) {
        if (hashed && OriginalBlockStateTables.available(protocol))
            return new NetworkBlockStateRegistry(HASH_REGISTRIES.get(protocol, NetworkBlockStateRegistry::originalHashTables), true);
        return new NetworkBlockStateRegistry(REGISTRIES.get(protocol, NetworkBlockStateRegistry::load), hashed);
    }

    public static NetworkBlockStateRegistry fromStartGame(int protocol, StartGamePacket packet) {
        return fromStartGame(protocol, packet, null);
    }

    public static NetworkBlockStateRegistry fromStartGame(int protocol, StartGamePacket packet, RuntimePalette supplied) {
        boolean hashed = packet.isBlockNetworkIdsHashed();
        var components = new NetworkBlockComponents(packet.getBlockProperties(), protocol);
        NbtList<NbtMap> definitions = packet.getBlockPalette();
        Tables tables;
        if (definitions != null && !definitions.isEmpty()) tables = orderedTables(protocol, definitions, knownLegacy(protocol));
        else if (supplied != null && supplied.protocol() == protocol) tables = supplied.tables;
        else {
            tables = forProtocol(protocol, hashed).tables;
        }
        if (hashed && (tables.hashStates.isEmpty() || tables.runtimeStates.values().stream()
                .anyMatch(state -> state.stateTag().containsKey("val"))))
            throw new IllegalArgumentException("Legacy name/val palettes have no modern block hashes");
        if (hashed && !packet.getBlockProperties().isEmpty()) {
            var hashes = new HashMap<>(tables.hashStates);
            for (var state : components.states()) {
                int hash = Hash.hashBlock(state);
                var previous = hashes.putIfAbsent(hash, new NetworkBlockState(hash, -1, state));
                if (previous != null && !StateKey.of(previous.stateTag()).equals(StateKey.of(state))) {
                    throw new IllegalArgumentException("Ambiguous custom block state hash: " + hash);
                }
            }
            tables = new Tables(tables.runtimeStates, Map.copyOf(hashes), tables.airRuntime, tables.airHash,
                    tables.legacyRuntime, tables.legacyHashes);
        }
        return new NetworkBlockStateRegistry(tables, hashed, components);
    }

    public boolean hasComponents(NetworkBlockState state) { return state != null && components.contains(state.identifier()); }
    public java.util.List<ac.navro.anticheat.util.math.Box> declaredCollision(NetworkBlockState state) { return components.collision(state); }


    public ac.navro.anticheat.util.math.Box declaredCollisionQuery(ac.navro.anticheat.util.math.Box query) {
        if (components.isEmpty()) return query;
        if (declaredBounds == null) {
            var bounds = new ac.navro.anticheat.util.math.Box(0, 0, 0, 1, 1, 1);
            for (var state : states().values()) {
                if (!hasComponents(state)) continue;
                var boxes = components.collision(state);
                if (boxes != null) for (var box : boxes) bounds = bounds.union(box);
            }
            declaredBounds = bounds;
        }
        return new ac.navro.anticheat.util.math.Box(
                query.minX - Math.max(0F, declaredBounds.maxX - 1F),
                query.minY - Math.max(0F, declaredBounds.maxY - 1F),
                query.minZ - Math.max(0F, declaredBounds.maxZ - 1F),
                query.maxX + Math.max(0F, -declaredBounds.minX),
                query.maxY + Math.max(0F, -declaredBounds.minY),
                query.maxZ + Math.max(0F, -declaredBounds.minZ));
    }

    private static Map<StateKey, Integer> knownLegacy(int protocol) {
        return LEGACY_IDENTITIES.get(protocol, NetworkBlockStateRegistry::loadKnownLegacy);
    }

    private static Map<StateKey, Integer> loadKnownLegacy(int protocol) {
        Map<StateKey, Integer> legacy = new HashMap<>();
        OriginalBlockStateTables.legacy(protocol).forEach((state, id) -> legacy.put(StateKey.of(state), id));




        if (protocol >= 388 && protocol < 419) legacy.putAll(knownLegacy(419));
        int palette = BlockDataProtocols.forProtocol(protocol);
        if (NetworkBlockStateRegistry.class.getResource("/navro/palette/runtime_block_states_" + palette + ".dat") == null)
            return Map.copyOf(legacy);
        REGISTRIES.get(protocol, NetworkBlockStateRegistry::load).runtimeStates.values().stream()
                .filter(state -> state.legacyFullId() >= 0)
                .sorted(java.util.Comparator.comparingInt(NetworkBlockState::networkId))
                .forEach(state -> legacy.putIfAbsent(StateKey.of(state.stateTag()), state.legacyFullId()));
        return Map.copyOf(legacy);
    }


    public static RuntimePalette readRuntimePalette(Path path) throws IOException {
        try (var input = new BufferedInputStream(Files.newInputStream(path))) {
            return readRuntimePalette(input);
        }
    }

    public static RuntimePalette readRuntimePalette(InputStream compressed) throws IOException {
        return readRuntimePalette(-1, compressed);
    }

    public static RuntimePalette readRuntimePalette(int protocol, Path path) throws IOException {
        try (var input = new BufferedInputStream(Files.newInputStream(path))) {
            return readRuntimePalette(protocol, input);
        }
    }


    public static RuntimePalette readRuntimePalette(int expectedProtocol, InputStream compressed) throws IOException {
        try (var input = NbtUtils.createGZIPReader(compressed, 24L * 1024 * 1024)) {
            Object root = input.readTag();
            int protocol;
            java.util.List<?> states;
            if (root instanceof NbtMap compound) {
                protocol = compound.getInt("protocol", -1);
                states = compound.getList("states", NbtType.COMPOUND);
            } else if (root instanceof NbtList<?> list && expectedProtocol > 0) {
                protocol = expectedProtocol;
                states = list;
            } else throw new IOException("Expected a palette compound, or a list with an explicit protocol");
            if (expectedProtocol > 0 && protocol != expectedProtocol)
                throw new IOException("Palette protocol mismatch");
            if (protocol <= 0 || states.isEmpty() || states.size() > 131072)
                throw new IOException("Invalid palette protocol or state count");
            var definitions = new java.util.ArrayList<NbtMap>(states.size());
            var identities = new java.util.HashSet<StateKey>();
            for (var value : states) {
                if (!(value instanceof NbtMap source))
                    throw new IOException("Invalid block state compound");
                NbtMap state = networkTag(source);
                if (state.getString("name").isBlank())
                    throw new IOException("Invalid or unnamed block state");
                boolean modern = state.get("states") instanceof NbtMap;
                boolean legacy = state.get("val") instanceof Short;
                if (modern == legacy || state.containsKey("val") && !legacy
                        || state.containsKey("states") && !modern)
                    throw new IOException("Expected typed states or TAG_Short val");
                if (source.containsKey("runtimeId") && source.getInt("runtimeId", -1) != definitions.size())
                    throw new IOException("Palette runtime ID does not match its position");
                if (!identities.add(StateKey.of(state))) throw new IOException("Duplicate block identity");
                definitions.add(source);
            }
            Map<StateKey, Integer> legacy = knownLegacy(protocol);
            var tables = orderedTables(protocol, definitions, legacy);
            if (tables.airRuntime == Integer.MIN_VALUE)
                throw new IOException("Missing air entry in palette");
            return new RuntimePalette(protocol, tables);
        }
    }

    public static final class RuntimePalette {
        private final int protocol;
        private final Tables tables;

        private RuntimePalette(int protocol, Tables tables) {
            this.protocol = protocol;
            this.tables = tables;
        }

        public int protocol() { return protocol; }
        public int size() { return tables.runtimeStates.size(); }
    }

    private record StateKey(String name, NbtMap properties, Short legacyData) {
        @Override public int hashCode() { return BlockStateIdentityHash.of(name, properties, legacyData); }
        static StateKey of(NbtMap tag) {
            return new StateKey(tag.getString("name"), tag.getCompound("states"),
                    tag.get("val") instanceof Short data ? data : null);
        }
    }

    private static Tables originalHashTables(int protocol) {
        var original = orderedTables(protocol, OriginalBlockStateTables.states(protocol), knownLegacy(protocol));
        if (original.hashStates.isEmpty())
            throw new IllegalArgumentException("Legacy name/val palettes have no modern block hashes");
        int palette = BlockDataProtocols.forProtocol(protocol);
        if (NetworkBlockStateRegistry.class.getResource("/navro/palette/runtime_block_states_" + palette + ".dat") == null)
            return new Tables(Map.of(), original.hashStates, Integer.MIN_VALUE, original.airHash, Map.of(), original.legacyHashes);
        var nativeTables = REGISTRIES.get(protocol, NetworkBlockStateRegistry::load);
        var hashes = new HashMap<>(nativeTables.hashStates);
        original.hashStates.forEach((hash, state) -> {
            var previous = hashes.putIfAbsent(hash, state);
            if (previous != null && !StateKey.of(previous.stateTag()).equals(StateKey.of(state.stateTag())))
                throw new IllegalArgumentException("Ambiguous original block hash: " + hash);
        });
        return new Tables(nativeTables.runtimeStates, Map.copyOf(hashes), nativeTables.airRuntime, original.airHash,
                nativeTables.legacyRuntime, nativeTables.legacyHashes);
    }

    private static Tables orderedTables(int protocol, Iterable<NbtMap> definitions, Map<StateKey, Integer> knownLegacy) {
        var physical=new PhysicalStateLookup(protocol);
        Map<Integer, NetworkBlockState> runtime = new HashMap<>(), hashes = new HashMap<>();
        Map<Integer, Integer> legacyRuntime = new HashMap<>(), legacyHashes = new HashMap<>();
        var overloads = new java.util.ArrayList<ForwardState>();
        int airRuntime = Integer.MIN_VALUE, airHash = Integer.MIN_VALUE;
        int runtimeId = 0;
        for (NbtMap source : definitions) {
            NbtMap state = networkTag(source);
            if (state.getString("name").isBlank()
                    || (state.get("states") instanceof NbtMap) == (state.get("val") instanceof Short)
                    || state.containsKey("val") && !(state.get("val") instanceof Short)
                    || state.containsKey("states") && !(state.get("states") instanceof NbtMap))
                throw new IllegalArgumentException("Invalid typed block identity");
            Integer hash = state.get("val") instanceof Short ? null : Hash.hashBlock(state);
            boolean explicitLegacy = source.containsKey("id") && (source.get("meta") instanceof Short
                    || source.get("val") instanceof Short || source.get("data") instanceof Number);
            int legacy = explicitLegacy ? legacyId(source) : knownLegacy.getOrDefault(StateKey.of(state), -1);
            var physicalState = physical.state(runtimeId, legacy, state);
            runtime.putIfAbsent(runtimeId, physicalState);
            if (hash != null) {
                var previous = hashes.putIfAbsent(hash, physicalState.withNetworkId(hash));
                if (previous != null && !StateKey.of(previous.stateTag()).equals(StateKey.of(state)))
                    throw new IllegalArgumentException("Ambiguous palette block hash: " + hash);
            }
            if (legacy >= 0) registerForward(source, legacy, runtimeId, hash, legacyRuntime, legacyHashes, overloads);
            if ("minecraft:air".equals(state.getString("name"))) { airRuntime = runtimeId; airHash = hash == null ? Integer.MIN_VALUE : hash; }
            runtimeId++;
        }
        finishOverloads(overloads, legacyRuntime, legacyHashes);
        return new Tables(Map.copyOf(runtime), Map.copyOf(hashes), airRuntime, airHash,
                Map.copyOf(legacyRuntime), Map.copyOf(legacyHashes));
    }

    public NetworkBlockState resolve(int networkId) {
        NetworkBlockState state = (hashed ? tables.hashStates : tables.runtimeStates).get(networkId);
        if (state == null) state = (hashed ? tables.runtimeStates : tables.hashStates).get(networkId);
        if (hasComponents(state)) {
            var observed = state;
            return declaredStates.computeIfAbsent(state.networkId(), ignored -> new NetworkBlockState(observed.networkId(),
                    observed.legacyFullId(), observed.stateTag(), components.slipperiness(observed),
                    null, null, components.hardness(observed)));
        }
        return state;
    }
    public int airNetworkId() { return hashed ? tables.airHash : tables.airRuntime; }
    public boolean hashed() { return hashed; }
    public Map<Integer, NetworkBlockState> states() { return hashed ? tables.hashStates : tables.runtimeStates; }


    public static Map<Integer, NetworkBlockState> legacyPlacementStates(int protocol) {
        var physical=new PhysicalStateLookup(protocol);
        var result = new HashMap<Integer, NetworkBlockState>();
        var identities = knownLegacy(protocol);
        for (var source : OriginalBlockStateTables.states(protocol)) {
            var tag = networkTag(source);
            int legacy = identities.getOrDefault(StateKey.of(tag), -1);
            if (legacy >= 0) result.putIfAbsent(legacy, physical.state(-1, legacy, tag));
        }
        return Map.copyOf(result);
    }


    public int networkIdForLegacy(int legacyFullId) {
        Map<Integer, Integer> values = hashed ? tables.legacyHashes : tables.legacyRuntime;
        int blockId = legacyFullId >> BlockStateEncoding.DATA_BITS;
        int meta = legacyFullId & BlockStateEncoding.DATA_MASK;
        int networkId = values.getOrDefault(legacyFullId, -1);
        if (networkId == -1 && meta > 0x07)
            networkId = values.getOrDefault(blockId << BlockStateEncoding.DATA_BITS | meta & 0x0f, -1);
        if (networkId == -1 && meta > 0x03)
            networkId = values.getOrDefault(blockId << BlockStateEncoding.DATA_BITS | meta & 0x07, -1);
        if (networkId == -1) networkId = values.getOrDefault(blockId << BlockStateEncoding.DATA_BITS, -1);
        if (networkId == -1) networkId = values.getOrDefault(248 << BlockStateEncoding.DATA_BITS, -1);
        return networkId;
    }

    private static Tables load(int protocol) {
        var physical=new PhysicalStateLookup(protocol);
        Map<Integer, NetworkBlockState> runtime = new HashMap<>(), hashes = new HashMap<>();
        Map<Integer, Integer> legacyRuntime = new HashMap<>(), legacyHashes = new HashMap<>();
        var overloads = new java.util.ArrayList<ForwardState>();
        int airRuntime = Integer.MIN_VALUE, airHash = Integer.MIN_VALUE;
        String resource = "/navro/palette/runtime_block_states_" + paletteProtocol(protocol) + ".dat";
        try (var raw = NetworkBlockStateRegistry.class.getResourceAsStream(resource)) {
            if (raw == null) throw new IllegalStateException("Missing protocol block states: " + resource);
            try (var reader = NbtUtils.createGZIPReader(new BufferedInputStream(raw))) {
                Object root = reader.readTag();
                if (!(root instanceof NbtList<?> states)) throw new IllegalStateException("Invalid protocol block states: " + resource);
                for (Object value : states) {
                    if (!(value instanceof NbtMap source)) continue;
                    int legacy = source.containsKey("id") ? legacyId(source) : -1;
                    int runtimeId = source.getInt("runtimeId");
                    NbtMap state = networkTag(source);
                    Integer hash = state.get("val") instanceof Short ? null : Hash.hashBlock(state);
                    var physicalState = physical.state(runtimeId, legacy, state);
                    runtime.putIfAbsent(runtimeId, physicalState);
                    if (hash != null) hashes.putIfAbsent(hash, physicalState.withNetworkId(hash));
                    if (legacy >= 0) registerForward(source, legacy, runtimeId, hash, legacyRuntime, legacyHashes, overloads);
                    if ("minecraft:air".equals(state.getString("name"))) { airRuntime = runtimeId; airHash = hash == null ? Integer.MIN_VALUE : hash; }
                }
            }
        } catch (IOException error) { throw new IllegalStateException("Unable to load protocol block states: " + resource, error); }
        finishOverloads(overloads, legacyRuntime, legacyHashes);
        return new Tables(Map.copyOf(runtime), Map.copyOf(hashes), airRuntime, airHash,
                Map.copyOf(legacyRuntime), Map.copyOf(legacyHashes));
    }
    static int legacyId(NbtMap source) {

        int id = ac.navro.anticheat.util.NbtUtil.getInt(source, "id");
        int data = source.get("meta") instanceof Short meta ? meta
                : source.get("val") instanceof Short val ? val
                : ac.navro.anticheat.util.NbtUtil.getShort(source, "data");
        return BlockStateEncoding.fullId(id, data);
    }

    private static final class PhysicalStateLookup {
        private final OriginalBdsBlockTables.Table hardness;
        private final java.util.function.Function<NbtMap,BedrockBlockProperties.Properties> properties;
        PhysicalStateLookup(int protocol) {
            hardness=OriginalBdsBlockTables.forProtocol(protocol);
            properties=BedrockBlockProperties.lookup(protocol);
        }
        NetworkBlockState state(int networkId,int legacy,NbtMap state) {
            return new NetworkBlockState(networkId,legacy,state,null,properties.apply(state),hardness.hardness(state));
        }
    }

    private record ForwardState(int legacy, int runtime, Integer hash) { }
    private static void registerForward(NbtMap source, int legacy, int runtime, Integer hash,
                                        Map<Integer, Integer> runtimes, Map<Integer, Integer> hashes,
                                        java.util.List<ForwardState> overloads) {
        var entry = new ForwardState(legacy, runtime, hash);
        if (ac.navro.anticheat.util.NbtUtil.getInt(source, "stateOverload") != 0) overloads.add(entry);
        else registerForward(entry, runtimes, hashes);
    }
    private static void registerForward(ForwardState entry, Map<Integer, Integer> runtimes, Map<Integer, Integer> hashes) {

        runtimes.put(entry.legacy(), entry.runtime());
        if (entry.hash() != null) hashes.putIfAbsent(entry.legacy(), entry.hash());
    }
    private static void finishOverloads(java.util.List<ForwardState> overloads,
                                        Map<Integer, Integer> runtimes, Map<Integer, Integer> hashes) {
        for (var entry : overloads) registerForward(entry, runtimes, hashes);
    }
    private static NbtMap networkTag(NbtMap source) {
        NbtMap identity = source.get("block") instanceof NbtMap block ? block : source;
        var tag = ItemUtil.copyTag(identity).toBuilder();
        if (source.containsKey("meta")) {
            if (!(source.get("meta") instanceof Short meta))
                throw new IllegalArgumentException("Expected TAG_Short palette metadata");
            if (identity.containsKey("val") && !java.util.Objects.equals(identity.get("val"), meta))
                throw new IllegalArgumentException("Conflicting palette metadata");
            tag.putShort("val", meta);
        }
        tag.remove("meta");
        tag.remove("id"); tag.remove("data"); tag.remove("runtimeId"); tag.remove("stateOverload");
        return tag.build();
    }
    private record Tables(Map<Integer, NetworkBlockState> runtimeStates, Map<Integer, NetworkBlockState> hashStates,
                          int airRuntime, int airHash, Map<Integer, Integer> legacyRuntime,
                          Map<Integer, Integer> legacyHashes) { }
}
