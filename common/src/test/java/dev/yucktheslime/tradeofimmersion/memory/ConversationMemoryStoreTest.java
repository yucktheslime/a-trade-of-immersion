package dev.yucktheslime.tradeofimmersion.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ConversationMemoryStoreTest {
    private static final UUID V = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

    @Test
    void unloadPersistsAndReloads(@TempDir Path dir) {
        ConversationMemoryStore store = ConversationMemoryStore.get();
        try {
            store.open(dir);
            store.append(V, "Ada", "Bob", ConversationMemoryStore.Speaker.COMPANION, "hi there", 10);
            store.append(V, "Ada", "Bob", ConversationMemoryStore.Speaker.VILLAGER, "hello Bob", 20);
            assertEquals(1, store.cacheSize());
            assertEquals(2, store.entryCount(V));

            store.unload(V);
            assertEquals(0, store.cacheSize());
            assertTrue(dir.resolve(V + ".json").toFile().isFile());

            List<String> lines = store.recentLines(V, "Bob", 10);
            assertEquals(1, store.cacheSize());
            assertEquals(List.of("Bob: hi there", "Ada: hello Bob"), lines);
        } finally {
            store.close();
            ConversationMemoryStore.onAccess = id -> { };
        }
    }

    @Test
    void overheardLinesStayOutOfOneOnOneHistoryAndAreCapped(@TempDir Path dir) {
        ConversationMemoryStore store = ConversationMemoryStore.get();
        UUID w = UUID.fromString("00000000-0000-0000-0000-0000000000cc");
        try {
            store.open(dir);
            store.append(w, "Ada", "Steve", ConversationMemoryStore.Speaker.COMPANION, "hello Ada", 1);
            for (int i = 0; i < ConversationMemoryStore.MAX_OVERHEARD + 5; i++) store.overheard(w, "Ada", "Steve said to Tom: line " + i, 2);
            store.append(w, "Ada", "Steve", ConversationMemoryStore.Speaker.VILLAGER, "hi Steve", 3);
            assertEquals(List.of("Steve: hello Ada", "Ada: hi Steve"), store.recentLines(w, "Steve", 10));
            List<String> heard = store.recentOverheard(w, 100, 0);
            assertEquals(ConversationMemoryStore.MAX_OVERHEARD, heard.size());
            assertEquals("Steve said to Tom: line " + (ConversationMemoryStore.MAX_OVERHEARD + 4), heard.get(heard.size() - 1));
            assertEquals(List.of("Steve said to Tom: line " + (ConversationMemoryStore.MAX_OVERHEARD + 4)), store.recentOverheard(w, 1, 60_000));
            assertTrue(store.recentLines(w, null, 3).get(1).startsWith("(overheard) "));
        } finally {
            store.close();
        }
    }

    @Test
    void lastLineIsTheNewestVillagerLineToThatPartner(@TempDir Path dir) {
        ConversationMemoryStore store = ConversationMemoryStore.get();
        try {
            store.open(dir);
            assertNull(store.lastLine(V, "Bob", ConversationMemoryStore.Speaker.VILLAGER));
            store.append(V, "Ada", "Bob", ConversationMemoryStore.Speaker.COMPANION, "hi there", 10);
            store.append(V, "Ada", "Bob", ConversationMemoryStore.Speaker.VILLAGER, "hello Bob", 20);
            store.append(V, "Ada", "Bob", ConversationMemoryStore.Speaker.VILLAGER, "(started following Bob)", 21);
            store.append(V, "Ada", "Cy", ConversationMemoryStore.Speaker.VILLAGER, "hello Cy", 30);
            store.overheard(V, "Ada", "Bob said to Cy: lovely day", 40);
            assertEquals("hello Bob", store.lastLine(V, "Bob", ConversationMemoryStore.Speaker.VILLAGER));
            assertEquals("hello Cy", store.lastLine(V, null, ConversationMemoryStore.Speaker.VILLAGER));
            assertEquals("hi there", store.lastLine(V, "Bob", ConversationMemoryStore.Speaker.COMPANION));
        } finally {
            store.close();
            ConversationMemoryStore.onAccess = id -> { };
        }
    }
    @Test void sensitiveInputIsScrubbedAndPartnersStaySeparateAfterReload(@TempDir Path dir) throws Exception {
        var store=ConversationMemoryStore.get();
        try {
            store.open(dir);
            store.append(V,"Ada","Alice",ConversationMemoryStore.Speaker.COMPANION,"password is example-do-not-store",1);
            store.append(V,"Ada","Alice",ConversationMemoryStore.Speaker.VILLAGER,"I remember the farm",2);
            store.append(V,"Ada","Bob",ConversationMemoryStore.Speaker.COMPANION,"new topic",3);
            store.unload(V);
            assertFalse(java.nio.file.Files.readString(dir.resolve(V+".json")).contains("example-do-not-store"));
            assertTrue(store.recentLines(V,"Alice",10).stream().anyMatch(x->x.contains("farm")));
            assertFalse(store.recentLines(V,"Bob",10).stream().anyMatch(x->x.contains("farm")));
        }finally{store.close();}
    }
}
