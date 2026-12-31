package dev.yucktheslime.tradeofimmersion.ai;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Keeps NPCs from parroting themselves (0.6.4). Pure helpers, no Minecraft classes, so they are unit tested:
 * <ul>
 *   <li>{@link #similar} says whether a new reply is the same or nearly the same as the NPC's last reply
 *       (the same rules as {@code replies_similar()} in kagrenac-server/lib/repeat_guard.php);</li>
 *   <li>{@link #dedupeHeard} keeps overheard lines out of a prompt when they only repeat its chat history;</li>
 *   <li>{@link #nudge} is the one-time note added to the player's line when a reply is retried.</li>
 * </ul>
 * A retry happens at most once per player line, through the same AI budget and LLM queue as the first call;
 * a reply that still repeats is dropped instead of spoken.
 */
public final class RepeatGuard {
    /** History lines shorter than this (normalized) are too generic to dedupe against ("yes", "hello"). */
    static final int DEDUPE_MIN_CHARS = 12;
    public static final int RECENT_REPLY_LIMIT = 6;

    private RepeatGuard() {
    }

    /** Lowercase letters and digits separated by single spaces: punctuation, quotes and spacing never hide a repeat. */
    public static String normalize(String s) {
        if (s == null) return "";
        String t = Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return t.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /**
     * True when both lines are non-empty and equal after {@link #normalize}, or one contains the other and is at least
     * 80% of its length, or (3+ distinct words each) their word sets overlap by 80% or more.
     */
    public static boolean similar(String a, String b) {
        String x = normalize(a), y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        String shorter = x.length() <= y.length() ? x : y, longer = shorter == x ? y : x;
        if (shorter.length() >= 0.8 * longer.length() && longer.contains(shorter)) return true;
        Set<String> wa = new HashSet<>(Arrays.asList(x.split(" "))), wb = new HashSet<>(Arrays.asList(y.split(" ")));
        if (wa.size() < 3 || wb.size() < 3) return false;
        Set<String> union = new HashSet<>(wa);
        union.addAll(wb);
        int inter = 0;
        for (String w : wa) if (wb.contains(w)) inter++;
        return (double) inter / union.size() >= 0.8;
    }

    /** Newest matching spoken reply; the supplied list is newest first, from the same speaker/partner only. */
    public static String matchingRecent(String reply, List<String> recent) {
        if (recent == null || normalize(reply).length() < DEDUPE_MIN_CHARS) return null;
        int limit = Math.min(RECENT_REPLY_LIMIT, recent.size());
        for (int i = 0; i < limit; i++) {
            if (similar(reply, recent.get(i))) return recent.get(i);
        }
        return null;
    }

    /**
     * Overheard lines for a prompt: drops lines that contain a line already in {@code history} (the NPC's own replies
     * and what was said to it, so nothing shows up twice), drops lines {@code self} said ("Mara said ..."), drops
     * duplicates, and keeps the newest {@code cap}. Both lists are oldest first; so is the result.
     */
    public static List<String> dedupeHeard(List<String> heard, List<String> history, String self, int cap) {
        if (heard == null || heard.isEmpty() || cap <= 0) return List.of();
        List<String> hist = new ArrayList<>();
        if (history != null) {
            for (String h : history) {
                String n = normalize(stripSpeaker(h));
                if (n.length() >= DEDUPE_MIN_CHARS) hist.add(n);
            }
        }
        String selfPrefix = self == null || self.isBlank() ? null : normalize(self) + " ";
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        for (int i = heard.size() - 1; i >= 0 && out.size() < cap; i--) {
            String line = heard.get(i);
            String n = normalize(line);
            if (n.isEmpty() || !seen.add(n)) continue;
            if (selfPrefix != null && (n + " ").startsWith(selfPrefix + "said ")) continue;
            boolean dup = false;
            for (String h : hist) {
                if (n.contains(h)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) out.add(0, line);
        }
        return out;
    }

    /** "Name: text" history lines compare by their text. */
    static String stripSpeaker(String line) {
        if (line == null) return "";
        String l = line.startsWith("(overheard) ") ? line.substring(12) : line;
        int i = l.indexOf(": ");
        return i > 0 && i < 60 ? l.substring(i + 2) : l;
    }

    /** The note added to the player's line for the single retry (never saved in the conversation log). */
    public static String nudge(String lastReply) {
        String q = lastReply == null ? "" : lastReply.replaceAll("[\\x00-\\x1F\\x7F]+", " ").trim();
        if (q.length() > 200) q = q.substring(0, 200);
        return "(Your last reply was: \"" + q + "\". Do not repeat yourself: respond to what was just said, with something new.)";
    }

    /** What to do with a reply that may repeat the NPC's last one. */
    public enum Verdict { SPEAK, RETRY, DROP }

    /**
     * The guard's decision. {@code attempt} is 0 for the first reply, 1 for the retry; {@code serverRetried} means the
     * backend already retried once on its side (Kagrenac with the {@code repeat_guard} capability); {@code canRetry}
     * means the AI budget and the per-minute cap allow one more call right now.
     */
    public static Verdict verdict(String reply, String lastReply, int attempt, boolean serverRetried, boolean canRetry) {
        if (!similar(reply, lastReply)) return Verdict.SPEAK;
        if (attempt == 0 && !serverRetried && canRetry) return Verdict.RETRY;
        return Verdict.DROP;
    }
}
