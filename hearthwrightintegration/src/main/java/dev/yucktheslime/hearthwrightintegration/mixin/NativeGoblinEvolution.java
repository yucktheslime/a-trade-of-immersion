package dev.yucktheslime.hearthwrightintegration.mixin;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.yucktheslime.hearthwrightintegration.GoblinWitnessAdapter;
import io.github.manasmods.tensura.entity.monster.GoblinEntity;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value=GoblinEntity.class,remap=false)
abstract class NativeGoblinEvolution {
    @WrapMethod(method="evolve()V")
    private void toi$observeEvolution(Operation<Void> original) {
        GoblinEntity g=(GoblinEntity)(Object)this;
        var ticket=GoblinWitnessAdapter.capture(g,null);
        original.call();
        GoblinWitnessAdapter.evolved(ticket,g);
    }
}
