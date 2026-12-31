package dev.yucktheslime.tradeofimmersion.ai;

import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.budget.AiBudget;
import dev.yucktheslime.tradeofimmersion.budget.LlmQueue;
import dev.yucktheslime.tradeofimmersion.action.ActionExecutor;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.entity.CompanionEntity;
import dev.yucktheslime.tradeofimmersion.item.ItemInspector;
import dev.yucktheslime.tradeofimmersion.memory.ItemKnowledgeStore;
import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * The AI loop: turns chat and world events into backend requests, then speaks the reply and runs its actions
 * on the server thread. One request in flight per companion (newer triggers wait, latest wins), a minimum gap
 * between turns, a global per-minute cap, and a cooldown after failures (during which the offline mock answers,
 * if {@code aiFallbackToMock}).
 */
public final class CompanionBrain {
    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();
    private static final Deque<Long> RECENT = new ArrayDeque<>();
    private static final MockBackend MOCK = new MockBackend();
    private static AiBackend backend = MOCK;
    private static MinecraftServer server;
    private static volatile long failureUntil;
    private static volatile String lastError = "";
    private static volatile int ok, failed;

    private CompanionBrain() {
    }

    private static final class State {
        boolean inFlight;
        long lastTurn;
        Pending pending;
        /** Bumped by every run and every cancel: a completion for an older generation is ignored. */
        volatile int gen;
        /** Scoped to the actual conversation partner; do not use replies to another player for deduplication. */
        final RecentReplies<String> recent = new RecentReplies<>();
    }

    /**
     * {@code nudge} and {@code lastSaid} are set only on a repeat-guard retry (0.6.4): the one-time note for the prompt
     * and the reply the first answer repeated.
     */
    private record Pending(String speaker, String trigger, String eventType, int depth, String nudge, String lastSaid) {
        Pending(String speaker, String trigger, String eventType, int depth) {
            this(speaker, trigger, eventType, depth, null, null);
        }

        /** A player's own line (not an event, not a villager): the turns the repeat guard watches. */
        boolean playerLine() {
            return eventType == null && speaker != null && !speaker.isBlank() && !speaker.startsWith("villager:");
        }
    }

    /** The companion's newest line in its chat memory, or null. */
    static String lastSaid(CompanionEntity c) {
        var chat = NpcMemoryStore.get().recentChat(c.getUUID(), 20);
        for (int i = chat.size() - 1; i >= 0; i--) {
            if (c.name().equals(chat.get(i).who())) return chat.get(i).text();
        }
        return null;
    }

    public static void reload() {
        String b = ToiConfig.get().aiBackend.toLowerCase(Locale.ROOT).trim();
        AiBackend old = backend;
        backend = switch (b) {
            case "mock", "offline" -> MOCK;
            case "kagrenac" -> new KagrenacBackend();
            default -> new OpenAiBackend();
        };
        // world events still waiting for Kagrenac move to the new backend (or are dropped if it is not Kagrenac)
        if (old instanceof KagrenacBackend k) k.outbox.closeInto(backend instanceof KagrenacBackend nk ? nk.outbox : null);
        fallbackBackend = null;
        failureUntil = 0;
        TradeOfImmersion.LOGGER.info("AI backend: {}", backend.name());
    }

    private static AiBackend fallbackBackend;

    /**
     * What answers while the configured backend is failing: for Kagrenac, {@code kagrenacFallback} (a short line,
     * OpenAI-compatible/OpenRouter, mock or nothing); for the others the mock when {@code aiFallbackToMock}.
     * Null = stay silent.
     */
    static AiBackend fallback() {
        ToiConfig cfg = ToiConfig.get();
        if (!(backend instanceof KagrenacBackend)) return backend != MOCK && cfg.aiFallbackToMock ? MOCK : null;
        String f = cfg.kagrenacFallback == null ? "line" : cfg.kagrenacFallback.toLowerCase(Locale.ROOT).trim();
        AiBackend fb = fallbackBackend;
        String want = switch (f) {
            case "openai", "openrouter", "ollama" -> "openai";
            case "mock", "offline" -> "mock";
            case "none", "off", "silent" -> "none";
            default -> "line";
        };
        if (want.equals("mock")) return MOCK;
        if (fb == null || !fb.name().startsWith(want.equals("openai") ? "openai(" : "fallback(" + want)) {
            fb = switch (want) {
                case "openai" -> new OpenAiBackend();
                case "none" -> new QuietFallbackBackend(true);
                default -> new QuietFallbackBackend(false);
            };
            fallbackBackend = fb;
        }
        return fb;
    }

    public static void start(MinecraftServer s) {
        server = s;
        STATES.clear();
        String world = s.getWorldData().getLevelName();
        KagrenacBackend.worldSession = KagrenacBackend.safeId("mc-" + world);
        reload();
        KagrenacWorld.reset();
    }

    public static void stop() {
        server = null;
        STATES.clear();
    }

    public static AiBackend backend() {
        return backend;
    }

    /** Backend to use right now: the configured one, or the mock while cooling down after a failure. */
    public static AiBackend active() {
        boolean down = System.currentTimeMillis() < failureUntil
                || backend instanceof KagrenacBackend k && k.outbox.offline(); // events already know it is unreachable
        if (backend != MOCK && down) {
            AiBackend fb = fallback();
            if (fb != null) return fb;
        }
        return backend;
    }

    public static String status() {
        long cd = Math.max(0, failureUntil - System.currentTimeMillis()) / 1000;
        return "backend " + backend.name() + (backend instanceof KagrenacBackend k ? " [" + k.serverInfo() + "; events " + k.outbox.status() + "]" : "")
                + ", active " + active().name() + ", ok " + ok + ", failed " + failed
                + (cd > 0 ? ", cooling down " + cd + "s" : "") + (lastError.isBlank() ? "" : ", last error: " + lastError)
                + ", item knowledge " + ItemKnowledgeStore.get().size()
                + ", " + AiBudget.status();
    }

    // ------------------------------------------------------------------ triggers

    public static void onChat(CompanionEntity c, String speaker, String text) {
        AiBudget.noteInteraction(c.getUUID());
        NpcMemoryStore.get().chat(c.getUUID(), speaker, text);
        request(c, new Pending(speaker, text, null, 0));
    }

    /** A world event the companion noticed and may react to (item_given, combat_started, death, ...). */
    public static void onEvent(CompanionEntity c, String type, String text) {
        if (!ToiConfig.get().reactToEvents) return;
        request(c, new Pending("", text, type, 0));
    }

    /** A villager answered this companion. */
    public static void onVillagerLine(CompanionEntity c, String villagerName, String line) {
        request(c, new Pending("villager:" + villagerName, villagerName + " (villager) says to you: " + line
                + "\nAnswer them with \"say\" (they hear you), or use talk_to_villager to continue, or end the conversation.", "villager_line", 0));
    }

    /**
     * Group conversations (0.6.3): the companion overheard its owner talking with another NPC and may join in with one
     * line (or stay quiet). Runs as an "overheard" event turn, so its reply never starts another join.
     */
    public static void onOverheard(CompanionEntity c, String text) {
        AiBudget.noteInteraction(c.getUUID());
        request(c, new Pending("", text, "overheard", 0));
    }

    /** Whether this companion is thinking about a turn or has one waiting. */
    public static boolean busy(UUID id) {
        State s = STATES.get(id);
        return s != null && (s.inFlight || s.pending != null);
    }

    private static void request(CompanionEntity c, Pending p) {
        if (!ToiConfig.get().enabled || c.getServer() == null) return;
        State s = STATES.computeIfAbsent(c.getUUID(), k -> new State());
        long now = System.currentTimeMillis();
        // New player input supersedes the prior turn for every backend, even when the budget
        // delays the replacement. Do not let an outdated response speak, act or start a retry.
        if (p.playerLine()) {
            if (s.inFlight) {
                s.gen++;
                s.inFlight = false;
                if (backend instanceof KagrenacBackend k && active() == k
                        && ToiConfig.get().kagrenacCancelOnInterrupt) {
                    k.cancel(KagrenacBackend.companionId(c.getUUID().toString()));
                }
            }
            s.pending = null;
        }
        if (s.inFlight || now - s.lastTurn < ToiConfig.get().aiMinSecondsBetweenTurns * 1000
                || !AiBudget.isActive(c) || !takeSlot(now)) {
            // keep the most important pending trigger: chat beats events (also waits for an AI budget slot)
            if (s.pending == null || p.eventType == null || s.pending.eventType != null) s.pending = p;
            return;
        }
        run(c, s, p);
    }

    public static boolean trySlot() {
        return takeSlot(System.currentTimeMillis());
    }

    private static synchronized boolean takeSlot(long now) {
        while (!RECENT.isEmpty() && now - RECENT.peekFirst() > 60_000) RECENT.pollFirst();
        if (RECENT.size() >= Math.max(1, ToiConfig.get().aiMaxRequestsPerMinute)) return false;
        RECENT.addLast(now);
        return true;
    }

    private static void run(CompanionEntity c, State s, Pending p) {
        TurnRequest req;
        try {
            req = PromptBuilder.build(c, p.speaker, p.trigger, p.eventType, p.nudge);
        } catch (Exception e) {
            TradeOfImmersion.LOGGER.error("Prompt build failed", e);
            return;
        }
        List<String> recent = p.playerLine() ? s.recent.lines(p.speaker) : List.of();
        s.inFlight = true;
        s.lastTurn = System.currentTimeMillis();
        int gen = ++s.gen;
        AiBackend b = active();
        MinecraftServer srv = c.getServer();
        UUID id = c.getUUID();
        CompletableFuture<AiReply> f;
        try {
            f = LlmQueue.get().submit(() -> s.gen == gen ? b.companionTurn(req) : CompletableFuture.completedFuture(null));
        } catch (Exception e) {
            f = CompletableFuture.failedFuture(e);
        }
        f.whenComplete((reply, err) -> srv.execute(() -> {
            if (s.gen != gen) return; // cancelled or replaced: ignore, send no result report
            s.inFlight = false;
            s.lastTurn = System.currentTimeMillis();
            CompanionEntity live = find(srv, id);
            if (live == null || live != c || STATES.get(id) != s) return; // unloaded/replaced: drop reply and actions
            AiReply r = reply;
            Throwable root = err == null ? null : err.getCause() != null ? err.getCause() : err;
            if (root instanceof KagrenacBackend.StaleTurnException) {
                TradeOfImmersion.LOGGER.debug("Dropped a stale Kagrenac reply for {}: {}", live.name(), root.getMessage());
                return;
            }
            if (err != null) {
                failed++;
                Throwable cause = err.getCause() != null ? err.getCause() : err;
                lastError = cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
                if (lastError.length() > 200) lastError = lastError.substring(0, 200);
                dev.yucktheslime.tradeofimmersion.util.QuietLog.warn("ai-turn", "AI turn failed ({}): {}; using the fallback for "
                        + ToiConfig.get().aiFailureCooldownSeconds + "s", b.name(), lastError);
                failureUntil = System.currentTimeMillis() + ToiConfig.get().aiFailureCooldownSeconds * 1000L;
                AiBackend fb = b == backend ? fallback() : null;
                if (fb == MOCK) {
                    r = MockBackend.reply(req);
                } else if (fb != null) {
                    // async fallback (short line or OpenAI-compatible): its reply is applied when it arrives
                    int g2 = ++s.gen;
                    s.inFlight = true;
                    LlmQueue.get().submit(() -> s.gen == g2 ? fb.companionTurn(req) : CompletableFuture.completedFuture(null)).whenComplete((r2, e2) -> srv.execute(() -> {
                        if (s.gen != g2) return;
                        s.inFlight = false;
                        CompanionEntity c2 = find(srv, id);
                        if (c2 == c && STATES.get(id) == s && e2 == null && r2 != null) {
                            String echoed = RepeatGuard.matchingRecent(r2.say(), recent);
                            apply(c2, echoed == null ? r2 : new AiReply("", r2.actions(), r2.learn(), r2.trace()), p);
                        }
                    }));
                    return;
                } else {
                    if (p.eventType == null && ToiConfig.get().chatShowAiErrors) live.say("...(I can't think straight right now: AI backend unreachable)");
                    return;
                }
            } else {
                ok++;
                if (b == backend) dev.yucktheslime.tradeofimmersion.util.QuietLog.clear("ai-turn");
            }
            if (r == null) return;
            if (!recent.isEmpty()) {
                r = guardRepeat(live, s, p, r, recent, b);
                if (r == null) return; // asked once more
            }
            apply(live, r, p);
        }));
    }

    /**
     * Repeat guard (0.6.4) for a player's line: a reply the same as or nearly the same as the companion's previous line
     * is asked for once more with a note (unless Kagrenac already retried it, or the AI budget or per-minute cap says
     * no); a reply that still repeats keeps its actions but is not spoken. Returns null when a retry was started.
     */
    private static AiReply guardRepeat(CompanionEntity c, State s, Pending p, AiReply r, List<String> recent, AiBackend b) {
        String lastSaid = RepeatGuard.matchingRecent(r.say(), recent);
        if (lastSaid == null) return r;
        boolean immediate = RepeatGuard.similar(r.say(), recent.get(0));
        boolean serverRetried = b instanceof KagrenacBackend k && k.has("repeat_guard");
        RepeatGuard.Verdict v = RepeatGuard.verdict(r.say(), lastSaid, p.nudge == null ? 0 : 1, serverRetried, immediate);
        if (v == RepeatGuard.Verdict.SPEAK) return r;
        if (v == RepeatGuard.Verdict.RETRY && r.actions().isEmpty() && AiBudget.isActive(c) && takeSlot(System.currentTimeMillis())) {
            TradeOfImmersion.LOGGER.info("{} repeated its last line; asking once more", c.name());
            run(c, s, new Pending(p.speaker, p.trigger, null, p.depth, RepeatGuard.nudge(lastSaid), lastSaid));
            return null;
        }
        TradeOfImmersion.LOGGER.info("{} repeated its last line again; the line was dropped", c.name());
        if (r.actions().isEmpty() && c.getServer() != null) {
            var pl = c.getServer().getPlayerList().getPlayerByName(p.speaker);
            if (pl != null) dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(pl, c.name()
                    + " only repeated what they said before (line dropped). Try saying it another way.");
        }
        return new AiReply("", r.actions(), r.learn(), r.trace());
    }

    private static void apply(CompanionEntity c, AiReply r, Pending p) {
        if (r.say() != null && !r.say().isBlank()) {
            c.say(r.say());
            if (p.playerLine()) {
                State state = STATES.get(c.getUUID());
                if (state != null) state.recent.add(p.speaker, r.say());
            }
            dev.yucktheslime.tradeofimmersion.voice.VoiceSync.spoke(c, KagrenacBackend.companionId(c.getUUID().toString()), r.say(),
                    r.trace() == null ? "" : r.trace().requestId(), c.getGender());
            if (p.speaker != null && p.speaker.startsWith("villager:")) {
                dev.yucktheslime.tradeofimmersion.villager.VillagerTalk.companionReplied(c, r.say(), r.actions().stream()
                        .anyMatch(a -> a.has("action") && a.get("action").getAsString().equals("talk_to_villager")));
            }
            if (p.eventType == null && p.speaker != null && !p.speaker.isBlank() && !p.speaker.startsWith("villager:") && c.getServer() != null) {
                // a player's line answered: villagers nearby overhear it, and one may join in (group conversations)
                var pl = c.getServer().getPlayerList().getPlayerByName(p.speaker);
                dev.yucktheslime.tradeofimmersion.villager.GroupTalk.overhear(c, c.name() + " said to " + p.speaker + ": " + r.say(), java.util.Set.of(c.getUUID()));
                if (pl != null) dev.yucktheslime.tradeofimmersion.villager.GroupTalk.afterReply(pl, c, c.name(), p.trigger, r.say());
            }
        }
        for (AiReply.Learn l : r.learn()) {
            String id = resolveItemId(c, l.item());
            if (id != null) ItemKnowledgeStore.get().addNote(id, l.notes());
        }
        if (r.actions().isEmpty()) {
            report(r, List.of());
            return;
        }
        List<ActionExecutor.Result> results = ActionExecutor.run(c, r.actions());
        report(r, results);
        boolean interesting = results.stream().anyMatch(x -> !x.ok() || x.action().equals("inspect_item"));
        if (interesting && p.depth == 0) {
            String text = "[result] " + results.stream().map(ActionExecutor.Result::toString).collect(Collectors.joining(" | "));
            State s = STATES.computeIfAbsent(c.getUUID(), k -> new State());
            Pending follow = new Pending("", text, "action_result", 1);
            // follow-ups run as soon as the gap allows (via tick)
            if (s.pending == null || s.pending.eventType != null) s.pending = follow;
        }
    }

    /**
     * result.php: what the game did with each action the Kagrenac server returned. "handled" means our handler
     * ran and accepted the order (the outcome, such as arriving, is logged later as an action_result event).
     */
    private static void report(AiReply r, List<ActionExecutor.Result> results) {
        if (r.trace() == null || !(backend instanceof KagrenacBackend k)) return;
        Map<String, String[]> outcomes = new java.util.LinkedHashMap<>();
        List<ActionExecutor.Result> left = new java.util.ArrayList<>(results);
        for (var a : r.actions()) {
            if (!a.has("_proto")) continue;
            String proto = a.get("_proto").getAsString();
            String mod = a.get("action").getAsString();
            ActionExecutor.Result match = null;
            for (var x : left) {
                if (x.action().equals(mod)) {
                    match = x;
                    break;
                }
            }
            if (match == null) {
                outcomes.put(proto, new String[]{"rejected", "same handler already used in this reply"});
                continue;
            }
            left.remove(match);
            String status = match.ok() ? "handled" : match.text().equals("not an allowed action") ? "rejected" : "failed";
            outcomes.put(proto, new String[]{status, match.text()});
        }
        k.reportResults(r.trace(), outcomes);
    }

    /** The companion died or was removed: cancel its in-flight Kagrenac turn. */
    public static void onCompanionGone(CompanionEntity c) {
        State s = STATES.remove(c.getUUID());
        if (s != null && s.inFlight) {
            s.gen++;
            if (backend instanceof KagrenacBackend k) k.cancel(KagrenacBackend.companionId(c.getUUID().toString()));
        }
        AiBudget.onNpcUnloaded(c.getUUID());
    }

    /** /npc ai cancel: drop what the companion is thinking about. */
    public static boolean cancel(CompanionEntity c) {
        State s = STATES.get(c.getUUID());
        if (s == null || !s.inFlight) return false;
        s.gen++;
        s.inFlight = false;
        s.pending = null;
        if (backend instanceof KagrenacBackend k) k.cancel(KagrenacBackend.companionId(c.getUUID().toString()));
        return true;
    }

    private static String resolveItemId(CompanionEntity c, String item) {
        if (item == null || item.isBlank()) return null;
        if (item.contains(":")) return item.trim();
        int slot = ActionExecutor.findItem(c, item);
        if (slot >= 0) return ItemInspector.id(c.inventory.getItem(slot));
        ItemStack hand = c.getMainHandItem();
        if (ActionExecutor.matches(hand, item)) return ItemInspector.id(hand);
        if (c.getOwner() != null && ActionExecutor.matches(c.getOwner().getMainHandItem(), item)) return ItemInspector.id(c.getOwner().getMainHandItem());
        return null;
    }

    /** Called every server tick: flushes pending triggers when allowed. */
    public static void tick(MinecraftServer srv) {
        if (srv.getTickCount() % 10 != 0 || STATES.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (var e : STATES.entrySet()) {
            State s = e.getValue();
            if (s.pending == null || s.inFlight || now - s.lastTurn < ToiConfig.get().aiMinSecondsBetweenTurns * 1000) continue;
            CompanionEntity c = find(srv, e.getKey());
            if (c == null) {
                s.pending = null;
                continue;
            }
            if (!AiBudget.isActive(c)) continue; // stay queued until proximity/cap allows
            if (!takeSlot(now)) return;
            Pending p = s.pending;
            s.pending = null;
            run(c, s, p);
        }
    }

    public static CompanionEntity find(MinecraftServer srv, UUID id) {
        for (ServerLevel level : srv.getAllLevels()) {
            Entity e = level.getEntity(id);
            if (e instanceof CompanionEntity c && c.isAlive()) return c;
        }
        return null;
    }
}
