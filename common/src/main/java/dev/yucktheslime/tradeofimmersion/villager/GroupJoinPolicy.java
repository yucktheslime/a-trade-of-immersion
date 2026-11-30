package dev.yucktheslime.tradeofimmersion.villager;

import dev.yucktheslime.tradeofimmersion.chatfilter.NameMatcher;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.DoubleSupplier;

/**
 * Who, if anyone, joins a conversation they overheard (0.6.3 group conversations). Pure logic, no Minecraft types,
 * so it is unit-tested. The live wiring is {@link GroupTalk}.
 *
 * <p>After an NPC answers a player, bystanders who can hear it may add one line. Joining is bounded: a chance roll
 * per line (skipped for a bystander the line mentions by name), at most {@code maxPerLine} joiners, a gap per
 * conversation (the player) after anyone joined, a cooldown per NPC, a hearing radius, and only NPCs that can talk,
 * are AI-active, are not already thinking, and while the LLM queue has no backlog. The joiner may still stay silent.
 */
public final class GroupJoinPolicy {
    /**
     * @param enabled      group conversations on
     * @param maxPerLine   max joiners after one line (0 = none)
     * @param chance       chance (0..1) that anyone joins after a line nobody nearby was named in
     * @param radius       blocks from the speaker or the addressed NPC within which a bystander can join
     * @param npcCooldownMs the same NPC does not join again for this long
     * @param gapMs        after anyone joined this conversation, nobody else joins it for this long
     */
    public record Settings(boolean enabled, int maxPerLine, double chance, double radius, long npcCooldownMs, long gapMs) {
    }

    /**
     * A bystander that might join.
     *
     * @param distance  blocks to the nearer of the speaker and the addressed NPC
     * @param canTalk   old enough, not hostile, not asleep, not speech impaired
     * @param active    inside the AI budget right now
     * @param busy      already thinking about a line
     * @param mentioned the line or reply names this bystander
     */
    public record Bystander(UUID id, String name, double distance, boolean canTalk, boolean active, boolean busy, boolean mentioned) {
    }

    private final Map<UUID, Long> lastJoinByNpc = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastJoinByConversation = new ConcurrentHashMap<>();

    /**
     * The bystanders that should get a join turn after this line, best first. Does not record anything; call
     * {@link #markJoined} for the ones actually started.
     *
     * @param conversation the conversation's key (the player who is talking)
     * @param exclude      ids that are not bystanders (the speaker, the addressed NPC)
     * @param queueBusy    the LLM queue already has waiting work
     * @param random       uniform 0..1
     */
    public List<Bystander> pick(UUID conversation, Collection<UUID> exclude, List<Bystander> nearby, Settings s,
                                long nowMillis, boolean queueBusy, DoubleSupplier random) {
        List<Bystander> out = new ArrayList<>();
        if (s == null || !s.enabled() || s.maxPerLine() <= 0 || nearby == null || nearby.isEmpty() || queueBusy) return out;
        if (conversation != null && s.gapMs() > 0) {
            Long t = lastJoinByConversation.get(conversation);
            if (t != null && nowMillis - t < s.gapMs()) return out;
        }
        List<Bystander> eligible = new ArrayList<>();
        for (Bystander b : nearby) {
            if (b == null || b.id() == null) continue;
            if (exclude != null && exclude.contains(b.id())) continue;
            if (!b.canTalk() || !b.active() || b.busy()) continue;
            if (b.distance() > s.radius()) continue;
            if (onCooldown(b.id(), nowMillis, s.npcCooldownMs())) continue;
            if (eligible.stream().anyMatch(x -> x.id().equals(b.id()))) continue;
            eligible.add(b);
        }
        if (eligible.isEmpty()) return out;
        int cap = Math.min(s.maxPerLine(), 3);
        // named bystanders first, nearest first: being spoken about is a reason to answer
        eligible.sort(Comparator.comparingDouble(Bystander::distance));
        for (Bystander b : eligible) {
            if (out.size() >= cap) break;
            if (b.mentioned()) out.add(b);
        }
        List<Bystander> rest = new ArrayList<>();
        for (Bystander b : eligible) if (!b.mentioned()) rest.add(b);
        double chance = clamp01(s.chance());
        // each further unnamed joiner needs its own roll, so a second voice is rarer than the first
        while (out.size() < cap && !rest.isEmpty()) {
            if (random.getAsDouble() >= chance) break;
            Bystander b = weighted(rest, random.getAsDouble());
            out.add(b);
            rest.remove(b);
        }
        return out;
    }

    /** Closer bystanders are likelier: weight 1 / (1 + distance). {@code r} is uniform 0..1. */
    static Bystander weighted(List<Bystander> list, double r) {
        double total = 0;
        for (Bystander b : list) total += 1.0 / (1.0 + Math.max(0, b.distance()));
        double x = clamp01(r) * total;
        for (Bystander b : list) {
            x -= 1.0 / (1.0 + Math.max(0, b.distance()));
            if (x <= 0) return b;
        }
        return list.get(list.size() - 1);
    }

    public boolean onCooldown(UUID npc, long nowMillis, long cooldownMs) {
        if (npc == null || cooldownMs <= 0) return false;
        Long t = lastJoinByNpc.get(npc);
        return t != null && nowMillis - t < cooldownMs;
    }

    public void markJoined(UUID conversation, UUID npc, long nowMillis) {
        if (npc != null) lastJoinByNpc.put(npc, nowMillis);
        if (conversation != null) lastJoinByConversation.put(conversation, nowMillis);
        if (lastJoinByNpc.size() > 2000) evict(nowMillis, 3_600_000L);
    }

    public void evict(long nowMillis, long maxAgeMs) {
        lastJoinByNpc.entrySet().removeIf(e -> nowMillis - e.getValue() > maxAgeMs);
        lastJoinByConversation.entrySet().removeIf(e -> nowMillis - e.getValue() > maxAgeMs);
    }

    public void clear() {
        lastJoinByNpc.clear();
        lastJoinByConversation.clear();
    }

    /** Whether {@code text} names this NPC (full name, first name or an alias, as whole words). */
    public static boolean mentions(String text, String name, List<String> aliases) {
        if (text == null || name == null || name.isBlank()) return false;
        return NameMatcher.mentions(text, name, aliases == null ? List.of() : aliases);
    }

    /** A joiner's reply that means "I stay out of it": empty, "(silent)", "...", "*says nothing*" and the like. */
    public static boolean isSilent(String line) {
        if (line == null) return true;
        String t = line.trim().toLowerCase(Locale.ROOT);
        t = t.replaceAll("^[\"'`]+|[\"'`]+$", "").trim();
        if (t.isEmpty()) return true;
        String bare = t.replaceAll("[\\s.…!?*()\\[\\]_~-]+", "");
        if (bare.isEmpty()) return true;
        if (bare.equals("silent") || bare.equals("silence") || bare.equals("staysilent") || bare.equals("nothing")
                || bare.equals("noreply") || bare.equals("none") || bare.equals("pass") || bare.equals("null")) return true;
        // a whole line that is only a stage direction about keeping quiet
        boolean stage = t.matches("^[*(\\[].*[*)\\]]$");
        return stage && (t.contains("silent") || t.contains("says nothing") || t.contains("stays quiet") || t.contains("keeps quiet")
                || t.contains("remains quiet") || t.contains("listens"));
    }

    private static double clamp01(double d) {
        return Double.isNaN(d) ? 0 : Math.max(0, Math.min(1, d));
    }
}
