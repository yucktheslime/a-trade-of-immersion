package dev.yucktheslime.tradeofimmersion.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class NpcMemoryStoreTest {
    private static final UUID NPC = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    @Test
    void unloadPersistsAndReloads(@TempDir Path dir) {
        AtomicReference<UUID> touched = new AtomicReference<>();
        NpcMemoryStore store = NpcMemoryStore.get();
        NpcMemoryStore.onAccess = touched::set;
        try {
            store.open(dir);
            store.event(NPC, "death", "Steve died nearby");
            store.chat(NPC, "Steve", "hello");
            assertEquals(1, store.cacheSize());
            assertEquals(NPC, touched.get());

            store.unload(NPC);
            assertEquals(0, store.cacheSize());
            assertTrue(dir.resolve(NPC + ".json").toFile().isFile());

            List<NpcMemoryStore.Line> events = store.recentEvents(NPC, 10);
            List<NpcMemoryStore.Line> chat = store.recentChat(NPC, 10);
            assertEquals(1, store.cacheSize());
            assertEquals(1, events.size());
            assertEquals("death", events.get(0).who());
            assertEquals("Steve died nearby", events.get(0).text());
            assertEquals(1, chat.size());
            assertEquals("hello", chat.get(0).text());
        } finally {
            store.close();
            NpcMemoryStore.onAccess = id -> { };
        }
    }
    @Test void sensitiveContentNeverReachesNewMemoryFiles(@TempDir Path dir) throws Exception {
        NpcMemoryStore store = NpcMemoryStore.get();
        try {
            store.open(dir);
            store.event(NPC,"heard","password: example-do-not-store");
            store.chat(NPC,"Player","card number: 4111 1111 1111 1111");
            store.unload(NPC);
            String saved=java.nio.file.Files.readString(dir.resolve(NPC+".json"));
            assertFalse(saved.contains("example-do-not-store")); assertFalse(saved.contains("1111"));
            assertTrue(saved.contains("[REDACTED]"));
        }finally{store.close();}
    }

    @Test void integrationFactsAreTypedPrivatePersistentAndDeduplicated(@TempDir Path dir) throws Exception {
        var store = NpcMemoryStore.get();
        UUID bystander = new UUID(0, 444), subject = new UUID(0, 555), namer = new UUID(0, 666);
        var fact = new dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation(
                new UUID(0, 667), 1234L, "tensura_hearthwright",
                dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Kind.NAMED, subject,
                "Wild Goblin", "tensura:goblin", dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Form.BEAST,
                "Gork", "tensura:goblin", dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Form.BEAST,
                true, namer, "Steve");
        try {
            store.open(dir);
            assertFalse(store.integrationSpeechScoped());
            assertTrue(store.integration(NPC, fact, false));
            assertTrue(store.integrationSpeechScoped());
            assertFalse(store.integration(NPC, fact, false));
            assertTrue(store.recallIntegration(bystander, "Gork", 4).isEmpty());
            int initial = store.monsterAttitude(NPC);
            store.close();
            store.open(dir);
            assertTrue(store.integrationSpeechScoped(), "Scope barrier survives a full reopen");
            var record = store.recallIntegration(NPC, "Gork", 4).getFirst();
            assertEquals(subject, record.fact().subjectId());
            assertEquals(namer, record.fact().actorId());
            assertTrue(record.summary().contains("Steve named Wild Goblin (goblin) Gork."));
            assertFalse(record.experienced());
            assertEquals(initial, store.monsterAttitude(NPC));
            assertFalse(store.integration(NPC, fact, false));
            assertTrue(store.recallIntegration(bystander, "Gork", 4).isEmpty());
        } finally { store.close(); }
    }
}
