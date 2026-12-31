package dev.yucktheslime.tradeofimmersion.voice;

import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend;
import dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.util.QuietLog;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * NPC voice, fetched by the Minecraft server: when an NPC says a line and {@code voiceEnabled} is on, the server
 * asks Kagrenac's speak.php for the WAV (through kagrenacBaseUrl with the server's own token, so it also works for
 * a hosted server talking to Kagrenac through a tunnel) and streams it in chunks to the players near the NPC. The
 * client plays it from the NPC's position unless its own {@code voicePlay} is off. Players need no URL or token.
 */
public final class VoiceSync {
    private static final int CHUNK = 30_000;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PENDING = 4;
    private static final AtomicInteger PENDING = new AtomicInteger();
    private static final AtomicInteger CLIP_IDS = new AtomicInteger();
    private static final long DEDUPE_MS = 2_000;
    private static final Object DEDUPE_LOCK = new Object();
    private static int lastDedupeEntity = -1;
    private static int lastDedupeHash;
    private static long lastDedupeAt;
    private static volatile String lastStatus = "no line voiced yet";

    /** One piece of a WAV clip for the entity; the client plays the clip when all {@code total} pieces arrived. */
    public record VoiceChunkPayload(int entityId, int clipId, int index, int total, boolean villager, float pitch, byte[] data)
            implements CustomPacketPayload {
        public static final Type<VoiceChunkPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TradeOfImmersion.MOD_ID, "npc_voice"));
        public static final StreamCodec<RegistryFriendlyByteBuf, VoiceChunkPayload> CODEC = StreamCodec.of((buf, p) -> {
            buf.writeVarInt(p.entityId());
            buf.writeVarInt(p.clipId());
            buf.writeVarInt(p.index());
            buf.writeVarInt(p.total());
            buf.writeBoolean(p.villager());
            buf.writeFloat(p.pitch());
            buf.writeByteArray(p.data());
        }, buf -> new VoiceChunkPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
                buf.readFloat(), buf.readByteArray(CHUNK)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Sent as soon as the server decides it will voice a line, so the client can skip MCA's TTS before
     * the WAV chunks arrive. Must go out before MCA's {@code VillagerMessage}.
     */
    public record VoiceImminentPayload(int entityId, UUID speaker, int clipId, String key) implements CustomPacketPayload {
        public static final Type<VoiceImminentPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TradeOfImmersion.MOD_ID, "npc_voice_imminent"));
        public static final StreamCodec<RegistryFriendlyByteBuf, VoiceImminentPayload> CODEC = StreamCodec.of((buf, p) -> {
            buf.writeVarInt(p.entityId());
            buf.writeUUID(p.speaker());
            buf.writeVarInt(p.clipId());
            buf.writeUtf(p.key(), 4096);
        }, buf -> new VoiceImminentPayload(buf.readVarInt(), buf.readUUID(), buf.readVarInt(), buf.readUtf(4096)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record VoiceFailedPayload(int clipId) implements CustomPacketPayload {
        public static final Type<VoiceFailedPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TradeOfImmersion.MOD_ID, "npc_voice_failed"));
        public static final StreamCodec<RegistryFriendlyByteBuf, VoiceFailedPayload> CODEC =
                StreamCodec.of((buf, p) -> buf.writeVarInt(p.clipId()), buf -> new VoiceFailedPayload(buf.readVarInt()));
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private VoiceSync() {
    }

    public static void init() {
        if (Platform.getEnvironment() == Env.CLIENT) {
            NetworkManager.registerReceiver(NetworkManager.s2c(), VoiceChunkPayload.TYPE, VoiceChunkPayload.CODEC,
                    (payload, ctx) -> ctx.queue(() -> dev.yucktheslime.tradeofimmersion.client.voice.VoiceClient.onChunk(payload)));
            NetworkManager.registerReceiver(NetworkManager.s2c(), VoiceImminentPayload.TYPE, VoiceImminentPayload.CODEC,
                    (payload, ctx) -> ctx.queue(() -> dev.yucktheslime.tradeofimmersion.client.voice.VoiceClient.onImminent(payload)));
            NetworkManager.registerReceiver(NetworkManager.s2c(), VoiceFailedPayload.TYPE, VoiceFailedPayload.CODEC,
                    (payload, ctx) -> ctx.queue(() -> dev.yucktheslime.tradeofimmersion.client.voice.VoiceClient.onFailed(payload)));
        } else {
            NetworkManager.registerS2CPayloadType(VoiceFailedPayload.TYPE, VoiceFailedPayload.CODEC);
            NetworkManager.registerS2CPayloadType(VoiceChunkPayload.TYPE, VoiceChunkPayload.CODEC);
            NetworkManager.registerS2CPayloadType(VoiceImminentPayload.TYPE, VoiceImminentPayload.CODEC);
        }
    }

    public static String status() {
        return lastStatus;
    }

    /** {@code speaker} said {@code text}: voice it for nearby players if voice is on. Server thread; never blocks. */
    public static void spoke(Entity speaker, String npcId, String text, String parentRequestId, String voiceHint) {
        spoke(speaker, npcId, text, parentRequestId, voiceHint, VoiceLineKey.literal(text));
    }

    public static void spoke(Entity speaker, String npcId, String text, String parentRequestId, String voiceHint, String key) {
        ToiConfig cfg = ToiConfig.get();
        if (dev.yucktheslime.tradeofimmersion.security.SensitiveData.contains(text)) return;
        if (!cfg.voiceEnabled || text == null || text.isBlank() || !(speaker.level() instanceof ServerLevel level)) return;
        boolean villager = npcId != null && npcId.startsWith("v-");
        if (villager && !cfg.voiceVillagers) return;
        KagrenacBackend k = KagrenacWorld.kagrenac();
        if (k == null || !k.has("speak")) return;
        List<ServerPlayer> near = nearby(level, speaker);
        if (near.isEmpty()) return;
        if (PENDING.get() >= MAX_PENDING) {
            lastStatus = "skipped a line (" + MAX_PENDING + " voice requests already waiting)";
            return;
        }
        String line = text.replaceAll("\\s+", " ").trim();
        if (line.length() > 1000) line = line.substring(0, 1000);
        if (duplicate(speaker.getId(), line)) return;
        // Tell clients first, so MCA's VillagerMessage (sent after this returns) does not start MCA's TTS.
        int clip = CLIP_IDS.incrementAndGet();
        if (key == null || key.length() > 4096) return;
        NetworkManager.sendToPlayers(near, new VoiceImminentPayload(speaker.getId(), speaker.getUUID(), clip, key));
        PENDING.incrementAndGet();
        MinecraftServer srv = level.getServer();
        int entityId = speaker.getId();
        UUID speakerUuid = speaker.getUUID();
        long started = System.currentTimeMillis();
        String npcName = speaker.getName().getString();
        k.speak(line, npcId, npcName, parentRequestId, voiceHint).whenComplete((speech, err) -> {
            PENDING.decrementAndGet();
            if (err != null) {
                Throwable c = err.getCause() != null ? err.getCause() : err;
                lastStatus = "voice failed: " + (c.getMessage() != null ? c.getMessage() : c.getClass().getSimpleName());
                QuietLog.warn("npc-voice", "NPC voice failed: {}", c.toString());
                srv.execute(() -> failed(level, near, clip));
                return;
            }
            srv.execute(() -> send(level, near, entityId, speakerUuid, clip, villager, speech.wav(), speech.pitch(), System.currentTimeMillis() - started));
        });
    }

    private static boolean duplicate(int entityId, String line) {
        int hash = line.hashCode();
        long now = System.currentTimeMillis();
        synchronized (DEDUPE_LOCK) {
            if (lastDedupeEntity == entityId && lastDedupeHash == hash && now - lastDedupeAt < DEDUPE_MS) return true;
            lastDedupeEntity = entityId;
            lastDedupeHash = hash;
            lastDedupeAt = now;
            return false;
        }
    }

    private static List<ServerPlayer> nearby(ServerLevel level, Entity speaker) {
        double r = ToiConfig.get().voiceRange + 8;
        return level.players().stream().filter(pl -> pl.distanceToSqr(speaker) < r * r).toList();
    }

    private static void failed(ServerLevel level, List<ServerPlayer> original, int clip) {
        var recipients = original.stream().filter(p -> p.level() == level && !p.isRemoved()).toList();
        if (!recipients.isEmpty()) NetworkManager.sendToPlayers(recipients, new VoiceFailedPayload(clip));
    }

    private static void send(ServerLevel level, List<ServerPlayer> original, int entityId, UUID uuid, int clip, boolean villager, byte[] wav, float pitch, long fetchMs) {
        Entity e = level.getEntity(entityId);
        if (e == null || !uuid.equals(e.getUUID()) || wav == null || wav.length == 0 || wav.length > MAX_BYTES || fetchMs >= 15_000) {
            failed(level, original, clip);
            return;
        }
        List<ServerPlayer> near = nearby(level, e).stream().filter(original::contains).toList();
        if (near.isEmpty()) { failed(level, original, clip); return; }
        int total = (wav.length + CHUNK - 1) / CHUNK;
        for (int i = 0; i < total; i++) {
            byte[] part = Arrays.copyOfRange(wav, i * CHUNK, Math.min(wav.length, (i + 1) * CHUNK));
            NetworkManager.sendToPlayers(near, new VoiceChunkPayload(entityId, clip, i, total, villager, pitch, part));
        }
        lastStatus = "voiced " + e.getName().getString() + ": " + wav.length + " bytes to " + near.size() + " player(s), fetched in " + fetchMs + " ms";
        TradeOfImmersion.LOGGER.debug("NPC voice: {}", lastStatus);
    }
}
