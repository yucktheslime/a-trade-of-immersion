package dev.yucktheslime.tradeofimmersion.neoforge.fixture;

import com.mojang.brigadier.CommandDispatcher;
import dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation;
import dev.yucktheslime.tradeofimmersion.integration.ModWorldIntegration;
import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import dev.yucktheslime.tradeofimmersion.platform.FakePlayers;
import dev.yucktheslime.tradeofimmersion.villager.VillagerScene;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Kind.*;
import static dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Form.*;

/** CI fixture only, deliberately not shipped in the production receiver branch. */
public final class NativeIntegrationFixture {
    private static final String SOURCE="tradeofimmersion";
    private static final UUID SUBJECT=new UUID(0,201), VISIBLE=new UUID(0,202), OCCLUDED=new UUID(0,203), FAR=new UUID(0,204);
    private NativeIntegrationFixture() {}
    public static void register(CommandDispatcher<CommandSourceStack> d) {
        if (!Boolean.getBoolean("toi.integration.fixture")) return;
        d.register(Commands.literal("toi_integration_fixture")
                .requires(s -> s.hasPermission(4))
                .then(Commands.literal("record").executes(c -> run(c.getSource(), false)))
                .then(Commands.literal("verify").executes(c -> run(c.getSource(), true))));
    }
    private static void check(boolean ok, String label) {
        if(!ok)throw new IllegalStateException("FAIL INTEGRATION_FIXTURE " + label);
    }
    private static LivingEntity entity(CommandSourceStack source, UUID id) {
        var e=source.getLevel().getEntity(id);
        check(e instanceof LivingEntity,"missing actual entity "+id);
        return (LivingEntity)e;
    }
    private static int count(UUID observer, String topic) {
        return NpcMemoryStore.get().recallIntegration(observer,topic,24).size();
    }
    private static String race(LivingEntity subject) {
        return subject.getTags().contains("fixture_ogre") ? "tensura:ogre" : "tensura:goblin";
    }
    private static String name(LivingEntity subject) { return subject.getName().getString(); }
    private static void checkPrompt(CommandSourceStack source, UUID npc, boolean expected) {
        var snapshot=VillagerScene.snapshot((VillagerEntityMCA)entity(source,npc),"Who named FixtureGork?");
        Map<String,String> ctx=new LinkedHashMap<>();
        snapshot.context(ctx);
        check(ctx.containsKey("integration_memory"),"context key for "+npc);
        check(ctx.get("integration_memory").contains("FixtureNamer")==expected,"actor scope in actual villager context "+ctx);
        check(snapshot.prompt().contains("FixtureGork")==expected,"witness scope in actual villager prompt "+npc);
    }
    private static int run(CommandSourceStack source, boolean verify) {
        check(ModWorldIntegration.registerSource(SOURCE,1),"explicit source handshake");
        check(!ModWorldIntegration.registerSource("untrusted_fixture",1),"reject unloaded and unallowlisted");
        check(!ModWorldIntegration.registerSource(SOURCE,2),"reject unsupported version");
        var memory=NpcMemoryStore.get();
        LivingEntity subject=entity(source,SUBJECT);
        var visible=entity(source,VISIBLE);
        var occluded=entity(source,OCCLUDED);
        var far=entity(source,FAR);
        ServerPlayer namer=FakePlayers.get(source.getLevel(),new UUID(0,205),"FixtureNamer");
        namer.setPos(9.5,100,8);
        if(!verify){
            check(!memory.integrationSpeechScoped(),"ordinary world speech unchanged before record");
            check(!ModWorldIntegration.capture("untrusted_fixture",subject,namer,name(subject),race(subject),BEAST,true).isPresent(),"reject unregistered source");
            var before=ModWorldIntegration.capture(SOURCE,subject,namer,name(subject),race(subject),BEAST,true).orElseThrow();
            // An actual server-side entity name mutation and same native UUID; fake player
            // fixture actor is synthetic, NOT evidence of Tensura's actual naming callback.
            subject.setCustomName(Component.literal("FixtureGork"));
            // This NPC arrives after capture, so it must never receive a record.
            far.setPos(10,100,8);
            check(ModWorldIntegration.publish(before,NAMED,subject,namer,name(subject),race(subject),BEAST)==1,"one naming witness");
            check(ModWorldIntegration.publish(before,NAMED,subject,namer,name(subject),race(subject),BEAST)==0,"one-use ticket");
            far.setPos(28,100,8);
            check(count(VISIBLE,"FixtureGork")==1,"visible witness");
            check(count(OCCLUDED,"FixtureGork")==0 && count(FAR,"FixtureGork")==0,"occluded plus arriving/far controls");
            checkPrompt(source,VISIBLE,true);checkPrompt(source,OCCLUDED,false);checkPrompt(source,FAR,false);
            var previous=ModWorldIntegration.capture(SOURCE,subject,null,name(subject),race(subject),BEAST,true).orElseThrow();
            // Real entity-owned fixture tag changes canonical race; adapter is intentionally a
            // synthetic producer, not an assertion of an installed Tensura evolution implementation.
            subject.addTag("fixture_ogre");
            check(ModWorldIntegration.publish(previous,EVOLVED,subject,null,name(subject),race(subject),HUMANOID)==1,
                    "one evolution witness");
        }
        check(subject.getUUID().equals(SUBJECT),"stable subject UUID");
        check(memory.integrationSpeechScoped(),"world scope barrier");
        var records=memory.recallIntegration(VISIBLE,"FixtureGork",4);
        check(records.size()==2,"two records on same returning NPC");
        var naming=records.getFirst().fact();var evolved=records.getLast().fact();
        check(naming.kind()==NAMED && naming.subjectId().equals(SUBJECT) && naming.actorId().equals(namer.getUUID())
                && naming.actorName().equals("FixtureNamer") && naming.currentName().equals("FixtureGork")
                && naming.previousRace().equals("tensura:goblin"),"actual synthetic ServerPlayer naming actor");
        check(evolved.kind()==EVOLVED && evolved.subjectId().equals(SUBJECT) && evolved.actorId()==null
                && evolved.previousRace().equals("tensura:goblin") && evolved.currentRace().equals("tensura:ogre")
                && evolved.currentForm()==HUMANOID,"before/after canonical same-UUID evolution, no guessed actor");
        check(count(OCCLUDED,"FixtureGork")==0 && count(FAR,"FixtureGork")==0,"unrelated NPCs remain empty");
        source.sendSuccess(()->Component.literal(verify?"PASS_INTEGRATION_RESTART":"PASS_INTEGRATION_RECORD"),false);
        return 1;
    }
}
