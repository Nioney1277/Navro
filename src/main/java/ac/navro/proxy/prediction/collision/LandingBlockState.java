package ac.navro.proxy.prediction.collision;

import ac.navro.proxy.common.data.block.NetworkBlockState;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;


public final class LandingBlockState {
    public record Cell(int x, int y, int z) { }
    public record Sample(boolean known, NetworkBlockState block) {
        public static Sample unknown() { return new Sample(false, null); }
    }
    public record Snapshot(Map<Cell, Sample> cells) {
        public Snapshot { cells = Map.copyOf(cells); }
    }
    private Map<Cell, Sample> cells = new HashMap<>();
    private boolean active, replaying;

    public void begin(Snapshot saved) {
        active = true;
        replaying = saved != null;
        cells = saved == null ? new HashMap<>() : new HashMap<>(saved.cells());
    }
    public Sample sample(int x, int y, int z, Supplier<Sample> fetch) {
        if (!active) return fetch.get();
        Cell key = new Cell(x, y, z);
        Sample saved = cells.get(key);
        if (saved != null) return saved;

        if (replaying) return Sample.unknown();
        Sample answer = fetch.get();
        cells.put(key, answer);
        return answer;
    }
    public Snapshot snapshot() { return new Snapshot(cells); }
    public void restore(Snapshot saved) {
        active = replaying = false;
        cells = saved == null ? new HashMap<>() : new HashMap<>(saved.cells());
    }
    public void resume(boolean active, boolean replaying) { this.active = active; this.replaying = replaying; }
    public void endInput() { active = replaying = false; }
    public void reset() { restore(null); }
}
