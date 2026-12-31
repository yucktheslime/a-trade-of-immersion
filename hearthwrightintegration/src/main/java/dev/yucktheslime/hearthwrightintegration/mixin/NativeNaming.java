package dev.yucktheslime.hearthwrightintegration.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.yucktheslime.hearthwrightintegration.GoblinWitnessAdapter;
import io.github.manasmods.tensura.network.c2s.RequestNamingMenuPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value=RequestNamingMenuPacket.class,remap=false)
abstract class NativeNaming {
    @WrapMethod(method="name(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/server/level/ServerPlayer;Lio/github/manasmods/tensura/network/c2s/RequestNamingMenuPacket$NamingType;Ljava/lang/String;)V")
    private static void toi$observeName(LivingEntity target,ServerPlayer actor,RequestNamingMenuPacket.NamingType type,String proposed,Operation<Void> original) {
        var ticket=actor==null?null:GoblinWitnessAdapter.capture(target,actor);
        original.call(target,actor,type,proposed);
        GoblinWitnessAdapter.named(ticket,target,actor);
    }
}
