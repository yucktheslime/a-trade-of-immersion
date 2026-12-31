package dev.yucktheslime.tradeofimmersion.memory;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Cheap bounded recall. Retain the newest beats plus older genuinely related ones; no model,
 * embedding request, global search, or per-tick work. Call only for a conversation turn. */
public final class RelevantMemory {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]{3,}");
    private static final Set<String> STOP = Set.of("the","and","you","your","what","when","where","how",
            "why","was","were","that","this","about","can","could","would","should","did","has","have","with",
            "from","just","they","them","said","near","nearby","tell","remember","please","there","then","our","for");
    private RelevantMemory() {}
    private static Set<String> words(String value) {
        Set<String> result = new HashSet<>();
        if (value == null) return result;
        var m = WORD.matcher(value.substring(0, Math.min(500, value.length())).toLowerCase(Locale.ROOT));
        while (m.find() && result.size() < 32) if (!STOP.contains(m.group())) result.add(m.group());
        return result;
    }
    public static <T> List<T> recall(List<T> history, String query, int requested, Function<T,String> text) {
        int n = Math.max(0, Math.min(24, requested));
        if (history == null || history.isEmpty() || n == 0) return List.of();
        int start = Math.max(0, history.size()-512);
        Set<String> terms = words(query);
        LinkedHashSet<Integer> chosen = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>();
        int recent = Math.min(n, Math.max(2, n/2));
        for (int i=history.size()-1; i>=start && chosen.size()<recent; i--) add(history,text,chosen,seen,i);
        List<int[]> hits = new ArrayList<>();
        if (!terms.isEmpty()) for (int i=history.size()-1;i>=start;i--) {
            if (chosen.contains(i)) continue;
            int score=0; for (String word:words(text.apply(history.get(i)))) if(terms.contains(word)) score++;
            if(score>0) hits.add(new int[]{i,score});
        }
        hits.sort(Comparator.<int[]>comparingInt(x->x[1]).thenComparingInt(x->x[0]).reversed());
        for(int[] hit:hits) if(chosen.size()<n) add(history,text,chosen,seen,hit[0]);
        for(int i=history.size()-1;i>=start&&chosen.size()<n;i--) add(history,text,chosen,seen,i);
        return chosen.stream().sorted().map(history::get).toList();
    }
    private static <T> void add(List<T> history,Function<T,String> text,Set<Integer> chosen,Set<String> seen,int i) {
        String raw=text.apply(history.get(i));
        if(raw==null||raw.isBlank())return;
        String key=raw.strip().toLowerCase(Locale.ROOT);
        if(chosen.contains(i)||!seen.add(key))return;
        chosen.add(i);
    }
}
