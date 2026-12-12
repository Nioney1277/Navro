package ac.navro.anticheat.player;


public final class PlayerDebugSubscriptions {
    private final java.util.Map<java.util.UUID, java.util.function.Consumer<String>>
            debugSubscribers = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<java.util.UUID, java.util.function.Consumer<String>>
            debug2Subscribers = new java.util.concurrent.ConcurrentHashMap<>();

    public boolean toggle(
            boolean second, java.util.UUID id, java.util.function.Consumer<String> recipient) {
        var subscribers = second ? debug2Subscribers : debugSubscribers;
        boolean enabled = subscribers.remove(id) == null;
        if (enabled) subscribers.put(id, recipient);
        return enabled;
    }

    public void remove(java.util.UUID id) {
        debugSubscribers.remove(id);
        debug2Subscribers.remove(id);
    }

    public void set(boolean second, java.util.UUID id, java.util.function.Consumer<String> recipient) {
        (second ? debug2Subscribers : debugSubscribers).put(id, recipient);
    }

    public void clear() {
        debugSubscribers.clear();
        debug2Subscribers.clear();
    }

    public boolean hasSubscribers() {
        return !debugSubscribers.isEmpty() || !debug2Subscribers.isEmpty();
    }

    public void send(boolean second, String message) {
        (second ? debug2Subscribers : debugSubscribers).values().forEach(r -> r.accept(message));
    }
}
