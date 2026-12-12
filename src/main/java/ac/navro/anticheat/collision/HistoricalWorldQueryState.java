package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Box;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;


public final class HistoricalWorldQueryState {
    public enum Presence { UNKNOWN, PRESENT, ABSENT }
    public record Chunk(int x, int z) { }
    public record Observation(Presence presence, boolean clientApplied) {
        public static final Observation UNKNOWN = new Observation(Presence.UNKNOWN, false);
        public Observation {
            Objects.requireNonNull(presence);
            if (presence == Presence.UNKNOWN && clientApplied)
                throw new IllegalArgumentException("Unknown chunk presence has no application proof");
        }
    }


    public record Frame(int protocol, int dimension, int sourceHeight,
                        Map<Chunk, Observation> chunks) {
        public static final Frame UNKNOWN = new Frame(-1, 0, 0, Map.of());
        public Frame { chunks = Map.copyOf(chunks); }
        public Observation at(int x, int z) {
            return chunks.getOrDefault(new Chunk(x, z), Observation.UNKNOWN);
        }
    }

    public record Answer(List<CollisionShapeEntry> entries, List<Chunk> unknownChunks,
                         boolean modelComplete, boolean clientComplete) {
        public Answer {
            entries = List.copyOf(entries);
            unknownChunks = List.copyOf(unknownChunks);
        }
    }

    private final Map<Chunk, Observation> chunks = new HashMap<>();


    public void observePresent(int x, int z) {
        chunks.put(new Chunk(x, z), new Observation(Presence.PRESENT, false));
    }


    public void recordPresence(int x, int z, Observation observation) {
        Objects.requireNonNull(observation);
        if (observation.presence() == Presence.UNKNOWN) chunks.remove(new Chunk(x, z));
        else chunks.put(new Chunk(x, z), observation);
    }


    public void forget(int x, int z) { chunks.remove(new Chunk(x, z)); }
    public void retain(java.util.function.BiPredicate<Integer, Integer> retained) {
        chunks.keySet().removeIf(chunk -> !retained.test(chunk.x(), chunk.z()));
    }
    public void clear() { chunks.clear(); }
    public Frame snapshot(int protocol, int dimension, int sourceHeight) {
        return new Frame(protocol, dimension, sourceHeight, chunks);
    }


    public static boolean borderKnownEmpty(int protocol) { return protocol == 313 || protocol == 389 || protocol == 390; }






    public static Answer unloaded(Box query, Frame frame) {
        if (query == null || !query.isValid() || !HistoricalPlayerCollisionSolver.supports(frame.protocol())
                || frame.protocol() == 313 && (frame.sourceHeight() <= 0 || frame.sourceHeight() > Short.MAX_VALUE)
                || !finite(query))
            return new Answer(List.of(), List.of(), false, false);
        int minX = floor(query.minX) >> 4, minZ = floor(query.minZ) >> 4;
        int maxX = (floor(query.maxX) + 16) >> 4;
        int maxZ = (floor(query.maxZ) + 16) >> 4;

        if (maxX < minX || maxZ < minZ)
            return new Answer(List.of(), List.of(), false, false);
        var entries = new ArrayList<CollisionShapeEntry>();
        var unknown = new ArrayList<Chunk>();
        boolean clientComplete = true;
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                Observation observation = frame.at(x, z);
                if (observation.presence() == Presence.UNKNOWN) unknown.add(new Chunk(x, z));
                if (!observation.clientApplied()) clientComplete = false;
                if (observation.presence() == Presence.ABSENT) {
                    int blockX = x << 4, blockZ = z << 4;
                    float minY = frame.protocol() == 313 ? 0F : -100000F;
                    float maxY = frame.protocol() == 313 ? frame.sourceHeight() : 100000F;
                    entries.add(new CollisionShapeEntry(new Box((float) blockX, minY, (float) blockZ,
                            (float) (blockX + 16), maxY, (float) (blockZ + 16)), null));
                }
            }
        }
        return new Answer(entries, unknown, unknown.isEmpty(), clientComplete && unknown.isEmpty());
    }

    private static int floor(float value) { return (int) Math.floor(value); }
    private static boolean finite(Box box) {
        return Float.isFinite(box.minX) && Float.isFinite(box.minY) && Float.isFinite(box.minZ)
                && Float.isFinite(box.maxX) && Float.isFinite(box.maxY) && Float.isFinite(box.maxZ)
                && box.minX >= Integer.MIN_VALUE && box.minZ >= Integer.MIN_VALUE
                && box.maxX < (float) Integer.MAX_VALUE - 32.0F
                && box.maxZ < (float) Integer.MAX_VALUE - 32.0F;
    }
}
