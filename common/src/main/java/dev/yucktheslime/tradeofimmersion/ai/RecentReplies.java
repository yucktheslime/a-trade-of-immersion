package dev.yucktheslime.tradeofimmersion.ai;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small in-memory speech window for companions which lack recipient-typed saved dialogue. */
public final class RecentReplies<K> {
    private static final int MAX_PARTNERS = 16;
    private final Map<K, ArrayDeque<String>> byPartner = new LinkedHashMap<>(16, .75f, true);

    public synchronized void add(K partner, String reply) {
        if (partner == null || reply == null || reply.isBlank()) return;
        ArrayDeque<String> lines = byPartner.computeIfAbsent(partner, k -> new ArrayDeque<>());
        lines.addFirst(reply);
        while (lines.size() > RepeatGuard.RECENT_REPLY_LIMIT) lines.removeLast();
        while (byPartner.size() > MAX_PARTNERS) byPartner.remove(byPartner.keySet().iterator().next());
    }

    public synchronized List<String> lines(K partner) {
        ArrayDeque<String> lines = byPartner.get(partner);
        return lines == null ? List.of() : List.copyOf(lines);
    }
}
