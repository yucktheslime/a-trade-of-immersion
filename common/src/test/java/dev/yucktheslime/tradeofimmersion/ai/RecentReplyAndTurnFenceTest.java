package dev.yucktheslime.tradeofimmersion.ai;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RecentReplyAndTurnFenceTest {
    @Test void alternatingOlderReplyIsRecognizedAndShortAnswersAreAllowed() {
        String a = "The harvest was beautiful this morning.";
        String b = "There are wolves beyond the old bridge.";
        assertEquals(a, RepeatGuard.matchingRecent("The harvest was beautiful this morning!", List.of(b, a)));
        assertNull(RepeatGuard.matchingRecent("Yes.", List.of("Yes.")));
        assertNull(RepeatGuard.matchingRecent("I can help you with that task tomorrow.", List.of(a, b)));
    }

    @Test void scopedHistoryIsBoundedAndDoesNotUseAnotherPlayersReply() {
        RecentReplies<String> recent = new RecentReplies<>();
        recent.add("Alice", "I am opening the market stall.");
        assertTrue(recent.lines("Bob").isEmpty());
        for (int i = 0; i < 20; i++) recent.add("Alice", "reply number " + i);
        assertEquals(RepeatGuard.RECENT_REPLY_LIMIT, recent.lines("Alice").size());
        assertEquals("reply number 19", recent.lines("Alice").getFirst());
        assertFalse(recent.lines("Alice").contains("I am opening the market stall."));
    }

    @Test void supersededQueuedAndCompletedRequestsCannotSpeakOrAct() {
        TurnFence<String> fence = new TurnFence<>();
        long a = fence.begin("alice:npc");
        long b = fence.begin("alice:npc");
        long other = fence.begin("bob:npc");
        assertFalse(fence.current("alice:npc", a));
        assertTrue(fence.current("alice:npc", b));
        assertTrue(fence.current("bob:npc", other));
        fence.finish("alice:npc", a);
        assertTrue(fence.current("alice:npc", b));
        fence.finish("alice:npc", b);
        assertFalse(fence.current("alice:npc", a));
        assertFalse(fence.current("alice:npc", b));
        fence.clear();
        assertFalse(fence.current("bob:npc", other));
    }
}
