package dev.yucktheslime.tradeofimmersion.scene.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * One parsed Bedrock {@code .animation.json} animation: per-bone rotation / position / scale channels,
 * plus the sound and particle timelines. Values are kept in Bedrock units (pixels, Y up, degrees).
 *
 * <p>Supported keyframe forms: a constant ({@code [x,y,z]} or a number), a time map
 * ({@code {"0.0": [...], "0.5": [...]}}), keyframes with {@code pre}/{@code post}, and
 * {@code lerp_mode: "catmullrom"}. Molang expressions are not evaluated: a string value falls back to
 * the channel default (0 for rotation/position, 1 for scale), and the animation is flagged.
 */
public final class BedrockAnimation {
    public enum Channel { ROTATION, POSITION, SCALE }

    /** A sampled bone transform in Bedrock units. */
    public static final class BonePose {
        public final float[] rotation = new float[3];
        public final float[] position = new float[3];
        public final float[] scale = {1f, 1f, 1f};
    }

    public record TimelineEvent(float time, String effect, String locator) {
    }

    private static final class Key {
        final float time;
        final float[] pre;
        final float[] post;
        boolean catmull;

        Key(float time, float[] pre, float[] post) {
            this.time = time;
            this.pre = pre;
            this.post = post;
        }
    }

    private static final class Track {
        final List<Key> keys = new ArrayList<>();
    }

    public final String name;
    public final boolean loop;
    public final boolean holdOnLastFrame;
    private float length;
    private boolean molang;
    private final Map<String, Track[]> bones = new LinkedHashMap<>();
    public final List<TimelineEvent> sounds = new ArrayList<>();
    public final List<TimelineEvent> particles = new ArrayList<>();

    private BedrockAnimation(String name, boolean loop, boolean hold) {
        this.name = name;
        this.loop = loop;
        this.holdOnLastFrame = hold;
    }

    public float length() {
        return length;
    }

    public boolean usesMolang() {
        return molang;
    }

    public boolean hasBone(String bone) {
        return bones.containsKey(bone);
    }

    public Iterable<String> boneNames() {
        return bones.keySet();
    }

    public static BedrockAnimation parse(String name, JsonObject obj) {
        boolean loop = false;
        boolean hold = false;
        if (obj.has("loop")) {
            JsonElement l = obj.get("loop");
            if (l.isJsonPrimitive() && l.getAsJsonPrimitive().isBoolean()) {
                loop = l.getAsBoolean();
            } else if (l.isJsonPrimitive() && "hold_on_last_frame".equals(l.getAsString())) {
                hold = true;
            }
        }
        BedrockAnimation anim = new BedrockAnimation(name, loop, hold);
        float maxTime = 0f;
        if (obj.has("bones") && obj.get("bones").isJsonObject()) {
            for (Map.Entry<String, JsonElement> be : obj.getAsJsonObject("bones").entrySet()) {
                if (!be.getValue().isJsonObject()) continue;
                Track[] tracks = new Track[3];
                JsonObject bo = be.getValue().getAsJsonObject();
                for (Channel ch : Channel.values()) {
                    String key = ch.name().toLowerCase();
                    if (bo.has(key)) {
                        Track t = anim.parseTrack(bo.get(key), ch == Channel.SCALE ? 1f : 0f);
                        if (t != null) {
                            tracks[ch.ordinal()] = t;
                            for (Key k : t.keys) maxTime = Math.max(maxTime, k.time);
                        }
                    }
                }
                anim.bones.put(be.getKey(), tracks);
            }
        }
        anim.readTimeline(obj, "sound_effects", anim.sounds);
        anim.readTimeline(obj, "particle_effects", anim.particles);
        for (TimelineEvent e : anim.sounds) maxTime = Math.max(maxTime, e.time());
        for (TimelineEvent e : anim.particles) maxTime = Math.max(maxTime, e.time());
        float declared = obj.has("animation_length") && obj.get("animation_length").isJsonPrimitive()
                ? safeFloat(obj.get("animation_length"), 0f) : 0f;
        anim.length = declared > 0f ? declared : maxTime;
        return anim;
    }

    private void readTimeline(JsonObject obj, String key, List<TimelineEvent> out) {
        if (!obj.has(key) || !obj.get(key).isJsonObject()) return;
        for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject(key).entrySet()) {
            float t;
            try {
                t = Float.parseFloat(e.getKey());
            } catch (NumberFormatException ex) {
                continue;
            }
            JsonElement v = e.getValue();
            if (v.isJsonArray()) {
                for (JsonElement x : v.getAsJsonArray()) addEvent(out, t, x);
            } else {
                addEvent(out, t, v);
            }
        }
        out.sort(Comparator.comparingDouble(TimelineEvent::time));
    }

    private static void addEvent(List<TimelineEvent> out, float t, JsonElement v) {
        if (v.isJsonPrimitive()) {
            out.add(new TimelineEvent(t, v.getAsString(), null));
        } else if (v.isJsonObject()) {
            JsonObject o = v.getAsJsonObject();
            String effect = o.has("effect") ? o.get("effect").getAsString() : null;
            String locator = o.has("locator") ? o.get("locator").getAsString() : null;
            if (effect != null) out.add(new TimelineEvent(t, effect, locator));
        }
    }

    private Track parseTrack(JsonElement el, float def) {
        Track track = new Track();
        if (el.isJsonArray() || el.isJsonPrimitive()) {
            float[] v = vec(el, def);
            track.keys.add(new Key(0f, v, v));
            return track;
        }
        if (!el.isJsonObject()) return null;
        JsonObject o = el.getAsJsonObject();
        if (isKeyframeObject(o)) {
            // a single {pre, post, lerp_mode} object used as the whole channel
            addKey(track, 0f, o, def);
            return track;
        }
        TreeMap<Float, JsonElement> sorted = new TreeMap<>();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            try {
                sorted.put(Float.parseFloat(e.getKey()), e.getValue());
            } catch (NumberFormatException ignored) {
                // not a timestamp
            }
        }
        for (Map.Entry<Float, JsonElement> e : sorted.entrySet()) {
            JsonElement v = e.getValue();
            if (v.isJsonObject()) {
                addKey(track, e.getKey(), v.getAsJsonObject(), def);
            } else {
                float[] x = vec(v, def);
                track.keys.add(new Key(e.getKey(), x, x));
            }
        }
        if (track.keys.isEmpty()) return null;
        return track;
    }

    private static boolean isKeyframeObject(JsonObject o) {
        return o.has("pre") || o.has("post") || o.has("lerp_mode");
    }

    private void addKey(Track track, float time, JsonObject o, float def) {
        float[] post = o.has("post") ? vec(o.get("post"), def) : null;
        float[] pre = o.has("pre") ? vec(o.get("pre"), def) : null;
        if (post == null) post = pre;
        if (pre == null) pre = post;
        if (post == null) return;
        Key k = new Key(time, pre, post);
        k.catmull = o.has("lerp_mode") && "catmullrom".equalsIgnoreCase(o.get("lerp_mode").getAsString());
        track.keys.add(k);
    }

    private float[] vec(JsonElement el, float def) {
        float[] out = {def, def, def};
        if (el == null) return out;
        if (el.isJsonArray()) {
            JsonArray a = el.getAsJsonArray();
            for (int i = 0; i < 3 && i < a.size(); i++) out[i] = num(a.get(i), def);
        } else if (el.isJsonPrimitive()) {
            float v = num(el, def);
            out[0] = out[1] = out[2] = v;
        }
        return out;
    }

    private float num(JsonElement el, float def) {
        if (el == null || !el.isJsonPrimitive()) return def;
        if (el.getAsJsonPrimitive().isNumber()) return el.getAsFloat();
        String s = el.getAsString().trim();
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            molang = true;
            return def;
        }
    }

    private static float safeFloat(JsonElement el, float def) {
        try {
            return el.getAsFloat();
        } catch (Exception e) {
            return def;
        }
    }

    /** Animation time for a playback time in seconds (handles looping / hold). */
    public float localTime(float seconds) {
        if (length <= 0f) return 0f;
        if (loop) {
            float t = seconds % length;
            return t < 0 ? t + length : t;
        }
        return Math.max(0f, Math.min(seconds, length));
    }

    /** Samples every animated bone at {@code seconds} of playback. */
    public Map<String, BonePose> sample(float seconds) {
        float t = localTime(seconds);
        Map<String, BonePose> out = new LinkedHashMap<>();
        for (Map.Entry<String, Track[]> e : bones.entrySet()) {
            BonePose pose = new BonePose();
            Track[] tr = e.getValue();
            if (tr[0] != null) sampleTrack(tr[0], t, pose.rotation);
            if (tr[1] != null) sampleTrack(tr[1], t, pose.position);
            if (tr[2] != null) sampleTrack(tr[2], t, pose.scale);
            out.put(e.getKey(), pose);
        }
        return out;
    }

    static void sampleTrack(Track track, float t, float[] out) {
        List<Key> ks = track.keys;
        if (ks.size() == 1 || t <= ks.get(0).time) {
            Key k = ks.get(0);
            System.arraycopy(t <= k.time ? k.pre : k.post, 0, out, 0, 3);
            if (ks.size() == 1 && t < k.time) System.arraycopy(k.pre, 0, out, 0, 3);
            return;
        }
        Key last = ks.get(ks.size() - 1);
        if (t >= last.time) {
            System.arraycopy(last.post, 0, out, 0, 3);
            return;
        }
        int i = 0;
        while (i + 1 < ks.size() && ks.get(i + 1).time <= t) i++;
        Key a = ks.get(i);
        Key b = ks.get(i + 1);
        float span = b.time - a.time;
        float f = span <= 0f ? 1f : (t - a.time) / span;
        if (a.catmull || b.catmull) {
            Key p0 = ks.get(Math.max(0, i - 1));
            Key p3 = ks.get(Math.min(ks.size() - 1, i + 2));
            for (int c = 0; c < 3; c++) out[c] = catmull(p0.post[c], a.post[c], b.pre[c], p3.pre[c], f);
        } else {
            for (int c = 0; c < 3; c++) out[c] = a.post[c] + (b.pre[c] - a.post[c]) * f;
        }
    }

    private static float catmull(float p0, float p1, float p2, float p3, float t) {
        float t2 = t * t;
        float t3 = t2 * t;
        return 0.5f * ((2f * p1) + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 + (-p0 + 3f * p1 - 3f * p2 + p3) * t3);
    }
}
