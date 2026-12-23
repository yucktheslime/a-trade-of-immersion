package dev.yucktheslime.tradeofimmersion.scene.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.yucktheslime.tradeofimmersion.client.scene.ScenePose;
import net.conczin.mca.client.model.PlayerEntityExtendedModel;
import net.minecraft.client.model.Model;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Scene pose for MCA player-extended models (companions with the MCA look; they override renderToBuffer). */
@Mixin(PlayerEntityExtendedModel.class)
public abstract class SceneMcaPlayerModelMixin {
    @Inject(method = "renderToBuffer", at = @At("HEAD"), require = 0)
    private void toi$scenePose(PoseStack pose, VertexConsumer vertices, int light, int overlay, int color, CallbackInfo ci) {
        ScenePose.applyModel((Model) (Object) this);
    }
}
