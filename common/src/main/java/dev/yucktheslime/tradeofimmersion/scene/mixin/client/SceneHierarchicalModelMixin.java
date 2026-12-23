package dev.yucktheslime.tradeofimmersion.scene.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.yucktheslime.tradeofimmersion.client.scene.ScenePose;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.Model;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Scene pose for vanilla humanoid/player models (HierarchicalModel declares renderToBuffer). */
@Mixin(HierarchicalModel.class)
public abstract class SceneHierarchicalModelMixin {
    @Inject(method = "renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V",
            at = @At("HEAD"), require = 0)
    private void toi$scenePose(PoseStack pose, VertexConsumer vertices, int light, int overlay, int color, CallbackInfo ci) {
        ScenePose.applyModel((Model) (Object) this);
    }
}
