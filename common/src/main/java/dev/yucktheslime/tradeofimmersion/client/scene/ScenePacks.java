package dev.yucktheslime.tradeofimmersion.client.scene;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.architectury.platform.Platform;
import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.scene.SceneNet;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockPack;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Client-side pack folder {@code config/tradeofimmersion/packs/} and the packs loaded from it. */
public final class ScenePacks {
    private static List<BedrockPack> packs = List.of();
    private static List<String> warnings = new ArrayList<>();
    private static boolean loaded;

    private ScenePacks() {
    }

    public static Path folder() {
        return Platform.getConfigFolder().resolve(TradeOfImmersion.MOD_ID).resolve("packs");
    }

    public static synchronized void ensureLoaded() {
        if (!loaded) reload();
    }

    public static synchronized void reload() {
        loaded = true;
        warnings = new ArrayList<>();
        try {
            Files.createDirectories(folder());
        } catch (Exception e) {
            warnings.add("cannot create " + folder() + ": " + e.getMessage());
        }
        packs = BedrockPack.loadAll(folder(), warnings);
        for (BedrockPack p : packs) warnings.addAll(p.warnings);
        TradeOfImmersion.LOGGER.info("[tradeofimmersion] Bedrock scene packs loaded: {} {}", packs.size(),
                packs.stream().map(p -> p.name + " (" + p.villagerScenes().size() + " villager / " + p.playerScenes().size() + " player scenes)").toList());
        report();
    }

    /** The first pack that has villager scenes. */
    public static synchronized BedrockPack active() {
        ensureLoaded();
        return packs.isEmpty() ? null : packs.get(0);
    }

    public static synchronized List<BedrockPack> all() {
        ensureLoaded();
        return packs;
    }

    public static void report() {
        try {
            JsonObject o = new JsonObject();
            JsonArray names = new JsonArray();
            JsonArray scenes = new JsonArray();
            JsonObject prof = new JsonObject();
            JsonArray warn = new JsonArray();
            synchronized (ScenePacks.class) {
                for (BedrockPack p : packs) {
                    names.add(p.name);
                    for (String s : p.villagerScenes()) if (!contains(scenes, s)) scenes.add(s);
                    for (Map.Entry<String, String> e : p.professionScenes.entrySet()) {
                        if (!prof.has(e.getKey())) prof.addProperty(e.getKey(), e.getValue());
                    }
                }
                for (String w : warnings) warn.add(w);
            }
            o.add("packs", names);
            o.add("scenes", scenes);
            o.add("professions", prof);
            o.add("warnings", warn);
            JsonObject seats = new JsonObject();
            synchronized (ScenePacks.class) {
                for (BedrockPack p : packs) {
                    for (String scene : p.villagerScenes()) {
                        if (seats.has(scene)) continue;
                        float[] seat = p.seatForScene(scene);
                        JsonArray a = new JsonArray();
                        for (float v : seat) a.add(v);
                        seats.add(scene, a);
                    }
                }
            }
            o.add("seats", seats);
            SceneNet.sendInfo(o.toString());
        } catch (Throwable ignored) {
        }
    }

    private static boolean contains(JsonArray a, String s) {
        for (var e : a) if (e.getAsString().equals(s)) return true;
        return false;
    }
}
