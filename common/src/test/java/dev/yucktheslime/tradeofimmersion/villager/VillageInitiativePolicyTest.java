package dev.yucktheslime.tradeofimmersion.villager;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
class VillageInitiativePolicyTest {
    @Test void arrivalRequiresActualTransitionAndGaps() {
        var p=new VillageInitiativePolicy(); var a=UUID.randomUUID(); var x=UUID.randomUUID();
        assertFalse(p.arrival(a,false)); assertTrue(p.arrival(a,true)); assertFalse(p.arrival(a,true));
        assertTrue(p.allowed(a,x,0,true,false)); p.spoken(a,x,0,true);
        assertFalse(p.arrival(a,false)); assertTrue(p.arrival(a,true));
        assertFalse(p.allowed(a,x,120_000,true,false)); assertTrue(p.allowed(a,x,300_000,true,false));
    }
    @Test void directChatAndGlobalNpcPlayerLimits() {
        var p=new VillageInitiativePolicy(); var a=UUID.randomUUID(); var b=UUID.randomUUID();
        var x=UUID.randomUUID(); var y=UUID.randomUUID();
        p.noteInput(a,0);
        assertFalse(p.allowed(a,x,1,false,false)); assertFalse(p.allowed(a,x,30_000,false,true));
        assertTrue(p.allowed(a,x,30_000,false,false)); p.spoken(a,x,30_000,false);
        assertFalse(p.allowed(b,y,31_000,false,false)); assertFalse(p.allowed(b,x,45_000,false,false));
        assertFalse(p.allowed(a,y,45_000,false,false)); assertTrue(p.allowed(b,y,45_000,false,false));
        assertTrue(p.allowed(b,x,120_000,false,false)); p.clear(); assertTrue(p.allowed(a,x,0,true,false));
    }
    @Test void dialogueUsesActualRelationshipWithoutInventingDetails() {
        assertEquals("It's good to see you again.",VillageInitiativePolicy.greeting(80,"friendly",1000));
        assertEquals("Oh. Hello.",VillageInitiativePolicy.greeting(null,"shy",1000));
        assertEquals("Good morning.",VillageInitiativePolicy.greeting(null,"neutral",1000));
        assertEquals("Are you all right? I saw that attack.",VillageInitiativePolicy.witnessedAttack(true,30,"neutral"));
        assertEquals("Careful! I saw an attack nearby.",VillageInitiativePolicy.witnessedAttack(false,null,"neutral"));
    }
}
