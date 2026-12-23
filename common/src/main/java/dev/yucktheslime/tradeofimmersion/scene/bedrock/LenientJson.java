package dev.yucktheslime.tradeofimmersion.scene.bedrock;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;

/**
 * Bedrock pack JSON is written by hand and by Blockbench: it may start with a UTF-8 BOM, contain {@code //}
 * and {@code /* *\/} comments and trailing commas. This turns such text into strict JSON before parsing.
 */
public final class LenientJson {
    private LenientJson() {
    }

    public static JsonElement parse(byte[] bytes) {
        return JsonParser.parseString(clean(new String(bytes, StandardCharsets.UTF_8)));
    }

    public static JsonElement parse(String text) {
        return JsonParser.parseString(clean(text));
    }

    /** Returns {@code text} without BOM, comments or trailing commas (string contents untouched). */
    public static String clean(String text) {
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        StringBuilder out = new StringBuilder(text.length());
        int n = text.length();
        boolean inString = false;
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < n) {
                    out.append(text.charAt(++i));
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                out.append(c);
                continue;
            }
            if (c == '/' && i + 1 < n && text.charAt(i + 1) == '/') {
                while (i < n && text.charAt(i) != '\n') i++;
                if (i < n) out.append('\n');
                continue;
            }
            if (c == '/' && i + 1 < n && text.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(text.charAt(i) == '*' && text.charAt(i + 1) == '/')) i++;
                i++;
                out.append(' ');
                continue;
            }
            if (c == ',') {
                int j = i + 1;
                // skip whitespace and comments between the comma and the next token
                while (j < n) {
                    char d = text.charAt(j);
                    if (Character.isWhitespace(d)) {
                        j++;
                    } else if (d == '/' && j + 1 < n && text.charAt(j + 1) == '/') {
                        while (j < n && text.charAt(j) != '\n') j++;
                    } else if (d == '/' && j + 1 < n && text.charAt(j + 1) == '*') {
                        j += 2;
                        while (j + 1 < n && !(text.charAt(j) == '*' && text.charAt(j + 1) == '/')) j++;
                        j += 2;
                    } else {
                        break;
                    }
                }
                if (j < n && (text.charAt(j) == '}' || text.charAt(j) == ']')) {
                    continue; // trailing comma
                }
            }
            out.append(c);
        }
        return out.toString();
    }
}
