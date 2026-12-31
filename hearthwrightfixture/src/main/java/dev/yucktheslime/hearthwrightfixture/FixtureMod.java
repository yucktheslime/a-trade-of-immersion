package dev.yucktheslime.hearthwrightfixture;

import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import dev.yucktheslime.tradeofimmersion.platform.FakePlayers;
import dev.yucktheslime.tradeofimmersion.villager.VillagerScene;
import dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Kind;
import io.github.manasmods.tensura.network.c2s.RequestNamingMenuPacket;
import io.github.manasmods.tensura.network.c2s.RequestNamingKeyPacket;
import io.github.manasmods.tensura.entity.monster.GoblinEntity;
import io.github.manasmods.tensura.storage.TensuraStorages;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import java.util.*;

@Mod("hearthwright_toi_fixture")
public final class FixtureMod {
    static final UUID SUBJECT=new UUID(0,201), VISIBLE=new UUID(0,202), OCCLUDED=new UUID(0,203), FAR=new UUID(0,204);
    public FixtureMod() {
        if (Boolean.getBoolean("toi.native.producer.fixture")) NeoForge.EVENT_BUS.addListener(this::commands);
    }
    private void commands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("toi_integration_fixture").requires(s->s.hasPermission(4))
            .then(Commands.literal("record").executes(c->runChecked(c.getSource(),false)))
            .then(Commands.literal("verify").executes(c->runChecked(c.getSource(),true))));
    }
    static void check(boolean ok,String label) { if(!ok) throw new IllegalStateException("FAIL NATIVE_PRODUCER "+label); }
    static LivingEntity entity(CommandSourceStack s,UUID id) {
        var e=s.getLevel().getEntity(id);check(e instanceof LivingEntity,"missing actual entity "+id);
        return (LivingEntity)e;
    }
    static void prompt(CommandSourceStack s,UUID npc,boolean expected) {
        var snap=VillagerScene.snapshot((VillagerEntityMCA)entity(s,npc),"Who named FixtureGork?");
        var ctx=new LinkedHashMap<String,String>();snap.context(ctx);
        check(ctx.containsKey("integration_memory"),"context key");
        check(ctx.get("integration_memory").contains("FixtureNamer")==expected,"witness actor context "+npc);
        check(snap.prompt().contains("FixtureGork")==expected,"witness actor prompt "+npc);
    }
    static int runChecked(CommandSourceStack s,boolean verify) {
        try { return run(s,verify); }
        catch (RuntimeException | LinkageError ex) { System.err.println("FAIL NATIVE_PRODUCER phase="+verify);ex.printStackTrace();throw ex; }
    }
    static int run(CommandSourceStack s,boolean verify) {
        var subject=(GoblinEntity)entity(s,SUBJECT);
        var memory=NpcMemoryStore.get();
        var namer=FakePlayers.get(s.getLevel(),new UUID(0,205),"FixtureNamer");
        namer.setPos(9.5,100,8);
        if(!verify) {
            check(subject.getCurrentEvolutionState()==0,"native starting Goblin");
            check(TensuraStorages.getExistenceFrom(subject).getName()==null,"native unnamed initial state");
            // Legitimate creative mode on synthetic server player. Invoke the real native method,
            // including its canName, Architectury cancellation, storage, tame/reward paths.
            namer.setGameMode(GameType.CREATIVE);
            check(namer.isCreative() && namer.hasInfiniteMaterials(),"creative actor");
            check(RequestNamingKeyPacket.canName(namer,subject),"native eligibility");
            RequestNamingMenuPacket.name(subject,namer,RequestNamingMenuPacket.NamingType.LOW,"FixtureGork");
            check("FixtureGork".equals(TensuraStorages.getExistenceFrom(subject).getName()),"actual naming commit");
            check(namer.getUUID().equals(TensuraStorages.getExistenceFrom(subject).getPermanentOwner()),"native owner");
            // This attempt is rejected by native already-named guard: must log nothing new.
            RequestNamingMenuPacket.name(subject,namer,RequestNamingMenuPacket.NamingType.LOW,"FixtureRejected");
            check("FixtureGork".equals(TensuraStorages.getExistenceFrom(subject).getName()),"native reject reused name");
            // If naming already evolved him, this is a native no-op; otherwise it actually evolves.
            subject.evolve();
            subject.evolve();
            check(subject.isHobgoblin() && subject.getCurrentEvolutionState()==1,"actual native evolved form");
        }
        var records=memory.recallIntegration(VISIBLE,"FixtureGork",24);
        check(records.size()==2,"exactly two legitimate native records "+records);
        var n=records.stream().map(x->x.fact()).filter(x->x.kind()==Kind.NAMED).findFirst().orElseThrow();
        var e=records.stream().map(x->x.fact()).filter(x->x.kind()==Kind.EVOLVED).findFirst().orElseThrow();
        check(n.subjectId().equals(SUBJECT) && n.actorId().equals(namer.getUUID()) && n.actorName().equals("FixtureNamer")
            && n.currentName().equals("FixtureGork") && n.previousRace().equals("tensura:goblin"),"actual naming actor and before");
        check(e.subjectId().equals(SUBJECT) && e.previousRace().equals("tensura:goblin")
            && e.currentRace().equals("tensura:hobgoblin") && e.actorId()==null,"exact same native UUID evolution");
        check(memory.recallIntegration(OCCLUDED,"FixtureGork",24).isEmpty() && memory.recallIntegration(FAR,"FixtureGork",24).isEmpty(),"occluded and far controls");
        prompt(s,VISIBLE,true);prompt(s,OCCLUDED,false);prompt(s,FAR,false);
        s.sendSuccess(()->Component.literal(verify?"PASS_INTEGRATION_RESTART":"PASS_INTEGRATION_RECORD"),false);
        return 1;
    }
}
