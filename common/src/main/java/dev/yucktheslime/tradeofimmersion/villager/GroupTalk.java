package dev.yucktheslime.tradeofimmersion.villager;

import dev.yucktheslime.tradeofimmersion.ai.CompanionBrain;
import dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend;
import dev.yucktheslime.tradeofimmersion.ai.RepeatGuard;
import dev.yucktheslime.tradeofimmersion.ai.VillagerRequest;
import dev.yucktheslime.tradeofimmersion.budget.AiBudget;
import dev.yucktheslime.tradeofimmersion.budget.LlmQueue;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.entity.CompanionEntity;
import dev.yucktheslime.tradeofimmersion.memory.ConversationMemoryStore;
import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import dev.yucktheslime.tradeofimmersion.util.McaVillagerUtil;
import dev.yucktheslime.tradeofimmersion.util.QuietLog;
import dev.yucktheslime.tradeofimmersion.util.VillagerProfile;
import dev.yucktheslime.tradeofimmersion.voice.VoiceSync;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Group conversations (0.6.3). MCA villagers near a conversation overhear it (kept in their conversation log), and
 * after an NPC answers a player, {@link GroupJoinPolicy} may pick a bystander to join in with one line. A villager
 * joiner speaks through the same villager AI as {@link VillagerTalk} (MCA profile, conversation memory, MCA's
 * villager chat so MCA's TTS speaks it, TOI voice when that is on); a companion joiner gets a normal AI turn.
 *
 * <p>Who is addressed is still decided by {@code ChatRouter} alone; this only adds bystander lines after a reply,
 * and a joiner's line never triggers another join.
 */
public final class GroupTalk {
    /** At most this many villagers record one overheard line (nearest first). */
    static final int MAX_OVERHEARERS = 12;
    /** Overheard lines older than this are not given to a joiner. */
    static final long OVERHEARD_MAX_AGE_MS = 5 * 60_000L;

    private static final GroupJoinPolicy POLICY = new GroupJoinPolicy();
    private static final dev.yucktheslime.tradeofimmersion.ai.TurnFence<UUID> PLAYER_INPUT =
            new dev.yucktheslime.tradeofimmersion.ai.TurnFence<>();
    public static void newPlayerInput(UUID player) { PLAYER_INPUT.begin(player); VillageInitiative.notePlayerInput(player); }
    public static long playerInputToken(UUID player) { return PLAYER_INPUT.token(player); }
    public static boolean samePlayerInput(UUID player, long token) { return PLAYER_INPUT.token(player) == token; }

    private static final Set<UUID> THINKING = ConcurrentHashMap.newKeySet();

    private GroupTalk() {
    }

    public static void clear() {
        POLICY.clear();
        PLAYER_INPUT.clear();
        VillageInitiative.clear();
        THINKING.clear();
    }

    static GroupJoinPolicy.Settings settings(ToiConfig cfg) {
        return new GroupJoinPolicy.Settings(cfg.enabled && cfg.groupConversations, Math.max(0, Math.min(3, cfg.groupJoinMaxPerLine)),
                cfg.groupJoinChance, Math.max(1.0, Math.min(cfg.groupJoinRadius, Math.max(1.0, cfg.chatHearingRadius))),
                (long) (Math.max(0, cfg.groupJoinNpcCooldownSeconds) * 1000), (long) (Math.max(0, cfg.groupJoinGapSeconds) * 1000));
    }

    // ------------------------------------------------------------------ overhearing

    /**
     * MCA villagers within hearing range of {@code at} remember {@code text} ("Steve said to Mara: ..."), except the
     * ids in {@code exclude} (the speaker and whoever it was said to, who keep it in their own conversation).
     */
    public static void overhear(Entity at, String text, Collection<UUID> exclude) {
        ToiConfig cfg = ToiConfig.get();
        if (!cfg.enabled || !cfg.villagerOverhear || at == null || text == null || text.isBlank()) return;
        if (!(at.level() instanceof ServerLevel)) return;
        long gameTime = at.level().getGameTime();
        int n = 0;
        for (VillagerEntityMCA v : McaVillagerUtil.villagersNear(at, Math.max(1.0, cfg.chatHearingRadius))) {
            if (n >= MAX_OVERHEARERS) break;
            if (exclude != null && exclude.contains(v.getUUID())) continue;
            try {
                if (v.isSleeping()) continue;
            } catch (Throwable ignored) {
            }
            ConversationMemoryStore.get().overheard(v.getUUID(), McaVillagerUtil.name(v), cut(text, 300), gameTime);
            n++;
        }
    }

    /** Companions near {@code at} (not in {@code exclude}) remember a line they heard, like overheard player chat. */
    static void companionsHear(Entity at, String text, Collection<UUID> exclude) {
        double r = Math.max(1.0, ToiConfig.get().chatHearingRadius);
        for (CompanionEntity c : at.level().getEntitiesOfClass(CompanionEntity.class, at.getBoundingBox().inflate(r),
                c -> c.isAlive() && c.distanceTo(at) <= r)) {
            if (exclude != null && exclude.contains(c.getUUID())) continue;
            NpcMemoryStore.get().event(c.getUUID(), "heard", cut(text, 300));
        }
    }

    // ------------------------------------------------------------------ joining

    /**
     * {@code target} (an MCA villager or a companion) just answered {@code player}: bystanders who heard it may join.
     * Server thread.
     */
    public static void afterReply(ServerPlayer player, Entity target, String targetName, String playerLine, String reply) {
        ToiConfig cfg = ToiConfig.get();
        GroupJoinPolicy.Settings s = settings(cfg);
        if (!s.enabled() || s.maxPerLine() <= 0 || player == null || target == null || player.getServer() == null) return;
        if (!(player.level() instanceof ServerLevel) || target.level() != player.level()) return;
        double hear = Math.max(1.0, cfg.chatHearingRadius);
        String said = (playerLine == null ? "" : playerLine) + " " + (reply == null ? "" : reply);

        List<GroupJoinPolicy.Bystander> list = new ArrayList<>();
        Map<UUID, Entity> byId = new LinkedHashMap<>();
        for (VillagerEntityMCA v : McaVillagerUtil.villagersNear(player, hear)) {
            if (v == target) continue;
            boolean asleep;
            try {
                asleep = v.isSleeping();
            } catch (Throwable t) {
                asleep = false;
            }
            List<String> aliases = new ArrayList<>();
            try {
                String nick = v.getNickname(player.getUUID());
                if (nick != null && !nick.isBlank()) aliases.add(nick);
            } catch (Throwable ignored) {
            }
            String name = McaVillagerUtil.name(v);
            list.add(new GroupJoinPolicy.Bystander(v.getUUID(), name, Math.min(v.distanceTo(player), v.distanceTo(target)),
                    !asleep && McaVillagerUtil.canTalk(v), AiBudget.isActive(v), THINKING.contains(v.getUUID()),
                    GroupJoinPolicy.mentions(said, name, aliases)));
            byId.put(v.getUUID(), v);
        }
        if (cfg.groupJoinCompanions) {
            for (CompanionEntity c : player.level().getEntitiesOfClass(CompanionEntity.class, player.getBoundingBox().inflate(hear),
                    c -> c.isAlive() && c != target && c.distanceTo(player) <= hear && c.isOwner(player))) {
                list.add(new GroupJoinPolicy.Bystander(c.getUUID(), c.name(), Math.min(c.distanceTo(player), c.distanceTo(target)),
                        true, AiBudget.isActive(c), CompanionBrain.busy(c.getUUID()), GroupJoinPolicy.mentions(said, c.name(), List.of())));
                byId.put(c.getUUID(), c);
            }
        }
        if (list.isEmpty()) return;
        long now = System.currentTimeMillis();
        List<GroupJoinPolicy.Bystander> picks = POLICY.pick(player.getUUID(), Set.of(player.getUUID(), target.getUUID()), list, s, now,
                LlmQueue.get().queued() > 0, () -> ThreadLocalRandom.current().nextDouble());
        if (picks.isEmpty()) return;
        List<String> present = presentNames(player, target, targetName, byId.values());
        for (GroupJoinPolicy.Bystander b : picks) {
            Entity e = byId.get(b.id());
            if (e == null) continue;
            if (!CompanionBrain.trySlot()) break; // the global per-minute AI cap
            POLICY.markJoined(player.getUUID(), b.id(), now);
            AiBudget.noteInteraction(b.id());
            if (e instanceof VillagerEntityMCA v) villagerJoins(player, v, targetName, playerLine, reply, present);
            else if (e instanceof CompanionEntity c) companionJoins(player, c, targetName, playerLine, reply, present);
        }
    }

    private static List<String> presentNames(ServerPlayer player, Entity target, String targetName, Collection<Entity> bystanders) {
        List<String> out = new ArrayList<>();
        out.add(player.getGameProfile().getName() + " (player)");
        out.add(targetName + (target instanceof CompanionEntity ? " (traveller)" : " (villager)"));
        int n = 0;
        for (Entity e : bystanders) {
            if (n++ >= 6) break;
            if (e instanceof VillagerEntityMCA v) out.add(McaVillagerUtil.name(v) + " (villager)");
            else if (e instanceof CompanionEntity c) out.add(c.name() + " (traveller)");
        }
        return out;
    }

    private static void villagerJoins(ServerPlayer player, VillagerEntityMCA v, String targetName, String playerLine, String reply,
                                      List<String> presentAll) {
        ToiConfig cfg = ToiConfig.get();
        String vName = McaVillagerUtil.name(v);
        String who = player.getGameProfile().getName();
        List<String> present = new ArrayList<>();
        for (String p : presentAll) if (!p.startsWith(vName + " (")) present.add(p);
        VillagerProfile prof = McaVillagerUtil.profile(v, player);
        List<String> history = ConversationMemoryStore.get().recentLines(v.getUUID(), who, Math.max(0, Math.min(4, cfg.historyLinesInPrompt)));
        // overheard lines: not the ones in "Just now", not its own, not what its history already has; capped
        List<String> heard = new ArrayList<>(ConversationMemoryStore.get().recentOverheard(v.getUUID(), 12, OVERHEARD_MAX_AGE_MS));
        String pl0 = playerLine == null ? "" : cut(playerLine, 300), re0 = reply == null ? "" : cut(reply, 300);
        heard.removeIf(h -> h.endsWith(": " + pl0) || h.endsWith(": " + re0)); // those are in "Just now"
        heard = RepeatGuard.dedupeHeard(heard, history, vName, Math.max(1, Math.min(6, cfg.groupOverheardLinesInPrompt)));
        List<String> recentOwn = ConversationMemoryStore.get().recentSpokenLines(v.getUUID(), who, ConversationMemoryStore.Speaker.VILLAGER, RepeatGuard.RECENT_REPLY_LIMIT);
        String exchange = who + " said to " + targetName + ": \"" + cut(playerLine, 240) + "\"\n" + targetName + " answered: \"" + cut(reply, 240) + "\"";
        String system = "You are " + vName + ", a villager in a Minecraft village (MCA). " + prof.describe()
                + "\nYou are standing nearby while " + who + " talks with " + targetName + ". Also here: " + String.join(", ", present) + ". "
                + "You may join the conversation with one short line in character (at most " + cfg.villagerReplyMaxWords + " words, plain spoken text "
                + "on one line), to whoever it fits, if you have something worth adding: an opinion, a joke, a correction, gossip. "
                + "If not, reply exactly (silent). Let your personality, mood and how much you like " + who + " show. Never mention being an AI.";
        String user = (history.isEmpty() ? "" : "Your own earlier talks with " + who + ":\n" + String.join("\n", history) + "\n\n")
                + (heard.isEmpty() ? "" : "What you overheard recently:\n" + String.join("\n", heard) + "\n\n")
                + "Just now:\n" + exchange + "\n\nYour line, or (silent):";
        String line = "(You are nearby and overhear " + who + " talking with " + targetName + ". " + exchange.replace('\n', ' ')
                + " Also here: " + String.join(", ", present) + ". You may join in with one short line, or reply only (silent) to stay out of it.)";
        Map<String, String> ctx = new LinkedHashMap<>();
        ctx.put("profession", prof.profession());
        ctx.put("personality", prof.personality());
        ctx.put("mood", prof.mood());
        ctx.put("speaker_owner", who);
        ctx.put("speaker_kind", "group");
        ctx.put("conversation_with", targetName);
        ctx.put("reply_max_words", String.valueOf(VillagerTalk.maxWords(cfg)));
        ctx.put("present", String.join(", ", present));
        if (!heard.isEmpty()) ctx.put("overheard", cut(String.join(" | ", heard.subList(Math.max(0, heard.size() - 2), heard.size())), 200));
        var integration = dev.yucktheslime.tradeofimmersion.integration.IntegrationContext.forNpc(v.getUUID(), playerLine);
        integration.context(ctx);
        user = integration.prompt() + user;
        MinecraftServer srv = player.getServer();
        UUID vid = v.getUUID(), pid = player.getUUID();
        long inputToken = playerInputToken(pid);
        THINKING.add(vid);
        VillagerRequest req = new VillagerRequest(vid.toString(), vName, who, system, user, line, ctx, List.of(), true);
        LlmQueue.get().submit(() -> samePlayerInput(pid, inputToken)
                ? CompanionBrain.active().villagerTurn(req)
                : java.util.concurrent.CompletableFuture.completedFuture(null))
                .whenComplete((r, err) -> srv.execute(() -> {
                    THINKING.remove(vid);
                    if (!samePlayerInput(pid, inputToken)) return;
                    VillagerEntityMCA vill = VillagerTalk.findVillager(srv, vid);
                    if (vill == null || !vill.isAlive()) return;
                    if (err != null) {
                        QuietLog.warn("villager-join", "Group join line failed: {}", err.toString());
                        return;
                    }
                    String said = r == null || r.say() == null ? "" : r.say().replaceAll("^\"|\"$", "").trim();
                    if (GroupJoinPolicy.isSilent(said)) return;
                    // a joiner that only echoes its own last line or the answer it reacts to stays quiet (0.6.4)
                    if (RepeatGuard.matchingRecent(said, recentOwn) != null || RepeatGuard.similar(said, reply)) {
                        QuietLog.warn("villager-join-repeat", "Group join line from {} repeated an earlier line; skipped", vName);
                        return;
                    }
                    ServerPlayer pl = srv.getPlayerList().getPlayer(pid);
                    if (pl != null) McaVillagerUtil.lookAt(vill, pl);
                    VoiceSync.spoke(vill, KagrenacBackend.villagerId(vid.toString()), said, "", prof.gender().isEmpty() ? "neutral" : prof.gender());
                    McaVillagerUtil.say(vill, said);
                    VillagerTalk.spokeEvent(vid, vName + " (villager) joined " + who + "'s talk with " + targetName + ": " + said);
                    ConversationMemoryStore.get().append(vid, vName, who, ConversationMemoryStore.Speaker.VILLAGER, said, vill.level().getGameTime());
                    overhear(vill, vName + " said: " + said, Set.of(vid));
                    companionsHear(vill, vName + " said: " + said, Set.of());
                }));
    }

    private static void companionJoins(ServerPlayer player, CompanionEntity c, String targetName, String playerLine, String reply,
                                       List<String> presentAll) {
        String who = player.getGameProfile().getName();
        List<String> present = new ArrayList<>();
        for (String p : presentAll) if (!p.startsWith(c.name() + " (")) present.add(p);
        String text = "You overhear " + who + " talking with " + targetName + ". " + who + ": \"" + cut(playerLine, 240) + "\" "
                + targetName + ": \"" + cut(reply, 240) + "\" Also here: " + String.join(", ", present) + ". "
                + "You may join in with one short line in \"say\", or stay out of it with an empty \"say\" and no actions.";
        CompanionBrain.onOverheard(c, text);
    }

    static String cut(String s, int n) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > n ? t.substring(0, n) + "..." : t;
    }
}
