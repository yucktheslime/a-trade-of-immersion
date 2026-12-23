package dev.yucktheslime.tradeofimmersion.scene.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.yucktheslime.tradeofimmersion.client.scene.ScenePose;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Root-bone transform of a Bedrock scene, applied right after the model-space translation so the whole
 * entity (all layers and TOI body-shape meshes) moves together.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class SceneLivingRendererMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void toi$sceneBegin(LivingEntity entity, float yaw, float partialTick, PoseStack pose,
                                MultiBufferSource buffers, int light, CallbackInfo ci) {
        ScenePose.beginRender(entity, partialTick);
    }

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V", ordinal = 1, shift = At.Shift.AFTER))
    private void toi$sceneRoot(LivingEntity entity, float yaw, float partialTick, PoseStack pose,
                               MultiBufferSource buffers, int light, CallbackInfo ci) {
        ScenePose.applyRoot(entity, pose);
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void toi$sceneEnd(LivingEntity entity, float yaw, float partialTick, PoseStack pose,
                              MultiBufferSource buffers, int light, CallbackInfo ci) {
        ScenePose.endRender();
    }
}
