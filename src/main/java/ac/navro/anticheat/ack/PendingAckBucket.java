package ac.navro.anticheat.ack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;











public final class PendingAckBucket {
    private final ReentrantLock lock = new ReentrantLock();
    private List<Runnable> pending = new ArrayList<>();

    public void add(Runnable ack) {
        this.lock.lock();
        try {
            this.pending.add(ack);
        } finally {
            this.lock.unlock();
        }
    }





    public List<Runnable> drain() {
        this.lock.lock();
        try {
            if (this.pending.isEmpty()) {
                return Collections.emptyList();
            }
            List<Runnable> snapshot = this.pending;
            this.pending = new ArrayList<>();
            return snapshot;
        } finally {
            this.lock.unlock();
        }
    }


    public void restoreFirst(List<Runnable> snapshot) {
        this.lock.lock();
        try {
            var restored = new ArrayList<Runnable>(snapshot.size() + this.pending.size());
            restored.addAll(snapshot);
            restored.addAll(this.pending);
            this.pending = restored;
        } finally { this.lock.unlock(); }
    }

    public List<Runnable> snapshot() {
        this.lock.lock();
        try { return List.copyOf(this.pending); }
        finally { this.lock.unlock(); }
    }

    public boolean isEmpty() {
        this.lock.lock();
        try {
            return this.pending.isEmpty();
        } finally {
            this.lock.unlock();
        }
    }
}
