package dev.yucktheslime.tradeofimmersion.voice;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class VoiceClaimsTest {
    @Test void onlyTheClaimedLineIsSuppressedAndFailureFallsBackOnce() {
        var q = new VoiceClaims();
        var a = UUID.randomUUID(); var b = UUID.randomUUID();
        var nativeCalls = new AtomicInteger();
        q.reserve(1, a, "hi", 0);
        assertFalse(q.consume(a, "different", nativeCalls::incrementAndGet, 1));
        assertFalse(q.consume(b, "hi", nativeCalls::incrementAndGet, 1));
        assertTrue(q.consume(a, "hi", nativeCalls::incrementAndGet, 1));
        assertFalse(q.consume(a, "hi", nativeCalls::incrementAndGet, 1));
        q.fail(1); q.fail(1);
        assertEquals(1, nativeCalls.get());
    }
    @Test void successfulAndReplacedClipsNeverReplayOrFallBack() {
        var q = new VoiceClaims(); var a = UUID.randomUUID(); var calls = new AtomicInteger();
        q.reserve(1, a, "one", 0);
        assertTrue(q.consume(a, "one", calls::incrementAndGet, 1));
        q.reserve(2, a, "two", 2);
        assertFalse(q.has(1)); q.fail(1);
        assertTrue(q.consume(a, "two", calls::incrementAndGet, 2));
        q.complete(2); q.expire(100_000);
        assertEquals(0, calls.get());
    }
    @Test void timedOutClipFallsBackOnceAndWorldClearDropsOldLines() {
        var q = new VoiceClaims(); var a = UUID.randomUUID(); var calls = new AtomicInteger();
        q.reserve(1, a, "hi", 0); q.consume(a, "hi", calls::incrementAndGet, 1);
        q.expire(15_001); q.expire(30_000); assertEquals(1, calls.get()); assertFalse(q.has(1));
        q.reserve(2, a, "old world", 30_001); q.consume(a, "old world", calls::incrementAndGet, 30_002);
        q.clear(); q.expire(100_000); assertEquals(1, calls.get());
    }
}
