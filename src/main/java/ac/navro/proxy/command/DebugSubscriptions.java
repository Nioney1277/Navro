package ac.navro.proxy.command;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;


final class DebugSubscriptions {
    record Subscription(UUID observer, UUID target, boolean second) { }

    private static final Gson JSON = new Gson();
    private final Path file;
    private final Set<Subscription> enabled = new HashSet<>();

    DebugSubscriptions(Path file) {
        this.file = file.toAbsolutePath();
        if (!Files.exists(this.file)) return;
        try {
            var entries = JSON.fromJson(Files.readString(this.file), Subscription[].class);
            if (entries == null) throw new IllegalArgumentException("Expected a subscription array");
            for (var entry : entries) {
                if (entry == null || entry.observer() == null || entry.target() == null)
                    throw new IllegalArgumentException("Missing debug subscription identity");
            }
            enabled.addAll(List.of(entries));
        } catch (IOException | RuntimeException error) {
            throw new IllegalStateException("Could not load debug subscriptions: " + this.file, error);
        }
    }

    synchronized List<Subscription> entries() { return List.copyOf(enabled); }

    synchronized boolean toggle(UUID observer, UUID target, boolean second) throws IOException {
        var entry = new Subscription(observer, target, second);
        var next = new HashSet<>(enabled);
        boolean subscribe = !next.remove(entry);
        if (subscribe) next.add(entry);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "debug-subscriptions-", ".tmp");
        try {
            var sorted = next.stream().sorted(Comparator.comparing((Subscription s) -> s.observer().toString())
                    .thenComparing(s -> s.target().toString()).thenComparing(Subscription::second)).toList();
            Files.writeString(temporary, JSON.toJson(sorted) + "\n");
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException error) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        enabled.clear();
        enabled.addAll(next);
        return subscribe;
    }
}
