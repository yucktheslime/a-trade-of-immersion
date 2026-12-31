package dev.yucktheslime.tradeofimmersion.memory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Per-villager conversation log persisted as JSON in the world save:
 * {@code <world>/data/tradeofimmersion/villagers/<villager-uuid>.json}.
 *
 * <p>Both sides read it: the companion gets the recent lines injected as context when it meets the
 * villager, and the villager reply generator uses them in the villager's prompt. Companions are
 * keyed by their <em>name</em> (not entity UUID), so a companion re-spawned under the same name keeps
 * its history with the villager.
 */
public final class ConversationMemoryStore {
    private static final ConversationMemoryStore INSTANCE = new ConversationMemoryStore();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Map<UUID, VillagerLog> logs = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private Path dir;

    public static ConversationMemoryStore get() {
        return INSTANCE;
    }

    /** Optional hook (Phase 4 budget) fired on every cache access so the LRU can track this villager. */
    public static volatile Consumer<UUID> onAccess = id -> { };

    public synchronized void open(MinecraftServer server) {
        open(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(TradeOfImmersion.MOD_ID).resolve("villagers"));
    }

    /** Open a directory directly (world load, or unit tests that do not boot a server). */
    public synchronized void open(Path directory) {
        logs.clear();
        dirty.clear();
        dir = directory;
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            TradeOfImmersion.LOGGER.error("Could not create memory dir {}", dir, e);
        }
    }

    public synchronized void close() {
        logs.clear();
        dirty.clear();
        dir = null;
    }

    public VillagerLog log(UUID villager) {
        VillagerLog log = logs.computeIfAbsent(villager, this::load);
        onAccess.accept(villager);
        return log;
    }

    public int cacheSize() {
        return logs.size();
    }

    /**
     * Persist this villager log if dirty, then drop it from the RAM cache. The next {@link #log(UUID)}
     * reloads it from disk. Used by the Phase 4 memory LRU when the villager unloads or goes idle.
     */
    public synchronized void unload(UUID id) {
        if (id == null) return;
        if (dir != null && dirty.contains(id)) {
            VillagerLog log = logs.get(id);
            if (log != null) {
                Path file = dir.resolve(id + ".json");
                Path tmp = dir.resolve(id + ".json.tmp");
                try {
                    synchronized (log) {
                        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                            GSON.toJson(log, w);
                        }
                    }
                    Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    dirty.remove(id);
                } catch (IOException e) {
                    TradeOfImmersion.LOGGER.warn("Could not save conversation log {} before unload", file, e);
                    return;
                }
            } else {
                dirty.remove(id);
            }
        }
        logs.remove(id);
        dirty.remove(id);
    }

    public int entryCount(UUID villager) {
        return log(villager).entries.size();
    }

    public void append(UUID villager, String villagerName, String companionName, Speaker speaker, String text, long gameTime) {
        VillagerLog log = log(villager);
        synchronized (log) {
            log.villagerUuid = villager.toString();
            log.villagerName = villagerName;
            log.entries.add(new Entry(System.currentTimeMillis(), gameTime, speaker, companionName, dev.yucktheslime.tradeofimmersion.security.SensitiveData.redact(text)));
            int max = Math.max(10, ToiConfig.get().maxLogEntries);
            if (speaker == Speaker.OVERHEARD) {
                // overheard lines never crowd out the villager's own conversations
                int heard = 0;
                for (Entry e : log.entries) if (e.speaker == Speaker.OVERHEARD) heard++;
                for (int i = 0; i < log.entries.size() && heard > MAX_OVERHEARD; i++) {
                    if (log.entries.get(i).speaker == Speaker.OVERHEARD) {
                        log.entries.remove(i--);
                        heard--;
                    }
                }
            }
            while (log.entries.size() > max) log.entries.remove(0);
            if (speaker != Speaker.OVERHEARD) log.exchangesByCompanion.merge(companionName, speaker == Speaker.VILLAGER ? 1 : 0, Integer::sum);
        }
        dirty.add(villager);
    }

    /** Last {@code n} lines between this villager and (optionally) one companion, oldest first. */
    public List<String> recentLines(UUID villager, String companionName, int n) {
        VillagerLog log = log(villager);
        List<String> out = new ArrayList<>();
        synchronized (log) {
            for (int i = log.entries.size() - 1; i >= 0 && out.size() < n; i--) {
                Entry e = log.entries.get(i);
                if (companionName != null && !companionName.equals(e.companion)) continue;
                if (e.speaker == Speaker.OVERHEARD) {
                    out.add(0, "(overheard) " + e.text);
                    continue;
                }
                String who = e.speaker == Speaker.VILLAGER ? log.villagerName : e.companion;
                out.add(0, who + ": " + e.text);
            }
        }
        return out;
    }

    /**
     * The newest line {@code speaker} said in this villager's log, to {@code companionName} (null = to anyone), or null.
     * Used by the repeat guard (0.6.4) to compare a new villager reply with its previous one.
     */
    public String lastLine(UUID villager, String companionName, Speaker speaker) {
        VillagerLog log = log(villager);
        synchronized (log) {
            for (int i = log.entries.size() - 1; i >= 0; i--) {
                Entry e = log.entries.get(i);
                if (e.speaker != speaker) continue;
                if (companionName != null && !companionName.equals(e.companion)) continue;
                if (e.text == null || e.text.isBlank() || e.text.startsWith("(")) continue; // action notes "(...)" are not lines
                return e.text;
            }
        }
        return null;
    }

    /** Recent genuine spoken lines (newest first), with an exact partner filter. Action notes are excluded. */
    public List<String> recentSpokenLines(UUID villager, String companionName, Speaker speaker, int cap) {
        if (companionName == null || cap <= 0) return List.of();
        VillagerLog log = log(villager);
        List<String> out = new ArrayList<>();
        synchronized (log) {
            for (int i = log.entries.size() - 1; i >= 0 && out.size() < cap; i--) {
                Entry e = log.entries.get(i);
                if (e.speaker != speaker || !companionName.equals(e.companion)) continue;
                if (e.text == null || e.text.isBlank() || e.text.startsWith("(")) continue;
                out.add(e.text);
            }
        }
        return out;
    }

    /** Partner key under which lines a villager only overheard are kept (never a real name: names have no '~'). */
    public static final String OVERHEARD_KEY = "~heard";
    /** Max overheard lines kept per villager log. */
    public static final int MAX_OVERHEARD = 20;

    /**
     * Something this villager overheard nearby ({@code text} already says who said it to whom). Kept in the same log
     * under {@link #OVERHEARD_KEY}, so it never shows up as something said to the villager in a one-on-one prompt.
     */
    public void overheard(UUID villager, String villagerName, String text, long gameTime) {
        if (villager == null || text == null || text.isBlank()) return;
        append(villager, villagerName, OVERHEARD_KEY, Speaker.OVERHEARD, text, gameTime);
    }

    /** The last {@code n} lines this villager overheard within {@code maxAgeMs} (0 = any age), oldest first. */
    public List<String> recentOverheard(UUID villager, int n, long maxAgeMs) {
        VillagerLog log = log(villager);
        List<String> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        synchronized (log) {
            for (int i = log.entries.size() - 1; i >= 0 && out.size() < n; i--) {
                Entry e = log.entries.get(i);
                if (e.speaker != Speaker.OVERHEARD) continue;
                if (maxAgeMs > 0 && now - e.realTimeMs > maxAgeMs) break;
                out.add(0, e.text);
            }
        }
        return out;
    }

    public synchronized void saveDirty() {
        if (dir == null) return;
        for (UUID id : List.copyOf(dirty)) {
            VillagerLog log = logs.get(id);
            if (log == null) continue;
            Path file = dir.resolve(id + ".json");
            Path tmp = dir.resolve(id + ".json.tmp");
            try {
                synchronized (log) {
                    try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                        GSON.toJson(log, w);
                    }
                }
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                dirty.remove(id);
            } catch (IOException e) {
                TradeOfImmersion.LOGGER.warn("Failed to save conversation log {}", file, e);
            }
        }
    }

    private VillagerLog load(UUID id) {
        if (dir != null) {
            Path file = dir.resolve(id + ".json");
            if (Files.exists(file)) {
                try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    VillagerLog log = GSON.fromJson(r, VillagerLog.class);
                    if (log != null) {
                        if (log.entries == null) log.entries = new ArrayList<>();
                        if (log.exchangesByCompanion == null) log.exchangesByCompanion = new LinkedHashMap<>();
                        return log;
                    }
                } catch (Exception e) {
                    TradeOfImmersion.LOGGER.warn("Corrupt conversation log {}, starting fresh", file, e);
                }
            }
        }
        VillagerLog log = new VillagerLog();
        log.villagerUuid = id.toString();
        return log;
    }

    /** COMPANION is the other side (a companion or a player); OVERHEARD a line the villager only heard nearby (0.6.3). */
    public enum Speaker { COMPANION, VILLAGER, OVERHEARD }

    public static final class VillagerLog {
        public int version = 1;
        public String villagerUuid;
        public String villagerName = "";
        /** Number of villager lines exchanged per companion name. */
        public Map<String, Integer> exchangesByCompanion = new LinkedHashMap<>();
        public List<Entry> entries = new ArrayList<>();
    }

    public record Entry(long realTimeMs, long gameTime, Speaker speaker, String companion, String text) {
    }
}
