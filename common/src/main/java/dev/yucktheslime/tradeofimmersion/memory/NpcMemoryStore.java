package dev.yucktheslime.tradeofimmersion.memory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation;
import dev.yucktheslime.tradeofimmersion.integration.MonsterAttitude;
import dev.yucktheslime.tradeofimmersion.security.SensitiveData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Per-companion memory: what it saw (deaths, attacks, damage, items given, task results) and what was said.
 * Stored as {@code <world>/data/tradeofimmersion/npcs/<uuid>.json}; fed into prompts.
 */
public final class NpcMemoryStore {
    private static final NpcMemoryStore INSTANCE = new NpcMemoryStore();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Map<UUID, Memory> cache = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private Path dir;
    private static final String SPEECH_SCOPE_MARKER = "integration_speech_scope_v1";
    private volatile boolean integrationSpeechScoped;

    public static NpcMemoryStore get() {
        return INSTANCE;
    }

    /** Optional hook (Phase 4 budget) fired on every cache access so the LRU can track this NPC. */
    public static volatile Consumer<UUID> onAccess = id -> { };

    public synchronized void open(MinecraftServer server) {
        open(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(TradeOfImmersion.MOD_ID).resolve("npcs"));
    }

    /** Open a directory directly (world load, or unit tests that do not boot a server). */
    public synchronized void open(Path directory) {
        cache.clear();
        dirty.clear();
        dir = directory;
        // Once a local integration witness fact exists, never broadcast this world's future
        // spoken lines into the backend's global NPC feed: they may paraphrase the local fact.
        integrationSpeechScoped = Files.exists(dir.resolve(SPEECH_SCOPE_MARKER));
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            TradeOfImmersion.LOGGER.error("Could not create {}", dir, e);
        }
    }

    public synchronized void close() {
        saveDirty();
        cache.clear();
        dir = null;
        integrationSpeechScoped = false;
    }

    public Memory memory(UUID npc) {
        Memory m = cache.computeIfAbsent(npc, this::load);
        onAccess.accept(npc);
        return m;
    }

    public int cacheSize() {
        return cache.size();
    }

    /**
     * Persist this NPC if dirty, then drop it from the RAM cache. The next {@link #memory(UUID)}
     * reloads it from disk. Used by the Phase 4 memory LRU when the NPC unloads or goes idle.
     */
    public synchronized void unload(UUID id) {
        if (id == null) return;
        if (dir != null && dirty.contains(id)) {
            Memory m = cache.get(id);
            if (m != null) {
                try {
                    String json;
                    synchronized (m) {
                        json = GSON.toJson(m);
                    }
                    writeAtomically(id,json);
                    dirty.remove(id);
                } catch (IOException e) {
                    TradeOfImmersion.LOGGER.warn("Could not save memory for {} before unload", id, e);
                    return; // keep it in RAM so a later save can retry
                }
            } else {
                dirty.remove(id);
            }
        }
        cache.remove(id);
        dirty.remove(id);
    }

    private void writeAtomically(UUID id,String json) throws IOException {
        Path file=dir.resolve(id+".json"), tmp=dir.resolve(id+".json.tmp");
        try {
            Files.writeString(tmp,json,StandardCharsets.UTF_8);
            try { Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }

    private Memory load(UUID id) {
        if (dir != null) {
            Path f = dir.resolve(id + ".json");
            if (Files.exists(f)) {
                try {
                    Memory m = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Memory.class);
                    if (m != null) {
                        if (m.integrationEvents == null) m.integrationEvents = new ArrayList<>();
                        m.integrationEvents.removeIf(w -> w == null || w.fact() == null
                                || !w.fact().valid(SensitiveData::contains));
                        while (m.integrationEvents.size() > MAX_INTEGRATION_EVENTS) m.integrationEvents.remove(0);
                        return m;
                    }
                } catch (Exception e) {
                    TradeOfImmersion.LOGGER.warn("Bad memory file {}", f, e);
                }
            }
        }
        return new Memory();
    }

    public void event(UUID npc, String type, String text) {
        Memory m = memory(npc);
        synchronized (m) {
            m.events.add(new Line(System.currentTimeMillis(), type, dev.yucktheslime.tradeofimmersion.security.SensitiveData.redact(text)));
            int max = Math.max(20, ToiConfig.get().maxMemoryEvents);
            while (m.events.size() > max) m.events.remove(0);
        }
        dirty.add(npc);
    }

    private static final int MAX_INTEGRATION_EVENTS = 48;

    /** Separate, bounded typed observations: never inserted into the backend's world-event feed. */
    public boolean integration(UUID npc, IntegrationObservation fact, boolean experienced) {
        if (npc == null || fact == null || !fact.valid(SensitiveData::contains) || !enableIntegrationSpeechScope()) return false;
        Memory m = memory(npc);
        synchronized (m) {
            for (IntegrationWitness previous : m.integrationEvents) {
                IntegrationObservation old = previous.fact();
                if (old.id().equals(fact.id()) || (Math.abs(old.time() - fact.time()) <= 2000
                        && old.source().equals(fact.source()) && old.subjectId().equals(fact.subjectId())
                        && old.kind() == fact.kind() && java.util.Objects.equals(old.actorId(), fact.actorId())
                        && old.summary().equals(fact.summary()))) return false;
            }
            m.integrationEvents.add(new IntegrationWitness(fact, experienced));
            while (m.integrationEvents.size() > MAX_INTEGRATION_EVENTS) m.integrationEvents.remove(0);
            int score = m.monsterAttitude == null ? MonsterAttitude.initial(npc) : m.monsterAttitude;
            m.monsterAttitude = MonsterAttitude.update(score, fact);
        }
        dirty.add(npc);
        return true;
    }

    /** Write the persistent scope barrier before accepting the first fact; on failure reject
     * the integration fact, rather than later exposing it as a global spoken event. */
    private synchronized boolean enableIntegrationSpeechScope() {
        if (integrationSpeechScoped) return true;
        if (dir == null) return false;
        try {
            Path marker = dir.resolve(SPEECH_SCOPE_MARKER);
            if (!Files.exists(marker)) Files.createFile(marker);
            integrationSpeechScoped = true;
            return true;
        } catch (IOException e) {
            TradeOfImmersion.LOGGER.warn("Could not establish integration utterance scope; observation rejected");
            return false;
        }
    }

    public boolean integrationSpeechScoped() { return integrationSpeechScoped; }

    /** No global lookup. One NPC's real witness records are the only source. */
    public List<IntegrationWitness> recallIntegration(UUID npc, String query, int count) {
        Memory m = memory(npc);
        synchronized (m) {
            return RelevantMemory.recall(m.integrationEvents.stream()
                    .filter(w -> w != null && w.fact() != null && w.fact().valid(SensitiveData::contains))
                    .toList(), query, count, IntegrationWitness::summary);
        }
    }

    /** Typed, observer-local snapshot (at most the existing 48 retained records).
     * Keep UUID distinctions even when summaries happen to be identical. */
    public List<IntegrationWitness> integrationHistory(UUID npc) {
        Memory m = memory(npc);
        synchronized (m) {
            return m.integrationEvents.stream()
                    .filter(w -> w != null && w.fact() != null && w.fact().valid(SensitiveData::contains))
                    .toList();
        }
    }

    public int monsterAttitude(UUID npc) {
        Memory m = memory(npc);
        synchronized (m) {
            return m.monsterAttitude == null ? MonsterAttitude.initial(npc)
                    : Math.max(-4, Math.min(4, m.monsterAttitude));
        }
    }

    public record IntegrationWitness(IntegrationObservation fact, boolean experienced) {
        public String summary() { return (experienced ? "Experienced: " : "Witnessed: ") + fact.summary(); }
    }

    public void chat(UUID npc, String speaker, String text) {
        Memory m = memory(npc);
        synchronized (m) {
            m.chat.add(new Line(System.currentTimeMillis(), dev.yucktheslime.tradeofimmersion.security.SensitiveData.redact(speaker), dev.yucktheslime.tradeofimmersion.security.SensitiveData.redact(text)));
            while (m.chat.size() > 100) m.chat.remove(0);
        }
        dirty.add(npc);
    }

    public List<Line> recentEvents(UUID npc, int n) {
        Memory m = memory(npc);
        synchronized (m) {
            return new ArrayList<>(m.events.subList(Math.max(0, m.events.size() - n), m.events.size()));
        }
    }

    /** Recall recent and relevant older memories without new AI requests or disk scans. */
    public List<Line> recallEvents(UUID npc, String query, int count) {
        Memory m = memory(npc);
        synchronized (m) {
            return RelevantMemory.recall(m.events, query, count, Line::text);
        }
    }

    public List<Line> recentChat(UUID npc, int n) {
        Memory m = memory(npc);
        synchronized (m) {
            return new ArrayList<>(m.chat.subList(Math.max(0, m.chat.size() - n), m.chat.size()));
        }
    }

    public synchronized void saveDirty() {
        if (dir == null) return;
        for (UUID id : Set.copyOf(dirty)) {
            Memory m = cache.get(id);
            if (m == null) continue;
            try {
                String json;
                synchronized (m) {
                    json = GSON.toJson(m);
                }
                writeAtomically(id,json);
                dirty.remove(id);
            } catch (IOException e) {
                TradeOfImmersion.LOGGER.warn("Could not save memory for {}", id, e);
            }
        }
    }

    public static final class Memory {
        public int version = 1;
        public List<Line> events = new ArrayList<>();
        public List<Line> chat = new ArrayList<>();
        public List<IntegrationWitness> integrationEvents = new ArrayList<>();
        public Integer monsterAttitude;

    }

    /** {@code who} is the event type for events and the speaker for chat. */
    public record Line(long time, String who, String text) {
    }
}
