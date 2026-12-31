package dev.yucktheslime.tradeofimmersion.voice;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Use a stable translation key on both sides, or literal text. Not locale-dependent. */
public final class VoiceLineKey {
    private VoiceLineKey() {}
    public static String literal(String s) {
        return "text:" + (s == null ? "" : s.replaceAll("\\s+", " ").trim());
    }
    public static String of(Component c) {
        if (c == null) return "";
        if (c.getContents() instanceof TranslatableContents t) {
            StringBuilder out = new StringBuilder("key:").append(t.getKey());
            for (Object arg : t.getArgs()) {
                String v = arg instanceof Component ac ? of(ac) : String.valueOf(arg);
                out.append(':').append(v.length()).append(':').append(v);
            }
            return out.toString();
        }
        return literal(c.getString());
    }
}
