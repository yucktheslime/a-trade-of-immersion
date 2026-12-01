package dev.yucktheslime.tradeofimmersion.ai;

import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RepeatGuardTest {
    @Test
    void sameOrNearlySameRepliesAreRepeats() {
        assertTrue(RepeatGuard.similar("Welcome to our village, traveller!", "welcome to our village traveller"));
        assertTrue(RepeatGuard.similar("\"Welcome to our village, traveller!\"", "Welcome to our village, traveller! "));
        assertTrue(RepeatGuard.similar("Ah, Steve! The harvest was good this year, thank the gods.",
                "Ah Steve, the harvest was good this year, thank the gods!"));
        assertTrue(RepeatGuard.similar("Hello there my friend, what brings you here", "Hello there, my friend! What brings you here?"));
    }

    @Test
    void differentRepliesAreNot() {
        assertFalse(RepeatGuard.similar("The harvest was good this year.", "I have not seen any wolves near the mill."));
        assertFalse(RepeatGuard.similar("Yes.", "No."));
        assertFalse(RepeatGuard.similar("", ""));
        assertFalse(RepeatGuard.similar("Hello!", null));
        assertFalse(RepeatGuard.similar("Hello there, friend.", "Hello there, friend. Did you bring the wheat you promised me last week?"));
    }

    @Test
    void verdictRetriesOnceThenDrops() {
        String last = "Welcome to our village, traveller!";
        assertEquals(RepeatGuard.Verdict.SPEAK, RepeatGuard.verdict("The mill is east of the well.", last, 0, false, true));
        assertEquals(RepeatGuard.Verdict.RETRY, RepeatGuard.verdict("Welcome to our village, traveller.", last, 0, false, true));
        // the retry itself repeated: never a second retry
        assertEquals(RepeatGuard.Verdict.DROP, RepeatGuard.verdict("Welcome to our village, traveller.", last, 1, false, true));
        // Kagrenac already retried on its side
        assertEquals(RepeatGuard.Verdict.DROP, RepeatGuard.verdict("Welcome to our village, traveller.", last, 0, true, true));
        // no AI budget / per-minute slot for another call
        assertEquals(RepeatGuard.Verdict.DROP, RepeatGuard.verdict("Welcome to our village, traveller.", last, 0, false, false));
        // no previous reply: nothing to repeat
        assertEquals(RepeatGuard.Verdict.SPEAK, RepeatGuard.verdict("Welcome!", null, 0, false, true));
    }

    @Test
    void retryLoopIsBounded() {
        // simulate a model that always answers the same: at most one retry, then a drop
        String last = "Is that so? How interesting.";
        int calls = 0, attempt = 0;
        RepeatGuard.Verdict v;
        do {
            calls++;
            v = RepeatGuard.verdict("Is that so? How interesting.", last, attempt++, false, true);
        } while (v == RepeatGuard.Verdict.RETRY && calls < 10);
        assertEquals(2, calls);
        assertEquals(RepeatGuard.Verdict.DROP, v);
    }

    @Test
    void nudgeQuotesTheLastReplyOnOneLine() {
        String n = RepeatGuard.nudge("Hello!\nAgain");
        assertTrue(n.contains("\"Hello! Again\""));
        assertTrue(n.contains("Do not repeat yourself"));
        assertTrue(RepeatGuard.nudge("x".repeat(500)).length() < 320);
    }

    @Test
    void overheardLinesAreDedupedAgainstHistoryAndCapped() {
        List<String> history = List.of(
                "Steve: Do you know where the blacksmith lives?",
                "Mara: Welcome to our village, traveller! The fields are golden today.");
        List<String> heard = List.of(
                "Mara said to Alex: something Mara said herself",
                "Bram said: Mara told Steve: Welcome to our village, traveller! The fields are golden today.",
                "Steve said to Mara: Do you know where the blacksmith lives?",
                "Bram said to Steve: Ask Mara, she knows everyone.",
                "Bram said to Steve: Ask Mara, she knows everyone.",
                "Lena said: The bakery opens at dawn.",
                "Otto said: Wolves were seen by the river.");
        List<String> out = RepeatGuard.dedupeHeard(heard, history, "Mara", 4);
        assertEquals(List.of("Bram said to Steve: Ask Mara, she knows everyone.", "Lena said: The bakery opens at dawn.",
                "Otto said: Wolves were seen by the river."), out);
        assertEquals(List.of("Otto said: Wolves were seen by the river."), RepeatGuard.dedupeHeard(heard, history, "Mara", 1));
        assertEquals(List.of(), RepeatGuard.dedupeHeard(heard, history, "Mara", 0));
        assertEquals(List.of(), RepeatGuard.dedupeHeard(List.of(), history, "Mara", 3));
    }

    @Test
    void companionPromptHasTheCurrentLineOnce() {
        List<NpcMemoryStore.Line> chat = List.of(
                new NpcMemoryStore.Line(1, "Steve", "hi"),
                new NpcMemoryStore.Line(2, "Ava", "Hello Steve!"),
                new NpcMemoryStore.Line(3, "Steve", "what do you think of the village?"));
        var out = PromptBuilder.currentLineRemoved(chat, "Steve", "what do you think of the village?", 5);
        assertEquals(2, out.size());
        assertEquals("Hello Steve!", out.get(1).text());
        // an event turn (no speaker) keeps everything, capped to the newest
        var ev = PromptBuilder.currentLineRemoved(chat, null, "what do you think of the village?", 2);
        assertEquals(List.of("Hello Steve!", "what do you think of the village?"), ev.stream().map(NpcMemoryStore.Line::text).toList());
    }
}
