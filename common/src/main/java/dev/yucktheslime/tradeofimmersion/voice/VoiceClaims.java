package dev.yucktheslime.tradeofimmersion.voice;

import java.util.LinkedHashMap;
import java.util.UUID;

/** Bounded, single-use ownership of a particular MCA line. All methods run on the client thread. */
public final class VoiceClaims {
    private static final int LIMIT = 64;
    private static final long TTL = 15_000;
    private record Claim(UUID speaker, String key, long time, Runnable fallback) {}
    private final LinkedHashMap<Integer, Claim> pending = new LinkedHashMap<>();

    public void reserve(int id, UUID speaker, String key, long now) {
        expire(now);
        if (speaker == null || key == null || key.isEmpty() || pending.containsKey(id)) return;
        // Latest utterance wins: an earlier delayed clip must not interrupt its replacement.
        pending.entrySet().removeIf(e -> e.getValue().speaker.equals(speaker));
        while (pending.size() >= LIMIT) fail(pending.keySet().iterator().next());
        pending.put(id, new Claim(speaker, key, now, null));
    }
    public boolean consume(UUID speaker, String key, Runnable fallback, long now) {
        expire(now);
        for (var e : pending.entrySet()) {
            Claim c = e.getValue();
            if (c.fallback == null && c.speaker.equals(speaker) && c.key.equals(key)) {
                e.setValue(new Claim(c.speaker, c.key, c.time, fallback));
                return true;
            }
        }
        return false;
    }
    public boolean has(int id) { return pending.containsKey(id); }
    public void complete(int id) { pending.remove(id); }
    public void fail(int id) {
        Claim c = pending.remove(id);
        if (c != null && c.fallback != null) c.fallback.run();
    }
    public void expire(long now) {
        var ids = pending.entrySet().stream().filter(e -> now - e.getValue().time >= TTL).map(java.util.Map.Entry::getKey).toList();
        ids.forEach(this::fail);
    }
    /** World change: never play old-world fallback lines. */
    public void clear() { pending.clear(); }
}
