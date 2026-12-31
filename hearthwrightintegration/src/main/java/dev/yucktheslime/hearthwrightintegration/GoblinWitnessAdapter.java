package dev.yucktheslime.hearthwrightintegration;
import dev.yucktheslime.tradeofimmersion.integration.ModWorldIntegration;
import dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation;
import io.github.manasmods.tensura.entity.monster.GoblinEntity;
import io.github.manasmods.tensura.storage.TensuraStorages;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/** Only known native Goblin/Hobgoblin lineage; never infer on other types. */
public final class GoblinWitnessAdapter {
    private GoblinWitnessAdapter(){}
    private record State(String canonical,String committed,String race,int stage) {}
    public record Pending(ModWorldIntegration.Before ticket,String oldCommitted,int oldStage) {}
    private static State state(GoblinEntity g) {
        String committed=TensuraStorages.getExistenceFrom(g).getName();
        boolean hob=g.isHobgoblin();
        String actual=committed!=null&&!committed.isBlank()?committed:
            g.hasCustomName()?g.getCustomName().getString():hob?"Hobgoblin":"Goblin";
        return new State(actual,committed,hob?"tensura:hobgoblin":"tensura:goblin",g.getCurrentEvolutionState());
    }
    public static Pending capture(LivingEntity target,ServerPlayer actor) {
        if (!(target instanceof GoblinEntity g) || !(g.level() instanceof ServerLevel level)
            || !level.getServer().isSameThread()) return null;
        try {
            if (!ModWorldIntegration.registerSource(IntegrationMod.SOURCE,1)) return null;
            var s=state(g);
            return ModWorldIntegration.capture(IntegrationMod.SOURCE,g,actor,s.canonical,s.race,
                IntegrationObservation.Form.HUMANOID,true).map(t->new Pending(t,s.committed,s.stage)).orElse(null);
        } catch (RuntimeException | LinkageError ignored) { return null; }
    }
    public static void named(Pending p,LivingEntity target,ServerPlayer actor) {
        if (p==null || actor==null || !(target instanceof GoblinEntity g)) return;
        try {
            var s=state(g);
            // Native owner and *committed* name must match the actual naming player and display.
            // Never use the packet's proposed name; a denied operation has no changed committed state.
            if (s.committed==null || s.committed.isBlank()
                || s.committed.equals(p.oldCommitted) || !g.hasCustomName()
                || !s.committed.equals(g.getCustomName().getString())
                || !actor.getUUID().equals(TensuraStorages.getExistenceFrom(g).getPermanentOwner())) return;
            ModWorldIntegration.publish(p.ticket,IntegrationObservation.Kind.NAMED,g,actor,
                s.canonical,s.race,IntegrationObservation.Form.HUMANOID);
        } catch (RuntimeException | LinkageError ignored) { }
    }
    public static void evolved(Pending p,GoblinEntity g) {
        if (p==null) return;
        try {
            var s=state(g);
            if (p.oldStage!=0 || s.stage!=1 || !g.isHobgoblin()) return;
            ModWorldIntegration.publish(p.ticket,IntegrationObservation.Kind.EVOLVED,g,null,
                s.canonical,s.race,IntegrationObservation.Form.HUMANOID);
        } catch (RuntimeException | LinkageError ignored) { }
    }
}
