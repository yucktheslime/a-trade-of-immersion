package dev.yucktheslime.tradeofimmersion.memory;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RelevantMemoryTest {
    @Test void importantOlderMemorySurvivesRecentNoise() {
        List<String> history=List.of("Mara gave you a sapphire sword","farming wheat","saw a horse","went home","slept","heard a cow");
        var recalled=RelevantMemory.recall(history,"Mara, remember the sapphire sword?",4,x->x);
        assertTrue(recalled.contains(history.getFirst()));
        assertTrue(recalled.contains(history.getLast()));
        assertEquals(4,recalled.size());
        assertEquals(history.getFirst(),recalled.getFirst());
    }
    @Test void cappedUniqueNoModel() {
        List<String> history=new ArrayList<>();
        for(int n=0;n<2000;n++) history.add("event "+n);
        assertEquals(24, RelevantMemory.recall(history,"event",999,x->x).size());
        assertEquals(List.of("one","two"), RelevantMemory.recall(List.of("one","one","two"),"what",5,x->x));
        assertTrue(RelevantMemory.recall(history,"",0,x->x).isEmpty());
    }
}
