package dev.yucktheslime.tradeofimmersion.security;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import java.util.ArrayList;
import java.util.List;

/** Game-side defense in depth. Credentials are inspected in RAM only and are never logged by this class. */
public final class SensitiveData {
    private SensitiveData() {}
    private static List<String> configured() {
        var c=ToiConfig.get(); var out=new ArrayList<String>(3);
        if(c!=null){out.add(c.effectiveApiKey());out.add(c.effectiveKagrenacToken());}
        String stt=System.getenv("TOI_STT_API_KEY"); if(stt!=null)out.add(stt);
        return out;
    }
    public static boolean contains(String text){return SensitiveText.contains(text,configured());}
    public static String redact(String text){return SensitiveText.redact(text,configured());}
    public static JsonObject outbound(JsonObject input) { return scrub(input,configured()).getAsJsonObject(); }
    private static JsonElement scrub(JsonElement value,List<String> secrets) {
        if(value==null || value.isJsonNull()) return value;
        if(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) return new JsonPrimitive(SensitiveText.redact(value.getAsString(),secrets));
        if(value instanceof JsonObject o){JsonObject result=new JsonObject();o.entrySet().forEach(e->result.add(e.getKey(),scrub(e.getValue(),secrets)));return result;}
        if(value instanceof JsonArray a){JsonArray result=new JsonArray();for(JsonElement e:a)result.add(scrub(e,secrets));return result;}
        return value;
    }
}
