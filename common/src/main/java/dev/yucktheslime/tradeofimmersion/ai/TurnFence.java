package dev.yucktheslime.tradeofimmersion.ai;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Latest-wins tokens for queued and in-flight turns. A completion never revives an older request. */
public final class TurnFence<K> {
    private final ConcurrentHashMap<K, Long> current = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    public long begin(K key) {
        long token = sequence.incrementAndGet();
        current.put(key, token);
        return token;
    }

    public long token(K key) { return current.getOrDefault(key, 0L); }

    public boolean current(K key, long token) {
        return Long.valueOf(token).equals(current.get(key));
    }

    public void finish(K key, long token) {
        current.remove(key, token);
    }

    public void clear() {
        current.clear();
    }
}
