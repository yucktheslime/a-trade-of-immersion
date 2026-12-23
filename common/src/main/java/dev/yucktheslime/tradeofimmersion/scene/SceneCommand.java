package dev.yucktheslime.tradeofimmersion.scene;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.yucktheslime.tradeofimmersion.entity.CompanionEntity;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** {@code /toi scene ...} */
public final class SceneCommand {
    private SceneCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("toi").requires(s -> s.hasPermission(2))
                .then(Commands.literal("scene")
                        .then(Commands.literal("list").executes(SceneCommand::list))
                        .then(Commands.literal("start")
                                .executes(c -> start(c, null))
                                .then(Commands.argument("scene_id", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                                c.getSource().getPlayer() != null ? SceneServer.scenesFor(c.getSource().getPlayer())
                                                        : SceneServer.DEFAULT_SCENES, b))
                                        .executes(c -> start(c, StringArgumentType.getString(c, "scene_id")))))
                        .then(Commands.literal("next").executes(c -> cycle(c, 1)))
                        .then(Commands.literal("prev").executes(c -> cycle(c, -1)))
                        .then(Commands.literal("stop").executes(SceneCommand::stop))
                        .then(Commands.literal("offset")
                                .then(Commands.literal("reset").executes(SceneCommand::resetOffset))
                                .then(Commands.argument("dx", DoubleArgumentType.doubleArg(-4, 4))
                                        .then(Commands.argument("dy", DoubleArgumentType.doubleArg(-4, 4))
                                                .then(Commands.argument("dz", DoubleArgumentType.doubleArg(-4, 4))
                                                        .executes(c -> offset(c, 0))
                                                        .then(Commands.argument("dyaw", DoubleArgumentType.doubleArg(-180, 180))
                                                                .executes(c -> offset(c, DoubleArgumentType.getDouble(c, "dyaw"))))))))
                        .then(Commands.literal("reload").executes(SceneCommand::reload))));
    }

    private static int fail(CommandSourceStack src, String msg) {
        src.sendFailure(Component.literal(msg));
        return 0;
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        ServerPlayer p = c.getSource().getPlayer();
        SceneServer.ClientInfo info = p == null ? null : SceneServer.infoFor(p);
        StringBuilder sb = new StringBuilder();
        if (info == null) {
            sb.append("No pack report from your client yet. ");
        } else {
            sb.append("Loaded packs: ").append(info.packs().isEmpty() ? "none" : String.join(", ", info.packs())).append(". ");
            if (!info.warnings().isEmpty()) sb.append("Warnings: ").append(String.join("; ", info.warnings())).append(". ");
        }
        List<String> scenes = p == null ? SceneServer.DEFAULT_SCENES : SceneServer.scenesFor(p);
        sb.append("Scenes: ").append(String.join(", ", scenes));
        if (p != null) {
            SceneServer.Scene s = SceneServer.sceneOf(p);
            if (s != null) {
                double[] o = SceneServer.offset(s.sceneId);
                sb.append(". Active: ").append(s.sceneId).append(String.format(" offset dx=%.3f dy=%.3f dz=%.3f dyaw=%.1f", o[0], o[1], o[2], o[3]));
            }
        }
        c.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static LivingEntity lookedAt(ServerPlayer p) {
        Vec3 eye = p.getEyePosition();
        Vec3 end = eye.add(p.getLookAngle().scale(8));
        AABB box = p.getBoundingBox().expandTowards(p.getLookAngle().scale(8)).inflate(1);
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(p, eye, end, box,
                e -> (e instanceof VillagerEntityMCA || e instanceof CompanionEntity) && e != p, 64);
        Entity e = hit == null ? null : hit.getEntity();
        return e instanceof LivingEntity le ? le : null;
    }

    private static int start(CommandContext<CommandSourceStack> c, String id) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) return fail(c.getSource(), "Players only.");
        LivingEntity target = lookedAt(p);
        if (target == null) return fail(c.getSource(), "Look at an adult MCA villager or companion within 8 blocks.");
        String err = SceneServer.start(p, target, id);
        return err == null ? 1 : fail(c.getSource(), err);
    }

    private static int cycle(CommandContext<CommandSourceStack> c, int dir) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) return fail(c.getSource(), "Players only.");
        String err = SceneServer.cycle(p, dir);
        if (err != null) return fail(c.getSource(), err);
        c.getSource().sendSuccess(() -> Component.literal("Scene: " + SceneServer.sceneOf(p).sceneId), false);
        return 1;
    }

    private static int stop(CommandContext<CommandSourceStack> c) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) return fail(c.getSource(), "Players only.");
        if (!SceneServer.stopFor(p)) return fail(c.getSource(), "You are not in a scene.");
        return 1;
    }

    private static int offset(CommandContext<CommandSourceStack> c, double dyaw) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) return fail(c.getSource(), "Players only.");
        SceneServer.Scene s = SceneServer.sceneOf(p);
        if (s == null) return fail(c.getSource(), "Start a scene first; the offset is saved per scene.");
        double dx = DoubleArgumentType.getDouble(c, "dx");
        double dy = DoubleArgumentType.getDouble(c, "dy");
        double dz = DoubleArgumentType.getDouble(c, "dz");
        SceneServer.setOffset(s.sceneId, dx, dy, dz, dyaw, p.getServer());
        String id = s.sceneId;
        c.getSource().sendSuccess(() -> Component.literal(String.format(
                "Offset for %s: dx=%.3f dy=%.3f dz=%.3f dyaw=%.1f (saved)", id, dx, dy, dz, dyaw)), false);
        return 1;
    }

    private static int resetOffset(CommandContext<CommandSourceStack> c) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) return fail(c.getSource(), "Players only.");
        SceneServer.Scene s = SceneServer.sceneOf(p);
        if (s == null) return fail(c.getSource(), "Start a scene first.");
        SceneServer.resetOffset(s.sceneId, p.getServer());
        c.getSource().sendSuccess(() -> Component.literal("Offset for " + s.sceneId + " reset."), false);
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> c) {
        ServerPlayer p = c.getSource().getPlayer();
        if (p == null) return fail(c.getSource(), "Players only.");
        SceneNet.sendCommand(p, "reload");
        c.getSource().sendSuccess(() -> Component.literal("Asked your client to rescan config/tradeofimmersion/packs/."), false);
        return 1;
    }
}
