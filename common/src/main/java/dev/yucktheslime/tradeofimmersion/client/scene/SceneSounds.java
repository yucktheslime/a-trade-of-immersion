package dev.yucktheslime.tradeofimmersion.client.scene;

import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockAnimation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;

import java.util.HashMap;
import java.util.Map;

/**
 * Plays the scene timelines: heart particles at the animated {@code heart} bone and the scene sounds.
 * Pack OGG files are not streamed (that needs resource-pack registration); vanilla stand-ins are used,
 * and every failure is swallowed so a missing sound can never crash the client.
 */
public final class SceneSounds {
    private static final Map<Integer, float[]> LAST = new HashMap<>();

    private SceneSounds() {
    }

    public static void clear() {
        LAST.clear();
    }

    public static void resetTimelines() {
        LAST.clear();
    }

    public static void tick() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return;
            for (var entry : snapshot()) {
                ClientScenes.Active a = entry;
                Entity villager = mc.level.getEntity(a.villagerId);
                if (villager == null || !ClientScenes.isAdultClient(villager)) continue;
                float now = ClientScenes.seconds(a, 0f);
                float[] last = LAST.get(a.villagerId);
                float prev = last == null ? -0.001f : last[0];
                if (now < prev) prev = -0.001f; // scene restarted / cycled
                BedrockAnimation va = ClientScenes.villagerAnimation(a);
                BedrockAnimation pa = ClientScenes.playerAnimation(a);
                if (va != null) fire(mc, a, villager, va, prev, now, true);
                if (pa != null) fire(mc, a, villager, pa, prev, now, false);
                LAST.put(a.villagerId, new float[]{now});
            }
        } catch (Throwable t) {
            TradeOfImmersion.LOGGER.debug("[tradeofimmersion] scene sound tick failed", t);
        }
    }

    private static java.util.List<ClientScenes.Active> snapshot() {
        java.util.List<ClientScenes.Active> out = new java.util.ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return out;
        for (Entity e : mc.level.entitiesForRendering()) {
            ClientScenes.Active a = ClientScenes.forVillager(e);
            if (a != null) out.add(a);
        }
        return out;
    }

    private static void fire(Minecraft mc, ClientScenes.Active a, Entity villager, BedrockAnimation anim,
                             float prev, float now, boolean villagerSide) {
        float len = anim.length();
        if (len <= 0f) return;
        // iterate loop cycles crossed between prev and now
        int firstLoop = (int) Math.floor(Math.max(prev, 0f) / len);
        int lastLoop = (int) Math.floor(now / len);
        for (int loop = firstLoop; loop <= lastLoop && loop < firstLoop + 3; loop++) {
            float base = anim.loop ? loop * len : 0f;
            if (!anim.loop && loop > 0) break;
            if (villagerSide && ToiConfig.get().bedrockSceneParticles) {
                for (BedrockAnimation.TimelineEvent ev : anim.particles) {
                    float t = base + ev.time();
                    if (t > prev && t <= now) heart(mc, a, villager, anim, ev.time());
                }
            }
            if (ToiConfig.get().bedrockScenePackSounds) {
                for (BedrockAnimation.TimelineEvent ev : anim.sounds) {
                    float t = base + ev.time();
                    if (t > prev && t <= now) sound(mc, villager, ev.effect());
                }
            }
        }
    }

    private static void heart(Minecraft mc, ClientScenes.Active a, Entity villager, BedrockAnimation anim, float time) {
        try {
            double x = villager.getX();
            double y = villager.getY() + 1.6;
            double z = villager.getZ();
            Map<String, BedrockAnimation.BonePose> pose = anim.sample(time);
            BedrockAnimation.BonePose heart = pose.get("heart");
            if (heart != null) {
                // heart bone is a root bone; its position is the locator in Bedrock pixels (Y up, -Z forward)
                double[] w = dev.yucktheslime.tradeofimmersion.scene.SceneMath.bedrockToWorldHorizontal(
                        heart.position[0] / 16.0, heart.position[2] / 16.0, a.yaw);
                x = a.x + w[0];
                y = a.y + heart.position[1] / 16.0;
                z = a.z + w[1];
            }
            mc.level.addParticle(ParticleTypes.HEART, x, y, z, 0, 0.05, 0);
        } catch (Throwable ignored) {
        }
    }

    private static void sound(Minecraft mc, Entity villager, String effect) {
        try {
            if (effect == null) return;
            // The pack maps "fuck" to Bedrock's mob.villager.hit; "slap"/"slap2" are player slap effects.
            var sound = switch (effect) {
                case "slap", "slap2" -> SoundEvents.WOOL_HIT;
                case "fuck", "fuck2" -> SoundEvents.VILLAGER_HURT;
                default -> SoundEvents.VILLAGER_AMBIENT;
            };
            mc.getSoundManager().play(new SimpleSoundInstance(sound, SoundSource.NEUTRAL, 0.6f, 1.0f,
                    SoundInstance.createUnseededRandom(), villager.getX(), villager.getY(), villager.getZ()));
        } catch (Throwable ignored) {
        }
    }
}
