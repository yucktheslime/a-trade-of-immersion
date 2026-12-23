package dev.yucktheslime.tradeofimmersion.scene;

import dev.architectury.networking.NetworkManager;
import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/** Server -> client messages for Bedrock-pack scenes. */
public final class SceneNet {
    /** Full snapshot of active scenes (sent on every change and on join). */
    public record StatePayload(String json) implements CustomPacketPayload {
        public static final Type<StatePayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TradeOfImmersion.MOD_ID, "scene_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, StatePayload> CODEC =
                StreamCodec.of((buf, p) -> buf.writeUtf(p.json(), 262144), buf -> new StatePayload(buf.readUtf(262144)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client-side instruction: reload packs, or show the pack list. */
    public record CommandPayload(String command) implements CustomPacketPayload {
        public static final Type<CommandPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TradeOfImmersion.MOD_ID, "scene_command"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CommandPayload> CODEC =
                StreamCodec.of((buf, p) -> buf.writeUtf(p.command(), 64), buf -> new CommandPayload(buf.readUtf(64)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client -> server: packs reloaded, here are the scenes and profession mapping this client has. */
    public record InfoPayload(String json) implements CustomPacketPayload {
        public static final Type<InfoPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(TradeOfImmersion.MOD_ID, "scene_info"));
        public static final StreamCodec<RegistryFriendlyByteBuf, InfoPayload> CODEC =
                StreamCodec.of((buf, p) -> buf.writeUtf(p.json(), 65536), buf -> new InfoPayload(buf.readUtf(65536)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public interface ClientHandler {
        void state(String json);

        void command(String command);
    }

    private static volatile ClientHandler clientHandler;

    private SceneNet() {
    }

    public static void setClientHandler(ClientHandler handler) {
        clientHandler = handler;
    }

    public static void init() {
        if (Platform.getEnvironment() == Env.CLIENT) {
            NetworkManager.registerReceiver(NetworkManager.s2c(), StatePayload.TYPE, StatePayload.CODEC,
                    (payload, ctx) -> ctx.queue(() -> {
                        ClientHandler h = clientHandler;
                        if (h != null) h.state(payload.json());
                    }));
            NetworkManager.registerReceiver(NetworkManager.s2c(), CommandPayload.TYPE, CommandPayload.CODEC,
                    (payload, ctx) -> ctx.queue(() -> {
                        ClientHandler h = clientHandler;
                        if (h != null) h.command(payload.command());
                    }));
            NetworkManager.registerReceiver(NetworkManager.c2s(), InfoPayload.TYPE, InfoPayload.CODEC,
                    (payload, ctx) -> ctx.queue(() -> {
                        if (ctx.getPlayer() instanceof ServerPlayer sp) SceneServer.receiveInfo(sp, payload.json());
                    }));
        } else {
            NetworkManager.registerS2CPayloadType(StatePayload.TYPE, StatePayload.CODEC);
            NetworkManager.registerS2CPayloadType(CommandPayload.TYPE, CommandPayload.CODEC);
            NetworkManager.registerReceiver(NetworkManager.c2s(), InfoPayload.TYPE, InfoPayload.CODEC,
                    (payload, ctx) -> ctx.queue(() -> {
                        if (ctx.getPlayer() instanceof ServerPlayer sp) SceneServer.receiveInfo(sp, payload.json());
                    }));
        }
    }

    public static void sendState(ServerPlayer player, String json) {
        try {
            NetworkManager.sendToPlayer(player, new StatePayload(json));
        } catch (Throwable ignored) {
            // client without the mod
        }
    }

    public static void sendCommand(ServerPlayer player, String command) {
        try {
            NetworkManager.sendToPlayer(player, new CommandPayload(command));
        } catch (Throwable ignored) {
        }
    }

    public static void sendInfo(String json) {
        try {
            NetworkManager.sendToServer(new InfoPayload(json));
        } catch (Throwable ignored) {
        }
    }

    static boolean unused(UUID u) {
        return u == null;
    }
}
