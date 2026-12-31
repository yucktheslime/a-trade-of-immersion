package dev.yucktheslime.tradeofimmersion.villager;

import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.budget.AiBudget;
import dev.yucktheslime.tradeofimmersion.budget.LlmQueue;
import dev.yucktheslime.tradeofimmersion.ai.CompanionBrain;
import dev.yucktheslime.tradeofimmersion.ai.RepeatGuard;
import dev.yucktheslime.tradeofimmersion.ai.VillagerRequest;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.entity.CompanionEntity;
import dev.yucktheslime.tradeofimmersion.memory.ConversationMemoryStore;
import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import dev.yucktheslime.tradeofimmersion.util.McaVillagerUtil;
import dev.yucktheslime.tradeofimmersion.util.VillagerProfile;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Companion &lt;-&gt; MCA villager conversations. The villager's line comes from the same AI backend, prompted
 * with its MCA profile (personality, mood, profession, hearts with the owner) and the saved conversation log;
 * the companion can answer, up to {@code maxVillagerExchanges} villager lines per conversation.
 */
public final class VillagerTalk {
    private record TurnKey(UUID npc, UUID player) {}
    private static final dev.yucktheslime.tradeofimmersion.ai.TurnFence<TurnKey> PLAYER_TURNS =
            new dev.yucktheslime.tradeofimmersion.ai.TurnFence<>();
    public static void clearTurns() { PLAYER_TURNS.clear(); }

    private VillagerTalk() {
    }

    public static void companionSpeaks(CompanionEntity c, VillagerEntityMCA v, String message, boolean initial) {
        if (c.getServer() == null || message == null || message.isBlank()) return;
        if (initial && !v.getUUID().equals(c.talkingVillager)) c.villagerExchanges = 0;
        c.talkingVillager = v.getUUID();
        String vName = McaVillagerUtil.name(v);
        if (initial) c.say("(to " + vName + ") " + message);
        McaVillagerUtil.lookAt(v, c);
        ToiConfig cfg = ToiConfig.get();
        // read the history before this line is saved, so the prompt has it once (as the latest turn), not twice
        List<String> history = ConversationMemoryStore.get().recentLines(v.getUUID(), c.name(), cfg.historyLinesInPrompt);
        List<String> recentReplies = ConversationMemoryStore.get().recentSpokenLines(v.getUUID(), c.name(), ConversationMemoryStore.Speaker.VILLAGER, RepeatGuard.RECENT_REPLY_LIMIT);
        ConversationMemoryStore.get().append(v.getUUID(), vName, c.name(), ConversationMemoryStore.Speaker.COMPANION, message, c.level().getGameTime());
        if (!McaVillagerUtil.canTalk(v)) {
            NpcMemoryStore.get().event(c.getUUID(), "talk", vName + " can't talk right now (asleep or busy)");
            return;
        }
        AiBudget.noteInteraction(v.getUUID());
        AiBudget.noteInteraction(c.getUUID());
        if (!AiBudget.isActive(v)) {
            NpcMemoryStore.get().event(c.getUUID(), "talk", vName + " didn't answer (AI budget: not active)");
            return;
        }
        if (!CompanionBrain.trySlot()) {
            NpcMemoryStore.get().event(c.getUUID(), "talk", vName + " didn't answer (AI rate limit)");
            return;
        }
        VillagerProfile prof = McaVillagerUtil.profile(v, c.getOwner());
        String system = "You are " + vName + ", a villager in a Minecraft village (MCA). " + prof.describe()
                + "\nA traveller named " + c.name() + " (who travels with " + c.getOwnerName() + ") is talking to you. "
                + replyRules(cfg)
                + "Let your personality, mood and how much you like " + c.getOwnerName() + " show. Never mention being an AI.";
        var local = cfg.villagerLocalAwareness ? VillagerScene.snapshot(v, message) : null;
        String user = (local == null ? "" : local.prompt()) + prompt(history, List.of(), c.name(), message);
        Map<String, String> ctx = new LinkedHashMap<>();
        ctx.put("profession", prof.profession());
        ctx.put("personality", prof.personality());
        ctx.put("mood", prof.mood());
        ctx.put("speaker_owner", c.getOwnerName());
        ctx.put("persona", prof.describe());
        ctx.put("reply_max_words", String.valueOf(maxWords(cfg)));
        if (local != null) local.context(ctx);
        MinecraftServer srv = c.getServer();
        UUID cid = c.getUUID(), vid = v.getUUID();
        LlmQueue.get().submit(() -> CompanionBrain.active().villagerLine(new VillagerRequest(vid.toString(), vName, c.name(), system, user, message, ctx)))
                .whenComplete((line, err) -> srv.execute(() -> {
                    CompanionEntity comp = CompanionBrain.find(srv, cid);
                    VillagerEntityMCA vill = findVillager(srv, vid);
                    if (vill == null) return;
                    if (err != null || line == null || line.isBlank()) {
                        if (err != null) dev.yucktheslime.tradeofimmersion.util.QuietLog.warn("villager-line", "Villager line failed: {}", err.toString());
                        return;
                    }
                    String clean = line.replaceAll("^\"|\"$", "").trim();
                    if (RepeatGuard.matchingRecent(clean, recentReplies) != null) {
                        // a villager-companion chat is automatic: a repeated line ends it instead of costing a retry
                        TradeOfImmersion.LOGGER.debug("Villager {} repeated its last line to {}; conversation ended", vName, comp == null ? "?" : comp.name());
                        if (comp != null) comp.talkingVillager = null;
                        return;
                    }
                    dev.yucktheslime.tradeofimmersion.voice.VoiceSync.spoke(vill, dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend.villagerId(vid.toString()),
                            clean, "", prof.gender().isEmpty() ? "neutral" : prof.gender());

                    McaVillagerUtil.say(vill, clean);
                    spokeEvent(vid, vName + " (villager) told " + (comp == null ? "a traveller" : comp.name()) + ": " + clean);
                    ConversationMemoryStore.get().append(vid, vName, comp == null ? "" : comp.name(), ConversationMemoryStore.Speaker.VILLAGER, clean, vill.level().getGameTime());
                    if (comp == null) return;
                    NpcMemoryStore.get().event(cid, "talk", vName + " told you: " + clean);
                    NpcMemoryStore.get().chat(cid, vName, clean);
                    comp.villagerExchanges++;
                    comp.lastVillagerLineTick = comp.level().getGameTime();
                    if (comp.villagerExchanges < cfg.maxVillagerExchanges) CompanionBrain.onVillagerLine(comp, vName, clean);
                    else comp.talkingVillager = null;
                }));
    }

    static int maxWords(ToiConfig cfg) {
        return Math.max(5, Math.min(150, cfg.villagerReplyMaxWords));
    }

    /** The answering rules shared by villager prompts (also sent to Kagrenac as context reply_max_words). */
    static String replyRules(ToiConfig cfg) {
        return "Answer in character, in at most " + maxWords(cfg) + " words, as plain spoken text on one line. "
                + "Answer what was just said to you (the last line); never repeat one of your earlier replies, say something new. If the speaker changed topics, follow the new topic. Use prior memories only when relevant; if the current question is unclear, ask a brief clarifying question rather than returning to an old answer. ";
    }

    /**
     * The user prompt of a one-on-one villager turn: earlier lines (oldest first, without the current one), anything
     * overheard, then the current line, clearly marked as the latest turn.
     */
    static String prompt(List<String> history, List<String> heard, String who, String message) {
        StringBuilder u = new StringBuilder();
        if (!history.isEmpty()) u.append("Earlier conversation (oldest first):\n").append(String.join("\n", history)).append("\n\n");
        if (!heard.isEmpty()) u.append("Overheard nearby a moment ago:\n").append(String.join("\n", heard)).append("\n\n");
        u.append("Now ").append(who).append(" says to you: \"").append(message).append("\"\n")
                .append("Answer that, in character. Your reply:");
        return u.toString();
    }

    /**
     * A villager's spoken line as a Kagrenac event, tagged with the speaker (context speaker_id) so the server leaves
     * it out of that villager's own prompt. A server without {@code spoken_event_scoping} (before 0.3.9-toi) would put
     * it in every NPC's prompt, the speaker's too, next to the same line in its history, so it is not sent there.
     */
    static void spokeEvent(UUID villager, String text) {
        // Once a witnessed mod fact is recorded, free-form replies can paraphrase it, including
        // later from conversation history. Scope the dashboard log to the speaker instead of
        // making it session-global knowledge; actual local overhearing continues as before.
        if (NpcMemoryStore.get().integrationSpeechScoped()) {
            dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.scopedVillagerSpeech(villager, text);
            return;
        }
        var k = dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.kagrenac();
        if (k == null || !k.has("spoken_event_scoping")) return;
        dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.event("villager_spoke", null, text,
                Map.of("speaker_id", dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend.villagerId(villager.toString())));
    }

    /**
     * A player talks to an MCA villager from the dialogue box (typed or push-to-talk): the villager answers through
     * the same AI backend with its MCA profile and the saved conversation, out loud (MCA's villager message, so it
     * also shows in the box) and with its voice when voice is on. A reply that repeats the villager's last reply to
     * this player is retried once (unless the Kagrenac server already did) and otherwise dropped (0.6.4).
     */
    public static void playerSpeaks(net.minecraft.server.level.ServerPlayer p, VillagerEntityMCA v, String message) {
        if (message == null || message.isBlank()) return;
        String vName = McaVillagerUtil.name(v);
        String who = p.getGameProfile().getName();
        McaVillagerUtil.lookAt(v, p);
        ToiConfig cfg = ToiConfig.get();
        // read the history before this line is saved, so the prompt has it once (as the latest turn), not twice
        List<String> history = ConversationMemoryStore.get().recentLines(v.getUUID(), who, cfg.historyLinesInPrompt);
        List<String> recentReplies = ConversationMemoryStore.get().recentSpokenLines(v.getUUID(), who, ConversationMemoryStore.Speaker.VILLAGER, RepeatGuard.RECENT_REPLY_LIMIT);
        TurnKey key = new TurnKey(v.getUUID(), p.getUUID());
        long token = PLAYER_TURNS.begin(key);
        ConversationMemoryStore.get().append(v.getUUID(), vName, who, ConversationMemoryStore.Speaker.COMPANION, message, v.level().getGameTime());
        if (!McaVillagerUtil.canTalk(v)) {
            PLAYER_TURNS.finish(key, token);
            dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(p, vName + " can't talk right now.");
            return;
        }
        AiBudget.noteInteraction(v.getUUID());
        if (!AiBudget.isActive(v)) {
            PLAYER_TURNS.finish(key, token);
            dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(p, vName + " didn't answer (too many NPCs thinking nearby, try again in a moment).");
            return;
        }
        if (!CompanionBrain.trySlot()) {
            PLAYER_TURNS.finish(key, token);
            dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(p, vName + " didn't answer (AI rate limit, try again in a moment).");
            return;
        }
        VillagerProfile prof = McaVillagerUtil.profile(v, p);
        List<String> acts = cfg.villagerActions ? McaActions.allowed(cfg.villagerAllowedActions) : List.of();
        String system = "You are " + vName + ", a villager in a Minecraft village (MCA). " + prof.describe()
                + "\nA player named " + who + " is talking to you. "
                + replyRules(cfg)
                + "Let your personality, mood and how much you like " + who + " show. Never mention being an AI.";
        List<String> heard = cfg.villagerOverhear
                ? RepeatGuard.dedupeHeard(ConversationMemoryStore.get().recentOverheard(v.getUUID(), 12, GroupTalk.OVERHEARD_MAX_AGE_MS),
                        history, vName, Math.max(0, Math.min(4, cfg.groupOverheardLinesInPrompt)))
                : List.of();
        var local = cfg.villagerLocalAwareness ? VillagerScene.snapshot(v, message) : null;
        String user = (local == null ? "" : local.prompt()) + prompt(history, heard, who, message);
        Map<String, String> ctx = new LinkedHashMap<>();
        ctx.put("profession", prof.profession());
        ctx.put("personality", prof.personality());
        ctx.put("mood", prof.mood());
        ctx.put("speaker_owner", who);
        ctx.put("speaker_kind", "player");
        ctx.put("persona", prof.describe());
        ctx.put("reply_max_words", String.valueOf(maxWords(cfg)));
        if (!heard.isEmpty()) ctx.put("overheard", GroupTalk.cut(String.join(" | ", heard.subList(Math.max(0, heard.size() - 2), heard.size())), 200));
        if (local != null) local.context(ctx);
        VillagerRequest req = new VillagerRequest(v.getUUID().toString(), vName, who, system, user, message, ctx, acts, false);
        askVillager(p.getServer(), v.getUUID(), p.getUUID(), vName, who, message, prof, acts, req, recentReplies, 0, key, token, GroupTalk.playerInputToken(p.getUUID()));
    }

    /** Sends one player-villager turn through the LLM queue; {@code attempt} 1 is the repeat-guard retry. */
    private static void askVillager(MinecraftServer srv, UUID vid, UUID pid, String vName, String who, String message, VillagerProfile prof,
                                    List<String> acts, VillagerRequest req, List<String> recentReplies, int attempt,
                                    TurnKey key, long token, long inputToken) {
        var backend = CompanionBrain.active();
        LlmQueue.get().submit(() -> PLAYER_TURNS.current(key, token) && GroupTalk.samePlayerInput(pid, inputToken)
                ? backend.villagerTurn(req)
                : java.util.concurrent.CompletableFuture.completedFuture(null))
                .whenComplete((reply, err) -> srv.execute(() -> {
                    if (!PLAYER_TURNS.current(key, token)) return;
                    if (!GroupTalk.samePlayerInput(pid, inputToken)) {
                        PLAYER_TURNS.finish(key, token);
                        return;
                    }
                    VillagerEntityMCA vill = findVillager(srv, vid);
                    if (vill == null) { PLAYER_TURNS.finish(key, token); return; }
                    var pl = srv.getPlayerList().getPlayer(pid);
                    if (pl == null || pl.level() != vill.level()) {
                        PLAYER_TURNS.finish(key, token);
                        return;
                    }
                    String line = reply == null || reply.say() == null ? "" : reply.say();
                    boolean hasActions = reply != null && !reply.actions().isEmpty();
                    if (err != null || (line.isBlank() && !hasActions)) {
                        if (err != null) dev.yucktheslime.tradeofimmersion.util.QuietLog.warn("villager-line", "Villager line failed: {}", err.toString());
                        PLAYER_TURNS.finish(key, token);
                        if (pl != null) dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(pl, vName + " didn't answer (AI unavailable).");
                        return;
                    }
                    String clean = line.replaceAll("^\"|\"$", "").trim();
                    String repeated = RepeatGuard.matchingRecent(clean, recentReplies);
                    String lastReply = recentReplies.isEmpty() ? null : recentReplies.get(0);
                    // Keep the existing single retry only for immediate repetition; older echoes are suppressed
                    // without another provider call. Intentional brief replies ("yes", "no") remain usable.
                    boolean immediate = repeated != null && RepeatGuard.similar(clean, lastReply);
                    RepeatGuard.Verdict verdict = repeated == null ? RepeatGuard.Verdict.SPEAK
                            : RepeatGuard.verdict(clean, repeated, attempt,
                                backend instanceof dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend k && k.has("repeat_guard"), immediate);
                    if (verdict == RepeatGuard.Verdict.RETRY && !hasActions) {
                        if (AiBudget.isActive(vill) && CompanionBrain.trySlot()) {
                            TradeOfImmersion.LOGGER.info("Villager {} repeated its last reply to {}; asking once more", vName, who);
                            String nudge = RepeatGuard.nudge(lastReply);
                            VillagerRequest again = new VillagerRequest(req.villagerId(), req.villagerName(), req.companionName(), req.system(),
                                    req.user() + "\n\n" + nudge, req.line() + "\n\n" + nudge, req.context(), req.actions(), req.mayStaySilent());
                            askVillager(srv, vid, pid, vName, who, message, prof, acts, again, recentReplies, attempt + 1, key, token, inputToken);
                            return;
                        }
                        verdict = RepeatGuard.Verdict.DROP;
                    }
                    PLAYER_TURNS.finish(key, token);
                    if (verdict != RepeatGuard.Verdict.SPEAK && !clean.isEmpty()) {
                        TradeOfImmersion.LOGGER.info("Villager {} repeated its last reply to {} again; the line was dropped", vName, who);
                        if (pl != null && !hasActions) dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(pl, vName
                                + " only repeated what they said before (line dropped). Try saying it another way.");
                        clean = "";
                    }
                    if (!clean.isEmpty()) {
                        dev.yucktheslime.tradeofimmersion.voice.VoiceSync.spoke(vill, dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend.villagerId(vid.toString()),
                                clean, "", prof.gender().isEmpty() ? "neutral" : prof.gender());

                        McaVillagerUtil.say(vill, clean);
                        spokeEvent(vid, vName + " (villager) told " + who + ": " + clean);
                        ConversationMemoryStore.get().append(vid, vName, who, ConversationMemoryStore.Speaker.VILLAGER, clean, vill.level().getGameTime());
                    }
                    if (hasActions || (reply != null && reply.trace() != null)) runActions(vill, pl, vName, who, reply, acts);
                    if (!clean.isEmpty()) {
                        // bystanders hear the answer, and one of them may join in (group conversations)
                        GroupTalk.overhear(vill, vName + " said to " + who + ": " + clean, java.util.Set.of(vid));
                        if (pl != null) GroupTalk.afterReply(pl, vill, vName, message, clean);
                    }
                }));
    }

    /** The active backend already retries a repeated reply once on its side (Kagrenac server 0.3.9-toi+). */
    static boolean serverRetries() {
        return CompanionBrain.active() instanceof dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend k && k.has("repeat_guard");
    }

    /**
     * Runs the villager actions of a reply through MCA ({@link McaVillagerActions}) for the player it answered, notes
     * what happened in the villager's log, tells the player about refusals and reports outcomes to Kagrenac.
     */
    static void runActions(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer player, String vName, String who,
                           dev.yucktheslime.tradeofimmersion.ai.AiReply reply, List<String> allowed) {
        McaActions.Plan plan = McaActions.plan(reply.actions(), allowed, ToiConfig.get().villagerMaxActionsPerReply);
        List<dev.yucktheslime.tradeofimmersion.action.ActionExecutor.Result> results = player == null
                ? List.of() : McaVillagerActions.run(v, player, plan);
        reportVillagerResults(reply, plan, results, player == null);
        if (results.isEmpty()) return;
        String note = McaVillagerActions.logNote(results.subList(Math.min(plan.rejected().size(), results.size()), results.size()));
        if (!note.isEmpty()) {
            ConversationMemoryStore.get().append(v.getUUID(), vName, who, ConversationMemoryStore.Speaker.VILLAGER, note, v.level().getGameTime());
            dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.event("action_result", null, vName + " (villager) " + note,
                    Map.of("speaker_id", dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend.villagerId(v.getUUID().toString())));
        }
        for (int i = plan.rejected().size(); i < results.size(); i++) {
            var r = results.get(i);
            if (!r.ok()) dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(player, vName + ": " + r.text());
        }
        TradeOfImmersion.LOGGER.debug("Villager {} actions: {}", vName, results);
    }

    /** result.php for a villager turn: each returned protocol action as handled, rejected or failed. */
    private static void reportVillagerResults(dev.yucktheslime.tradeofimmersion.ai.AiReply reply, McaActions.Plan plan,
                                              List<dev.yucktheslime.tradeofimmersion.action.ActionExecutor.Result> results, boolean playerGone) {
        if (reply.trace() == null) return;
        var k = dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.kagrenac();
        if (k == null) return;
        Map<String, String[]> outcomes = new LinkedHashMap<>();
        for (McaActions.Rejected r : plan.rejected()) {
            if (!r.proto().isEmpty()) outcomes.putIfAbsent(r.proto(), new String[]{"rejected", r.reason()});
        }
        for (int j = 0; j < plan.actions().size(); j++) {
            McaActions.Planned p = plan.actions().get(j);
            if (p.proto().isEmpty()) continue;
            int idx = plan.rejected().size() + j;
            if (playerGone || idx >= results.size()) {
                outcomes.putIfAbsent(p.proto(), new String[]{"failed", "the player left"});
                continue;
            }
            var r = results.get(idx);
            outcomes.putIfAbsent(p.proto(), new String[]{r.ok() ? "handled" : "failed", r.text()});
        }
        k.reportResults(reply.trace(), outcomes);
    }

    /** The companion answered a villager line out loud: pass it on unless it is continuing with an explicit talk action. */
    public static void companionReplied(CompanionEntity c, String said, boolean continuingWithAction) {
        if (c.talkingVillager == null || continuingWithAction || c.getServer() == null) return;
        if (c.villagerExchanges >= ToiConfig.get().maxVillagerExchanges) return;
        VillagerEntityMCA v = findVillager(c.getServer(), c.talkingVillager);
        if (v == null || v.distanceToSqr(c) > 8 * 8) return;
        companionSpeaks(c, v, said, false);
    }

    static VillagerEntityMCA findVillager(MinecraftServer srv, UUID id) {
        for (ServerLevel l : srv.getAllLevels()) {
            Entity e = l.getEntity(id);
            if (e instanceof VillagerEntityMCA v) return v;
        }
        return null;
    }
}
