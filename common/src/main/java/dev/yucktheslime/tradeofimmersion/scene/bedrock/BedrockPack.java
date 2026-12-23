package dev.yucktheslime.tradeofimmersion.scene.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A Bedrock add-on loaded at runtime from the user's own files in {@code config/tradeofimmersion/packs/}.
 * Nothing from a pack is copied anywhere: files are read into memory and only the data TOI needs is kept.
 *
 * <p>Understands {@code .zip} / {@code .mcpack} / {@code .mcaddon} archives (including {@code .mcpack}
 * files nested inside a {@code .zip}, like {@code Girl Mob v.0.4.7.fix.zip}), and extracted pack folders.
 */
public final class BedrockPack {
    private static final Pattern SCENE_ID = Pattern.compile("^(.*?)[._](\\d+)$");
    private static final int MAX_DEPTH = 4;

    public final String name;
    public final Map<String, BedrockAnimation> animations = new LinkedHashMap<>();
    /** profession key (e.g. "farmer", "mason") -> scene id (e.g. "fuck_1"). */
    public final Map<String, String> professionScenes = new LinkedHashMap<>();
    /** scene-entity key ("villager_girl_3") -> scene id. */
    public final Map<String, String> entityScenes = new LinkedHashMap<>();
    /** scene-entity key -> ride seat [x, y, z] in blocks, relative to the ridden entity. */
    public final Map<String, float[]> seats = new LinkedHashMap<>();
    /** scene-entity key -> root ("all") pivot of its geometry, Bedrock pixels. */
    public final Map<String, float[]> rootPivots = new LinkedHashMap<>();
    /** sound effect short name -> sound file paths inside the pack. */
    public final Map<String, List<String>> soundEffects = new HashMap<>();
    private final Map<String, byte[]> files = new HashMap<>();
    public final List<String> warnings = new ArrayList<>();
    public float[] playerRootPivot = {0f, 0f, 0f};
    public float playerScale = 1f;
    /** scene id -> bone rig of the scene entity's geometry. */
    public final Map<String, BedrockRig> sceneRigs = new LinkedHashMap<>();
    /** Bone rig of the player's scene geometry (player_2). */
    public BedrockRig playerRig = new BedrockRig();

    private BedrockPack(String name) {
        this.name = name;
    }

    public List<String> villagerScenes() {
        return sceneIds("animation.villager_girl.");
    }

    public List<String> playerScenes() {
        return sceneIds("animation.player_villager_girl.");
    }

    private List<String> sceneIds(String prefix) {
        TreeMap<Integer, String> sorted = new TreeMap<>();
        for (String key : animations.keySet()) {
            if (!key.startsWith(prefix)) continue;
            String id = key.substring(prefix.length());
            Matcher m = SCENE_ID.matcher(id);
            if (m.matches()) sorted.put(Integer.parseInt(m.group(2)), id);
        }
        return new ArrayList<>(sorted.values());
    }

    public BedrockAnimation villagerAnimation(String sceneId) {
        return animations.get("animation.villager_girl." + sceneId);
    }

    public BedrockAnimation playerAnimation(String sceneId) {
        return animations.get("animation.player_villager_girl." + sceneId);
    }

    /** Default scene for a profession path, e.g. "farmer" or "stone_mason"; null if unknown. */
    public String sceneForProfession(String profession) {
        if (profession == null) return null;
        String p = profession.toLowerCase(Locale.ROOT);
        if (p.contains(":")) p = p.substring(p.indexOf(':') + 1);
        String s = professionScenes.get(p);
        if (s != null) return s;
        if (p.equals("stone_mason")) return professionScenes.get("mason");
        if (p.equals("mason")) return professionScenes.get("stone_mason");
        if (p.equals("none")) return professionScenes.get("unskilled");
        return null;
    }

    public float[] seatForScene(String sceneId) {
        for (Map.Entry<String, String> e : entityScenes.entrySet()) {
            if (e.getValue().equals(sceneId) && seats.containsKey(e.getKey())) return seats.get(e.getKey());
        }
        return seats.values().stream().findFirst().orElse(new float[]{0f, 0f, 0f});
    }

    public float[] rootPivotForScene(String sceneId) {
        for (Map.Entry<String, String> e : entityScenes.entrySet()) {
            if (e.getValue().equals(sceneId) && rootPivots.containsKey(e.getKey())) return rootPivots.get(e.getKey());
        }
        return rootPivots.values().stream().findFirst().orElse(new float[]{0f, 0f, 0f});
    }

    public BedrockRig rigForScene(String sceneId) {
        BedrockRig r = sceneRigs.get(sceneId);
        if (r != null) return r;
        return sceneRigs.values().stream().findFirst().orElse(null);
    }

    public byte[] file(String path) {
        return files.get(path);
    }

    // ------------------------------------------------------------------ loading

    /** Loads every pack found under {@code dir}. Never throws; problems are returned as warnings. */
    public static List<BedrockPack> loadAll(Path dir, List<String> warnings) {
        List<BedrockPack> packs = new ArrayList<>();
        if (Files.isRegularFile(dir)) {
            try {
                BedrockPack one = fromFiles(dir.getFileName().toString(), readOne(dir));
                if (one != null) packs.add(one);
            } catch (Exception e) {
                warnings.add(dir.getFileName() + ": " + e);
            }
            return packs;
        }
        if (!Files.isDirectory(dir)) return packs;
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path p : stream.sorted().toList()) {
                try {
                    Map<String, byte[]> collected = new LinkedHashMap<>();
                    String fn = p.getFileName().toString();
                    if (Files.isDirectory(p)) {
                        readFolder(p, collected);
                    } else if (isArchive(fn)) {
                        readArchive(Files.readAllBytes(p), collected, 0);
                    } else {
                        continue;
                    }
                    BedrockPack pack = fromFiles(fn, collected);
                    if (pack != null) packs.add(pack);
                    else warnings.add(fn + ": no Bedrock scene animations found");
                } catch (Exception e) {
                    warnings.add(p.getFileName() + ": " + e);
                }
            }
        } catch (IOException e) {
            warnings.add("cannot list " + dir + ": " + e);
        }
        return packs;
    }

    private static Map<String, byte[]> readOne(Path p) throws IOException {
        Map<String, byte[]> collected = new LinkedHashMap<>();
        if (Files.isDirectory(p)) readFolder(p, collected);
        else readArchive(Files.readAllBytes(p), collected, 0);
        return collected;
    }

    private static boolean isArchive(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".zip") || n.endsWith(".mcpack") || n.endsWith(".mcaddon");
    }

    private static void readFolder(Path root, Map<String, byte[]> out) throws IOException {
        try (Stream<Path> stream = Files.walk(root, 8)) {
            for (Path p : stream.filter(Files::isRegularFile).toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (isArchive(rel)) {
                    readArchive(Files.readAllBytes(p), out, 1);
                } else {
                    out.put(rel, Files.readAllBytes(p));
                }
            }
        }
    }

    private static void readArchive(byte[] data, Map<String, byte[]> out, int depth) throws IOException {
        if (depth > MAX_DEPTH) return;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                if (name.contains("__MACOSX")) continue;
                byte[] bytes = zip.readAllBytes();
                if (isArchive(name)) {
                    readArchive(bytes, out, depth + 1);
                } else {
                    out.put(name, bytes);
                }
            }
        }
    }

    /** Builds a pack from a path -> bytes map (paths relative, '/' separated). Returns null if it has no scenes. */
    public static BedrockPack fromFiles(String name, Map<String, byte[]> files) {
        BedrockPack pack = new BedrockPack(name);
        pack.files.putAll(files);
        Map<String, JsonObject> clientEntities = new LinkedHashMap<>();
        Map<String, JsonObject> geometries = new HashMap<>();
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            String path = f.getKey();
            String lower = path.toLowerCase(Locale.ROOT);
            try {
                if (lower.endsWith(".animation.json") || ((lower.contains("/animations/") || lower.startsWith("animations/")) && lower.endsWith(".json"))) {
                    JsonElement root = LenientJson.parse(f.getValue());
                    if (root.isJsonObject() && root.getAsJsonObject().has("animations")) {
                        for (Map.Entry<String, JsonElement> a : root.getAsJsonObject().getAsJsonObject("animations").entrySet()) {
                            if (a.getValue().isJsonObject()) {
                                pack.animations.put(a.getKey(), BedrockAnimation.parse(a.getKey(), a.getValue().getAsJsonObject()));
                            }
                        }
                    }
                } else if (lower.endsWith(".entity.json") || (lower.contains("/entity/") || lower.startsWith("entity/"))) {
                    if (!lower.endsWith(".json")) continue;
                    JsonElement root = LenientJson.parse(f.getValue());
                    if (root.isJsonObject() && root.getAsJsonObject().has("minecraft:client_entity")) {
                        JsonObject d = root.getAsJsonObject().getAsJsonObject("minecraft:client_entity").getAsJsonObject("description");
                        if (d != null && d.has("identifier")) clientEntities.put(d.get("identifier").getAsString(), d);
                    }
                }
            } catch (Exception ex) {
                pack.warnings.add(path + ": " + ex.getMessage());
            }
        }
        if (pack.villagerScenes().isEmpty()) return null;

        // geometries
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            String lower = f.getKey().toLowerCase(Locale.ROOT);
            if (!(lower.contains("/models/") || lower.startsWith("models/")) || !lower.endsWith(".json")) continue;
            try {
                JsonElement root = LenientJson.parse(f.getValue());
                if (!root.isJsonObject()) continue;
                JsonObject o = root.getAsJsonObject();
                if (o.has("minecraft:geometry") && o.get("minecraft:geometry").isJsonArray()) {
                    for (JsonElement g : o.getAsJsonArray("minecraft:geometry")) {
                        if (!g.isJsonObject()) continue;
                        JsonObject go = g.getAsJsonObject();
                        if (go.has("description") && go.getAsJsonObject("description").has("identifier")) {
                            geometries.put(go.getAsJsonObject("description").get("identifier").getAsString(), go);
                        }
                    }
                }
                for (Map.Entry<String, JsonElement> g : o.entrySet()) { // legacy format_version 1.8 geometry
                    if (g.getKey().startsWith("geometry.") && g.getValue().isJsonObject()) {
                        geometries.put(g.getKey(), g.getValue().getAsJsonObject());
                    }
                }
            } catch (Exception ex) {
                pack.warnings.add(f.getKey() + ": " + ex.getMessage());
            }
        }

        // scene entities: client entity -> animation "fuck" and geometry
        for (Map.Entry<String, JsonObject> ce : clientEntities.entrySet()) {
            String id = ce.getKey();
            String key = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
            JsonObject d = ce.getValue();
            if (d.has("animations") && d.get("animations").isJsonObject()) {
                JsonObject anims = d.getAsJsonObject("animations");
                if (anims.has("fuck")) {
                    String anim = anims.get("fuck").getAsString();
                    String prefix = "animation.villager_girl.";
                    if (anim.startsWith(prefix)) pack.entityScenes.put(key, anim.substring(prefix.length()));
                }
            }
            if (d.has("sound_effects") && d.get("sound_effects").isJsonObject()) {
                for (Map.Entry<String, JsonElement> s : d.getAsJsonObject("sound_effects").entrySet()) {
                    if (s.getValue().isJsonPrimitive()) {
                        pack.soundEffects.computeIfAbsent(s.getKey(), k -> new ArrayList<>()).add(s.getValue().getAsString());
                    }
                }
            }
            String geom = geometryId(d);
            if (geom != null && geometries.containsKey(geom)) {
                float[] pivot = rootPivot(geometries.get(geom), "all");
                if (pivot != null) pack.rootPivots.put(key, pivot);
                String scene = pack.entityScenes.get(key);
                if (scene != null) pack.sceneRigs.putIfAbsent(scene, BedrockRig.fromGeometry(geometries.get(geom)));
            }
        }
        JsonObject player = clientEntities.get("minecraft:player");
        if (player != null) {
            if (player.has("sound_effects") && player.get("sound_effects").isJsonObject()) {
                for (Map.Entry<String, JsonElement> s : player.getAsJsonObject("sound_effects").entrySet()) {
                    if (s.getValue().isJsonPrimitive()) {
                        pack.soundEffects.computeIfAbsent(s.getKey(), k -> new ArrayList<>()).add(s.getValue().getAsString());
                    }
                }
            }
            if (player.has("scripts") && player.getAsJsonObject("scripts").has("scale")) {
                try {
                    pack.playerScale = Float.parseFloat(player.getAsJsonObject("scripts").get("scale").getAsString());
                } catch (Exception ignored) {
                }
            }
            if (player.has("geometry")) {
                JsonObject chosen = null;
                JsonObject geoms = player.getAsJsonObject("geometry");
                // The scene geometry is the one with an "all" root and a "head_2" bone (player_2), not the default humanoid.
                if (geoms.has("geom_1")) chosen = geometries.get(geoms.get("geom_1").getAsString());
                if (chosen == null || !BedrockRig.fromGeometry(chosen).has("all")) {
                    chosen = null;
                    for (Map.Entry<String, JsonElement> g : geoms.entrySet()) {
                        JsonObject geo = geometries.get(g.getValue().getAsString());
                        if (geo == null) continue;
                        BedrockRig r = BedrockRig.fromGeometry(geo);
                        if (r.has("all") && r.has("head_2")) {
                            chosen = geo;
                            break;
                        }
                    }
                }
                if (chosen != null) {
                    pack.playerRig = BedrockRig.fromGeometry(chosen);
                    float[] p = rootPivot(chosen, "all");
                    if (p != null) pack.playerRootPivot = p;
                }
            }
        }

        // behaviour files: scene entity -> profession family and ride seat
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            String lower = f.getKey().toLowerCase(Locale.ROOT);
            if (!(lower.contains("/entities/") || lower.startsWith("entities/")) || !lower.endsWith(".json")) continue;
            try {
                JsonElement root = LenientJson.parse(f.getValue());
                if (!root.isJsonObject() || !root.getAsJsonObject().has("minecraft:entity")) continue;
                JsonObject ent = root.getAsJsonObject().getAsJsonObject("minecraft:entity");
                if (!ent.has("description") || !ent.getAsJsonObject("description").has("identifier")) continue;
                String id = ent.getAsJsonObject("description").get("identifier").getAsString();
                String key = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
                if (!pack.entityScenes.containsKey(key)) continue;
                if (ent.has("components") && ent.getAsJsonObject("components").has("minecraft:rideable")) {
                    float[] seat = seat(ent.getAsJsonObject("components").getAsJsonObject("minecraft:rideable"));
                    if (seat != null) pack.seats.put(key, seat);
                }
                if (ent.has("component_groups")) {
                    for (Map.Entry<String, JsonElement> g : ent.getAsJsonObject("component_groups").entrySet()) {
                        if (!g.getValue().isJsonObject()) continue;
                        JsonObject go = g.getValue().getAsJsonObject();
                        if (go.has("minecraft:type_family")) {
                            JsonElement fam = go.getAsJsonObject("minecraft:type_family").get("family");
                            if (fam != null && fam.isJsonArray()) {
                                for (JsonElement x : fam.getAsJsonArray()) {
                                    pack.professionScenes.putIfAbsent(x.getAsString().toLowerCase(Locale.ROOT), pack.entityScenes.get(key));
                                }
                            }
                        }
                    }
                }
            } catch (Exception ex) {
                pack.warnings.add(f.getKey() + ": " + ex.getMessage());
            }
        }
        return pack;
    }

    private static String geometryId(JsonObject d) {
        if (!d.has("geometry")) return null;
        JsonElement g = d.get("geometry");
        if (g.isJsonPrimitive()) return g.getAsString();
        if (g.isJsonObject()) {
            JsonObject go = g.getAsJsonObject();
            if (go.has("default")) return go.get("default").getAsString();
            for (Map.Entry<String, JsonElement> e : go.entrySet()) return e.getValue().getAsString();
        }
        return null;
    }

    private static float[] rootPivot(JsonObject geometry, String bone) {
        if (!geometry.has("bones") || !geometry.get("bones").isJsonArray()) return null;
        for (JsonElement b : geometry.getAsJsonArray("bones")) {
            if (!b.isJsonObject()) continue;
            JsonObject bo = b.getAsJsonObject();
            if (bo.has("name") && bone.equals(bo.get("name").getAsString())) {
                if (bo.has("pivot") && bo.get("pivot").isJsonArray()) {
                    JsonArray p = bo.getAsJsonArray("pivot");
                    return new float[]{p.get(0).getAsFloat(), p.get(1).getAsFloat(), p.get(2).getAsFloat()};
                }
                return new float[]{0f, 0f, 0f};
            }
        }
        return null;
    }

    private static float[] seat(JsonObject rideable) {
        if (!rideable.has("seats")) return null;
        JsonElement s = rideable.get("seats");
        JsonObject seat = null;
        if (s.isJsonArray() && !s.getAsJsonArray().isEmpty() && s.getAsJsonArray().get(0).isJsonObject()) {
            seat = s.getAsJsonArray().get(0).getAsJsonObject();
        } else if (s.isJsonObject()) {
            seat = s.getAsJsonObject();
        }
        if (seat == null || !seat.has("position")) return null;
        JsonElement p = seat.get("position");
        if (p.isJsonArray()) {
            JsonArray a = p.getAsJsonArray();
            return new float[]{a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat()};
        }
        if (p.isJsonObject()) {
            JsonObject o = p.getAsJsonObject();
            return new float[]{num(o, "x"), num(o, "y"), num(o, "z")};
        }
        return null;
    }

    private static float num(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsFloat() : 0f;
    }
}
