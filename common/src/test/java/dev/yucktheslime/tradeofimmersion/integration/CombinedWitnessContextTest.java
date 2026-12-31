package dev.yucktheslime.tradeofimmersion.integration;

import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore.IntegrationWitness;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Kind.*;
import static dev.yucktheslime.tradeofimmersion.integration.IntegrationObservation.Form.*;

class CombinedWitnessContextTest {
    private static final UUID SUBJECT=new UUID(0,1), OTHER=new UUID(0,2), ACTOR=new UUID(0,3);
    private static IntegrationWitness naming(UUID subject,String actor,String name) {
        return new IntegrationWitness(new IntegrationObservation(new UUID(0,10),1,"tensura_hearthwright",NAMED,subject,
            "Goblin","tensura:goblin",HUMANOID,name,"tensura:goblin",HUMANOID,true,ACTOR,actor),false);
    }
    private static IntegrationWitness evolved(UUID subject,String name) {
        return new IntegrationWitness(new IntegrationObservation(new UUID(0,11),2,"tensura_hearthwright",EVOLVED,subject,
            name,"tensura:goblin",HUMANOID,name,"tensura:hobgoblin",HUMANOID,true,null,""),false);
    }
    @Test void sameSubjectCombinesTwoIndependentWitnessFacts() {
        var selected=IntegrationContext.selectWitnesses(List.of(naming(SUBJECT,"FixtureNamer","Gork"),evolved(SUBJECT,"Gork")),"What happened to Gork?");
        assertTrue(selected.contains("FixtureNamer named"));
        assertTrue(selected.contains("goblin) evolved into Gork (hobgoblin)"));
        assertFalse(selected.contains("was involved"));
        assertFalse(selected.contains(SUBJECT.toString()));
        Map<String,String> context=new LinkedHashMap<>();
        for(int i=0;i<9;i++)context.put("k"+i,"v");
        new IntegrationContext("Neutral.",List.of(),selected).context(context);
        assertEquals(10,context.size());
        assertTrue(context.get("integration_memory").contains("FixtureNamer"));
        assertTrue(context.get("integration_memory").contains("hobgoblin"));
        assertTrue(context.get("integration_memory").length()<=200);
    }
    @Test void evolutionOnlyAndNeitherAndSameNameDifferentUuid() {
        var e=evolved(SUBJECT,"Gork");
        assertEquals(e.summary(),IntegrationContext.selectWitnesses(List.of(e),"What happened to Gork?"));
        assertEquals("",IntegrationContext.selectWitnesses(List.of(),"What happened to Gork?"));
        assertEquals(e.summary(),IntegrationContext.selectWitnesses(List.of(naming(OTHER,"WrongNamer","Gork"),e),"What happened to Gork?"));
        assertFalse(IntegrationContext.selectWitnesses(List.of(naming(OTHER,"WrongNamer","Gork"),e),"What happened to Gork?").contains("WrongNamer"));
    }
    @Test void malformedAndOversizePairsFailClosed() {
        var e=evolved(SUBJECT,"Gork");
        assertEquals(e.summary(),IntegrationContext.selectWitnesses(List.of(naming(SUBJECT,"Bad\nNamer","Gork"),e),"What happened to Gork?"));
        String name="N".repeat(40);
        var n=naming(SUBJECT,"A".repeat(40),name);var longE=evolved(SUBJECT,name);
        String selected=IntegrationContext.selectWitnesses(List.of(n,longE),"");
        assertEquals(longE.summary(),selected);
        assertTrue(selected.length()<=200);
    }
}
