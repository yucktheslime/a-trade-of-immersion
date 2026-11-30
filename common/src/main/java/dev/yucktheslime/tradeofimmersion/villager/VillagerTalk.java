package dev.yucktheslime.tradeofimmersion.villager;

import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.budget.AiBudget;
import dev.yucktheslime.tradeofimmersion.budget.LlmQueue;
import dev.yucktheslime.tradeofimmersion.ai.CompanionBrain;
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
    private VillagerTalk() {
    }

    public static void companionSpeaks(CompanionEntity c, VillagerEntityMCA v, String message, boolean initial) {
        if (c.getServer() == null || message == null || message.isBlank()) return;
        if (initial && !v.getUUID().equals(c.talkingVillager)) c.villagerExchanges = 0;
        c.talkingVillager = v.getUUID();
        String vName = McaVillagerUtil.name(v);
        if (initial) c.say("(to " + vName + ") " + message);
        McaVillagerUtil.lookAt(v, c);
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
        ToiConfig cfg = ToiConfig.get();
        VillagerProfile prof = McaVillagerUtil.profile(v, c.getOwner());
        String system = "You are " + vName + ", a villager in a Minecraft village (MCA). " + prof.describe()
                + "\nA traveller named " + c.name() + " (who travels with " + c.getOwnerName() + ") is talking to you. "
                + "Answer in character, in at most " + cfg.villagerReplyMaxWords + " words, as plain spoken text on one line. "
                + "Let your personality, mood and how much you like " + c.getOwnerName() + " show. Never mention being an AI.";
        List<String> history = ConversationMemoryStore.get().recentLines(v.getUUID(), c.name(), cfg.historyLinesInPrompt);
        String user = "Earlier conversation:\n" + String.join("\n", history) + "\n\n" + c.name() + " says: " + message + "\nYour reply:";
        Map<String, String> ctx = new LinkedHashMap<>();
        ctx.put("profession", prof.profession());
        ctx.put("personality", prof.personality());
        ctx.put("mood", prof.mood());
        ctx.put("speaker_owner", c.getOwnerName());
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
                    dev.yucktheslime.tradeofimmersion.voice.VoiceSync.spoke(vill, dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend.villagerId(vid.toString()),
                            clean, "", prof.gender().isEmpty() ? "neutral" : prof.gender());

                    McaVillagerUtil.say(vill, clean);
                    dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.event("villager_spoke", null,
                            vName + " (villager) told " + (comp == null ? "a traveller" : comp.name()) + ": " + clean);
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

    /**
     * A player talks to an MCA villager from the dialogue box (typed or push-to-talk): the villager answers through
     * the same AI backend with its MCA profile and the saved conversation, out loud (MCA's villager message, so it
     * also shows in the box) and with its voice when voice is on.
     */
    public static void playerSpeaks(net.minecraft.server.level.ServerPlayer p, VillagerEntityMCA v, String message) {
        if (message == null || message.isBlank()) return;
        String vName = McaVillagerUtil.name(v);
        String who = p.getGameProfile().getName();
        McaVillagerUtil.lookAt(v, p);
        ConversationMemoryStore.get().append(v.getUUID(), vName, who, ConversationMemoryStore.Speaker.COMPANION, message, v.level().getGameTime());
        if (!McaVillagerUtil.canTalk(v)) {
            dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(p, vName + " can't talk right now.");
            return;
        }
        AiBudget.noteInteraction(v.getUUID());
        if (!AiBudget.isActive(v)) {
            dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(p, vName + " didn't answer (too many NPCs thinking nearby, try again in a moment).");
            return;
        }
        if (!CompanionBrain.trySlot()) {
            dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(p, vName + " didn't answer (AI rate limit, try again in a moment).");
            return;
        }
        ToiConfig cfg = ToiConfig.get();
        VillagerProfile prof = McaVillagerUtil.profile(v, p);
        List<String> acts = cfg.villagerActions ? McaActions.allowed(cfg.villagerAllowedActions) : List.of();
        String system = "You are " + vName + ", a villager in a Minecraft village (MCA). " + prof.describe()
                + "\nA player named " + who + " is talking to you. "
                + "Answer in character, in at most " + cfg.villagerReplyMaxWords + " words, as plain spoken text on one line. "
                + "Let your personality, mood and how much you like " + who + " show. Never mention being an AI.";
        List<String> history = ConversationMemoryStore.get().recentLines(v.getUUID(), who, cfg.historyLinesInPrompt);
        List<String> heard = cfg.villagerOverhear
                ? ConversationMemoryStore.get().recentOverheard(v.getUUID(), Math.max(0, Math.min(4, cfg.groupOverheardLinesInPrompt)), GroupTalk.OVERHEARD_MAX_AGE_MS)
                : List.of();
        String user = "Earlier conversation:\n" + String.join("\n", history) + "\n\n"
                + (heard.isEmpty() ? "" : "Overheard nearby a moment ago:\n" + String.join("\n", heard) + "\n\n")
                + who + " says: " + message + "\nYour reply:";
        Map<String, String> ctx = new LinkedHashMap<>();
        ctx.put("profession", prof.profession());
        ctx.put("personality", prof.personality());
        ctx.put("mood", prof.mood());
        ctx.put("speaker_owner", who);
        ctx.put("speaker_kind", "player");
        if (!heard.isEmpty()) ctx.put("overheard", GroupTalk.cut(String.join(" | ", heard.subList(Math.max(0, heard.size() - 2), heard.size())), 200));
        MinecraftServer srv = p.getServer();
        UUID vid = v.getUUID(), pid = p.getUUID();
        VillagerRequest req = new VillagerRequest(vid.toString(), vName, who, system, user, message, ctx, acts, false);
        LlmQueue.get().submit(() -> CompanionBrain.active().villagerTurn(req))
                .whenComplete((reply, err) -> srv.execute(() -> {
                    VillagerEntityMCA vill = findVillager(srv, vid);
                    if (vill == null) return;
                    var pl = srv.getPlayerList().getPlayer(pid);
                    String line = reply == null || reply.say() == null ? "" : reply.say();
                    boolean hasActions = reply != null && !reply.actions().isEmpty();
                    if (err != null || (line.isBlank() && !hasActions)) {
                        if (err != null) dev.yucktheslime.tradeofimmersion.util.QuietLog.warn("villager-line", "Villager line failed: {}", err.toString());
                        if (pl != null) dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet.info(pl, vName + " didn't answer (AI unavailable).");
                        return;
                    }
                    String clean = line.replaceAll("^\"|\"$", "").trim();
                    if (!clean.isEmpty()) {
                        dev.yucktheslime.tradeofimmersion.voice.VoiceSync.spoke(vill, dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend.villagerId(vid.toString()),
                                clean, "", prof.gender().isEmpty() ? "neutral" : prof.gender());

                        McaVillagerUtil.say(vill, clean);
                        dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.event("villager_spoke", null, vName + " (villager) told " + who + ": " + clean);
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
            dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld.event("action_result", null, vName + " (villager) " + note);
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
