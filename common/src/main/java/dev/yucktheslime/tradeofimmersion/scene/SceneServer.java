package dev.yucktheslime.tradeofimmersion.scene;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.common.InteractionEvent;
import dev.architectury.event.events.common.PlayerEvent;
import dev.architectury.event.events.common.TickEvent;
import dev.architectury.platform.Platform;
import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.body.CompanionShapeEligibility;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.entity.CompanionEntity;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Server side of Bedrock-pack scenes: starts/stops scenes on adult MCA villagers and adult female companions,
 * anchors both participants, and syncs the active scenes to clients. The pack itself is only read by clients.
 */
public final class SceneServer {
    public static final List<String> DEFAULT_SCENES = List.of("fuck_1", "fuck_2", "fuck_3", "fuck_4", "fuck_5", "fuck_6",
            "fuck_7", "fuck_8", "fuck_9", "fuck_10", "fuck_11", "fuck_12", "fuck_13", "fuck_14");
    /** Same profession -> scene mapping the pack defines (used when a client has not reported its pack yet). */
    private static final Map<String, String> DEFAULT_PROFESSIONS = Map.ofEntries(
            Map.entry("farmer", "fuck_1"), Map.entry("fisherman", "fuck_2"), Map.entry("shepherd", "fuck_3"),
            Map.entry("fletcher", "fuck_4"), Map.entry("librarian", "fuck_5"), Map.entry("cartographer", "fuck_6"),
            Map.entry("cleric", "fuck_7"), Map.entry("armorer", "fuck_8"), Map.entry("weaponsmith", "fuck_9"),
            Map.entry("toolsmith", "fuck_10"), Map.entry("butcher", "fuck_11"), Map.entry("leatherworker", "fuck_12"),
            Map.entry("mason", "fuck_13"), Map.entry("stone_mason", "fuck_13"), Map.entry("nitwit", "fuck_14"),
            Map.entry("unskilled", "fuck_14"), Map.entry("none", "fuck_14"));

    public static final class Scene {
        public int villagerId;
        public UUID villagerUuid;
        public UUID playerUuid;
        public String sceneId;
        public double x, y, z;
        public float yaw;
        public long startTick;
        public String dimension;
        /** Sneak-to-stop only arms once the player has released sneak after starting (start uses Shift). */
        public boolean sneakArmed;
    }

    private static final class Saved {
        boolean noAi;
        boolean noGravity;
        boolean noPhysics;
        Vec3 pos;
        float yRot, bodyRot, headRot;
    }

    private static final Map<UUID, Scene> BY_PLAYER = new LinkedHashMap<>();
    private static final Map<Integer, Saved> SAVED = new HashMap<>();
    private static final Map<UUID, ClientInfo> CLIENT_INFO = new HashMap<>();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Map<String, double[]> offsets = new HashMap<>();
    private static boolean offsetsLoaded;

    public record ClientInfo(List<String> packs, List<String> scenes, Map<String, String> professions, List<String> warnings,
                                     Map<String, double[]> seats) {
    }

    private SceneServer() {
    }

    public static void init() {
        SceneNet.init();
        TickEvent.SERVER_POST.register(SceneServer::tick);
        PlayerEvent.PLAYER_JOIN.register(p -> sync(p.getServer()));
        PlayerEvent.PLAYER_QUIT.register(p -> {
            CLIENT_INFO.remove(p.getUUID());
            Scene s = BY_PLAYER.get(p.getUUID());
            if (s != null) stop(p.getServer(), s, null);
        });
        InteractionEvent.INTERACT_ENTITY.register((player, entity, hand) -> {
            if (hand != InteractionHand.MAIN_HAND) return EventResult.pass();
            if (!(player instanceof ServerPlayer sp)) {
                // client side: suppress the swing/use only if it would be our trigger
                return isTrigger(player.isShiftKeyDown(), player.getMainHandItem()) && isCandidate(entity)
                        ? EventResult.interruptFalse() : EventResult.pass();
            }
            if (!ToiConfig.get().bedrockScenesEnabled) return EventResult.pass();
            if (!isCandidate(entity)) return EventResult.pass();
            Scene active = BY_PLAYER.get(sp.getUUID());
            if (active != null && active.villagerId == entity.getId() && sp.isShiftKeyDown()) {
                stop(sp.getServer(), active, sp);
                return EventResult.interruptFalse();
            }
            if (!isTrigger(sp.isShiftKeyDown(), sp.getMainHandItem())) return EventResult.pass();
            if (active != null) stop(sp.getServer(), active, null);
            String error = start(sp, (LivingEntity) entity, null);
            if (error != null) sp.sendSystemMessage(Component.literal(error));
            return EventResult.interruptFalse();
        });
    }

    private static boolean isTrigger(boolean shift, net.minecraft.world.item.ItemStack stack) {
        if (!shift || stack.isEmpty()) return false;
        ResourceLocation want = ResourceLocation.tryParse(ToiConfig.get().bedrockSceneTriggerItem == null
                ? "minecraft:emerald" : ToiConfig.get().bedrockSceneTriggerItem.trim());
        return want != null && BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(want);
    }

    private static boolean isCandidate(Entity entity) {
        return entity instanceof VillagerEntityMCA || entity instanceof CompanionEntity;
    }

    /** Strict adult-only rule, same as body shapes: never babies, children, toddlers or teens. */
    public static boolean isAdultTarget(Entity entity) {
        if (!(entity instanceof LivingEntity living) || living.isBaby() || !living.isAlive()) return false;
        if (entity instanceof CompanionEntity) return CompanionShapeEligibility.isShapeable(entity);
        if (entity instanceof VillagerLike<?> villager) return villager.getAgeState() == AgeState.ADULT;
        return false;
    }

    public static String professionOf(LivingEntity entity) {
        if (entity instanceof VillagerEntityMCA v) {
            ResourceLocation id = v.getProfessionId();
            return id == null ? "none" : id.getPath();
        }
        return "none";
    }

    public static Scene sceneOf(ServerPlayer player) {
        return BY_PLAYER.get(player.getUUID());
    }

    public static List<String> scenesFor(ServerPlayer player) {
        ClientInfo info = CLIENT_INFO.get(player.getUUID());
        if (info != null && !info.scenes().isEmpty()) return info.scenes();
        return DEFAULT_SCENES;
    }

    public static ClientInfo infoFor(ServerPlayer player) {
        return CLIENT_INFO.get(player.getUUID());
    }

    public static void receiveInfo(ServerPlayer player, String json) {
        try {
            JsonObject o = GSON.fromJson(json, JsonObject.class);
            List<String> packs = strings(o.get("packs"));
            List<String> scenes = strings(o.get("scenes"));
            List<String> warnings = strings(o.get("warnings"));
            Map<String, String> prof = new HashMap<>();
            if (o.has("professions") && o.get("professions").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("professions").entrySet()) {
                    prof.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue().getAsString());
                }
            }
            Map<String, double[]> seats = new HashMap<>();
            if (o.has("seats") && o.get("seats").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("seats").entrySet()) {
                    if (!e.getValue().isJsonArray() || e.getValue().getAsJsonArray().size() < 3) continue;
                    JsonArray a = e.getValue().getAsJsonArray();
                    seats.put(e.getKey(), new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()});
                }
            }
            CLIENT_INFO.put(player.getUUID(), new ClientInfo(packs, scenes, prof, warnings, seats));
        } catch (Exception e) {
            TradeOfImmersion.LOGGER.warn("[tradeofimmersion] bad scene info from {}", player.getGameProfile().getName());
        }
    }

    private static List<String> strings(JsonElement e) {
        List<String> out = new ArrayList<>();
        if (e != null && e.isJsonArray()) for (JsonElement x : e.getAsJsonArray()) out.add(x.getAsString());
        return out;
    }

    public static String defaultScene(ServerPlayer player, LivingEntity target) {
        String prof = professionOf(target);
        ClientInfo info = CLIENT_INFO.get(player.getUUID());
        if (info != null) {
            String s = info.professions().get(prof);
            if (s == null && prof.equals("stone_mason")) s = info.professions().get("mason");
            if (s != null) return s;
        }
        String s = DEFAULT_PROFESSIONS.get(prof);
        if (s != null) return s;
        List<String> all = scenesFor(player);
        return all.isEmpty() ? "fuck_1" : all.get(0);
    }

    /** Starts a scene. Returns an error message, or null on success. */
    public static String start(ServerPlayer player, LivingEntity target, String sceneId) {
        if (!ToiConfig.get().bedrockScenesEnabled) return "Bedrock scenes are disabled in config/tradeofimmersion.json.";
        if (!isAdultTarget(target)) return "Scenes only work with adult villagers and adult female companions.";
        if (target == player) return "Pick a villager or companion.";
        if (player.distanceToSqr(target) > 8 * 8) return "Too far away.";
        for (Scene s : BY_PLAYER.values()) {
            if (s.villagerId == target.getId()) return "That villager is already in a scene.";
        }
        Scene old = BY_PLAYER.remove(player.getUUID());
        if (old != null) release(player.getServer(), old);
        if (sceneId == null || sceneId.isBlank()) sceneId = defaultScene(player, target);
        if (!scenesFor(player).contains(sceneId)) return "Unknown scene " + sceneId + ". Use /toi scene list.";

        Scene s = new Scene();
        s.villagerId = target.getId();
        s.villagerUuid = target.getUUID();
        s.playerUuid = player.getUUID();
        s.sceneId = sceneId;
        s.x = target.getX();
        s.y = target.getY();
        s.z = target.getZ();
        s.yaw = target.yBodyRot;
        s.startTick = target.level().getGameTime();
        s.dimension = target.level().dimension().location().toString();
        BY_PLAYER.put(player.getUUID(), s);
        freeze(target);
        freeze(player);
        anchor(player.getServer(), s);
        sync(player.getServer());
        player.sendSystemMessage(Component.literal("Scene " + sceneId + " started. Shift + right-click the villager, sneak, or /toi scene stop to end; /toi scene next to switch."));
        return null;
    }

    public static String cycle(ServerPlayer player, int dir) {
        Scene s = BY_PLAYER.get(player.getUUID());
        if (s == null) return "You are not in a scene.";
        List<String> all = scenesFor(player);
        int i = all.indexOf(s.sceneId);
        if (i < 0) i = 0;
        s.sceneId = all.get(Math.floorMod(i + dir, all.size()));
        s.startTick = player.level().getGameTime();
        sync(player.getServer());
        return null;
    }

    public static boolean stopFor(ServerPlayer player) {
        Scene s = BY_PLAYER.get(player.getUUID());
        if (s == null) return false;
        stop(player.getServer(), s, player);
        return true;
    }

    private static void stop(MinecraftServer server, Scene s, ServerPlayer notify) {
        BY_PLAYER.remove(s.playerUuid);
        release(server, s);
        sync(server);
        if (notify != null) notify.sendSystemMessage(Component.literal("Scene stopped."));
    }

    private static void freeze(LivingEntity e) {
        if (SAVED.containsKey(e.getId())) return;
        Saved sv = new Saved();
        sv.noGravity = e.isNoGravity();
        sv.noPhysics = e.noPhysics;
        e.noPhysics = true;
        sv.pos = e.position();
        sv.yRot = e.getYRot();
        sv.bodyRot = e.yBodyRot;
        sv.headRot = e.yHeadRot;
        if (e instanceof Mob mob) {
            sv.noAi = mob.isNoAi();
            mob.setNoAi(true);
            mob.getNavigation().stop();
        }
        e.setNoGravity(true);
        SAVED.put(e.getId(), sv);
    }

    private static void release(MinecraftServer server, Scene s) {
        Entity v = find(server, s.villagerUuid);
        ServerPlayer p = server.getPlayerList().getPlayer(s.playerUuid);
        restore(v);
        if (p != null) {
            restore(p);
            Saved sv = null;
            p.setDeltaMovement(Vec3.ZERO);
        }
    }

    private static void restore(Entity e) {
        if (e == null) return;
        Saved sv = SAVED.remove(e.getId());
        if (sv == null) return;
        e.setNoGravity(sv.noGravity);
        e.noPhysics = sv.noPhysics;
        if (e instanceof Mob mob) mob.setNoAi(sv.noAi);
    }

    private static Entity find(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity e = level.getEntity(id);
            if (e != null) return e;
        }
        return null;
    }

    private static void anchor(MinecraftServer server, Scene s) {
        Entity v = find(server, s.villagerUuid);
        ServerPlayer p = server.getPlayerList().getPlayer(s.playerUuid);
        if (!(v instanceof LivingEntity villager) || p == null) return;
        lock(villager, s.x, s.y, s.z, s.yaw);
        double[] seat = seatOffset(s);
        // seat is in the villager's Bedrock model space (blocks, -Z forward). Convert to world with the anchor yaw.
        double[] w = SceneMath.bedrockToWorldHorizontal(seat[0], seat[2], s.yaw);
        double[] off = offset(s.sceneId);
        double[] wo = SceneMath.bedrockToWorldHorizontal(off[0], off[2], s.yaw);
        double px = s.x + w[0] + wo[0];
        double py = s.y + seat[1] + off[1];
        double pz = s.z + w[1] + wo[1];
        float pyaw = (float) (s.yaw + off[3]);
        if (p.distanceToSqr(px, py, pz) > 1.0e-6 || Math.abs(p.getYRot() - pyaw) > 0.01f) {
            p.connection.teleport(px, py, pz, pyaw, 0f);
        }
        lock(p, px, py, pz, pyaw);
    }

    private static double[] seatOffset(Scene s) {
        // Seat reported by the client's pack (Bedrock rideable seat, blocks). Fallback: the pack's [0, 0.4, 0].
        for (ClientInfo info : CLIENT_INFO.values()) {
            double[] seat = info.seats().get(s.sceneId);
            if (seat != null) return seat;
        }
        return new double[]{0, 0.4, 0};
    }

    private static void lock(LivingEntity e, double x, double y, double z, float yaw) {
        e.setPos(x, y, z);
        e.setDeltaMovement(Vec3.ZERO);
        e.setYRot(yaw);
        e.yRotO = yaw;
        e.setYBodyRot(yaw);
        e.yBodyRotO = yaw;
        e.setYHeadRot(yaw);
        e.yHeadRotO = yaw;
        e.setXRot(0f);
        e.xRotO = 0f;
        e.fallDistance = 0f;
    }

    private static void tick(MinecraftServer server) {
        if (BY_PLAYER.isEmpty()) return;
        for (Scene s : new ArrayList<>(BY_PLAYER.values())) {
            ServerPlayer p = server.getPlayerList().getPlayer(s.playerUuid);
            Entity v = find(server, s.villagerUuid);
            if (p != null && !p.isShiftKeyDown()) s.sneakArmed = true;
            if (p == null || !(v instanceof LivingEntity villager) || !isAdultTarget(villager) || !p.isAlive()
                    || p.level() != v.level() || (s.sneakArmed && p.isShiftKeyDown())) {
                stop(server, s, p);
                continue;
            }
            anchor(server, s);
        }
    }

    // ------------------------------------------------------------ offsets

    private static Path offsetsPath() {
        return Platform.getConfigFolder().resolve(TradeOfImmersion.MOD_ID).resolve("bedrock-scene-offsets.json");
    }

    private static void loadOffsets() {
        if (offsetsLoaded) return;
        offsetsLoaded = true;
        Path p = offsetsPath();
        if (!Files.exists(p)) return;
        try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
            JsonObject o = GSON.fromJson(r, JsonObject.class);
            if (o == null) return;
            for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                JsonObject v = e.getValue().getAsJsonObject();
                offsets.put(e.getKey(), new double[]{d(v, "dx"), d(v, "dy"), d(v, "dz"), d(v, "dyaw")});
            }
        } catch (Exception e) {
            TradeOfImmersion.LOGGER.warn("[tradeofimmersion] could not read {}", p, e);
        }
    }

    private static double d(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsDouble() : 0;
    }

    private static void saveOffsets() {
        Path p = offsetsPath();
        try {
            Files.createDirectories(p.getParent());
            JsonObject o = new JsonObject();
            for (Map.Entry<String, double[]> e : offsets.entrySet()) {
                JsonObject v = new JsonObject();
                v.addProperty("dx", e.getValue()[0]);
                v.addProperty("dy", e.getValue()[1]);
                v.addProperty("dz", e.getValue()[2]);
                v.addProperty("dyaw", e.getValue()[3]);
                o.add(e.getKey(), v);
            }
            try (Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
                GSON.toJson(o, w);
            }
        } catch (Exception e) {
            TradeOfImmersion.LOGGER.warn("[tradeofimmersion] could not write {}", p, e);
        }
    }

    public static double[] offset(String scene) {
        loadOffsets();
        return offsets.getOrDefault(scene, new double[]{0, 0, 0, 0});
    }

    public static void setOffset(String scene, double dx, double dy, double dz, double dyaw, MinecraftServer server) {
        loadOffsets();
        offsets.put(scene, new double[]{dx, dy, dz, dyaw});
        saveOffsets();
        sync(server);
    }

    public static void resetOffset(String scene, MinecraftServer server) {
        loadOffsets();
        offsets.remove(scene);
        saveOffsets();
        sync(server);
    }

    public static void sync(MinecraftServer server) {
        if (server == null) return;
        loadOffsets();
        JsonObject root = new JsonObject();
        JsonArray arr = new JsonArray();
        for (Scene s : BY_PLAYER.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("villager", s.villagerId);
            o.addProperty("villagerUuid", s.villagerUuid.toString());
            o.addProperty("player", s.playerUuid.toString());
            o.addProperty("scene", s.sceneId);
            o.addProperty("x", s.x);
            o.addProperty("y", s.y);
            o.addProperty("z", s.z);
            o.addProperty("yaw", s.yaw);
            o.addProperty("start", s.startTick);
            double[] off = offset(s.sceneId);
            o.addProperty("dx", off[0]);
            o.addProperty("dy", off[1]);
            o.addProperty("dz", off[2]);
            o.addProperty("dyaw", off[3]);
            arr.add(o);
        }
        root.add("scenes", arr);
        String json = GSON.toJson(root);
        for (ServerPlayer p : server.getPlayerList().getPlayers()) SceneNet.sendState(p, json);
    }
}
