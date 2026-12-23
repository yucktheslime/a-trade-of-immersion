package dev.yucktheslime.tradeofimmersion.client.scene;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.scene.SceneNet;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockAnimation;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockPack;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Client view of the active scenes synced by the server. */
public final class ClientScenes {
    public static final class Active {
        public int villagerId;
        public UUID villagerUuid;
        public UUID player;
        public String scene;
        public double x, y, z;
        public float yaw;
        public long start;
        public double dx, dy, dz, dyaw;
    }

    private static final Gson GSON = new Gson();
    private static volatile Map<Integer, Active> byVillager = Map.of();
    private static volatile Map<UUID, Active> byPlayer = Map.of();
    private static CameraType previousCamera;
    private static boolean cameraSwitched;
    private static boolean wasInOwnScene;

    private ClientScenes() {
    }

    public static void init() {
        SceneNet.setClientHandler(new SceneNet.ClientHandler() {
            @Override
            public void state(String json) {
                accept(json);
            }

            @Override
            public void command(String command) {
                if ("reload".equals(command)) {
                    ScenePacks.reload();
                    SceneSounds.clear();
                }
            }
        });
        ScenePacks.ensureLoaded();
        try {
            dev.architectury.registry.ReloadListenerRegistry.register(net.minecraft.server.packs.PackType.CLIENT_RESOURCES,
                    new net.minecraft.server.packs.resources.PreparableReloadListener() {
                        @Override
                        public java.util.concurrent.CompletableFuture<Void> reload(PreparationBarrier barrier,
                                net.minecraft.server.packs.resources.ResourceManager manager,
                                net.minecraft.util.profiling.ProfilerFiller prep, net.minecraft.util.profiling.ProfilerFiller apply,
                                java.util.concurrent.Executor prepExec, java.util.concurrent.Executor applyExec) {
                            return barrier.wait(null).thenRunAsync(() -> {
                                try {
                                    ScenePacks.reload();
                                    SceneSounds.clear();
                                } catch (Throwable ignored) {
                                }
                            }, applyExec);
                        }

                        @Override
                        public String getName() {
                            return "tradeofimmersion:bedrock_scene_packs";
                        }
                    }, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("tradeofimmersion", "bedrock_scene_packs"));
        } catch (Throwable t) {
            dev.yucktheslime.tradeofimmersion.TradeOfImmersion.LOGGER.debug("[tradeofimmersion] scene reload listener not registered", t);
        }
    }

    private static void accept(String json) {
        Map<Integer, Active> v = new HashMap<>();
        Map<UUID, Active> p = new HashMap<>();
        try {
            JsonObject root = GSON.fromJson(json, JsonObject.class);
            JsonArray arr = root == null ? null : root.getAsJsonArray("scenes");
            if (arr != null) {
                for (var e : arr) {
                    JsonObject o = e.getAsJsonObject();
                    Active a = new Active();
                    a.villagerId = o.get("villager").getAsInt();
                    a.villagerUuid = UUID.fromString(o.get("villagerUuid").getAsString());
                    a.player = UUID.fromString(o.get("player").getAsString());
                    a.scene = o.get("scene").getAsString();
                    a.x = o.get("x").getAsDouble();
                    a.y = o.get("y").getAsDouble();
                    a.z = o.get("z").getAsDouble();
                    a.yaw = o.get("yaw").getAsFloat();
                    a.start = o.get("start").getAsLong();
                    a.dx = o.get("dx").getAsDouble();
                    a.dy = o.get("dy").getAsDouble();
                    a.dz = o.get("dz").getAsDouble();
                    a.dyaw = o.get("dyaw").getAsDouble();
                    v.put(a.villagerId, a);
                    p.put(a.player, a);
                }
            }
        } catch (Exception ignored) {
        }
        byVillager = v;
        byPlayer = p;
        SceneSounds.resetTimelines();
    }

    public static Active forVillager(Entity e) {
        if (e == null || byVillager.isEmpty()) return null;
        Active a = byVillager.get(e.getId());
        return a != null && a.villagerUuid.equals(e.getUUID()) ? a : null;
    }

    public static Active forPlayer(Entity e) {
        if (e == null || byPlayer.isEmpty()) return null;
        return byPlayer.get(e.getUUID());
    }

    public static boolean any() {
        return !byVillager.isEmpty();
    }

    /** Seconds since the scene started, including partial tick. */
    public static float seconds(Active a, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return 0f;
        long ticks = mc.level.getGameTime() - a.start;
        return Math.max(0f, (ticks + partialTick) / 20f);
    }

    public static BedrockAnimation villagerAnimation(Active a) {
        BedrockPack pack = ScenePacks.active();
        return pack == null ? null : pack.villagerAnimation(a.scene);
    }

    public static BedrockAnimation playerAnimation(Active a) {
        BedrockPack pack = ScenePacks.active();
        return pack == null ? null : pack.playerAnimation(a.scene);
    }

    /** Called every client tick: camera switching. */
    public static void clientTick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            wasInOwnScene = false;
            cameraSwitched = false;
            previousCamera = null;
            return;
        }
        boolean inOwn = forPlayer(mc.player) != null;
        if (inOwn && !wasInOwnScene) {
            ScenePacks.report();
            if (ToiConfig.get().bedrockSceneThirdPersonCamera) {
                previousCamera = mc.options.getCameraType();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                cameraSwitched = true;
            }
        } else if (!inOwn && wasInOwnScene) {
            if (cameraSwitched && previousCamera != null) {
                mc.options.setCameraType(previousCamera);
            }
            cameraSwitched = false;
            previousCamera = null;
        }
        wasInOwnScene = inOwn;
        if (inOwn) SceneSounds.tick();
    }

    /** Same strict adult-only rule as the server (body shapes' rule): never babies, children, toddlers or teens. */
    public static boolean isAdultClient(Entity e) {
        return dev.yucktheslime.tradeofimmersion.scene.SceneServer.isAdultTarget(e);
    }
}
