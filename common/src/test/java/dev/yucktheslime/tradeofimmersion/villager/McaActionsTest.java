package dev.yucktheslime.tradeofimmersion.villager;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class McaActionsTest {
    private static JsonObject act(String name, String... kv) {
        JsonObject o = new JsonObject();
        o.addProperty("action", name);
        for (int i = 0; i + 1 < kv.length; i += 2) o.addProperty(kv[i], kv[i + 1]);
        return o;
    }

    @Test
    void mapsToMcaInteractionCommands() {
        assertEquals("follow", McaActions.mcaCommand("follow", ""));
        assertEquals("stay", McaActions.mcaCommand("stay", ""));
        assertEquals("move", McaActions.mcaCommand("wander", ""));
        assertEquals("gohome", McaActions.mcaCommand("go_home", ""));
        assertEquals("ridehorse", McaActions.mcaCommand("ride_along", ""));
        assertEquals("ridehorse", McaActions.mcaCommand("stop_riding", ""));
        assertEquals("stopworking", McaActions.mcaCommand("stop_working", ""));
        assertEquals("fishing", McaActions.mcaCommand("work", "fish"));
        assertEquals("harvesting", McaActions.mcaCommand("work", "Farm"));
        assertNull(McaActions.mcaCommand("work", "mining"));
        assertNull(McaActions.mcaCommand("trade", ""));
    }

    @Test
    void aliasesAndForbiddenNames() {
        assertEquals("follow", McaActions.canonical("follow_player"));
        assertEquals("wander", McaActions.canonical("move"));
        assertEquals("go_home", McaActions.canonical("GoHome"));
        assertEquals("stop_working", McaActions.canonical("stop_job"));
        assertEquals("work", McaActions.canonical("fishing"));
        for (String bad : List.of("trade", "inventory", "gift", "procreate", "divorceConfirm", "divorcePapers", "execute",
                "pardon", "hire_short", "hire_long", "adopt", "slap", "sethome", "setworkplace", "pick_up")) {
            assertNull(McaActions.canonical(bad), bad);
        }
    }

    @Test
    void allowlistDropsUnknownAndForbiddenAndKeepsCatalogOrder() {
        assertEquals(List.of("follow", "go_home", "work"),
                McaActions.allowed(List.of("work", "trade", "gohome", "follow_player", "inventory", "nonsense", "follow")));
        assertEquals(McaActions.DEFAULT_ALLOWED, McaActions.allowed(McaActions.DEFAULT_ALLOWED));
        assertTrue(McaActions.allowed(null).isEmpty());
        for (String n : McaActions.DEFAULT_ALLOWED) assertNotNull(McaActions.spec(n));
    }

    @Test
    void planValidatesLikeCompanionActions() {
        List<String> allowed = List.of("follow", "stay", "wander", "go_home", "work", "stop_working");
        McaActions.Plan p = McaActions.plan(List.of(
                act("follow"),
                act("stay"),                         // second movement action
                act("trade"),                        // forbidden MCA command
                act("work", "value", "fishing"),
                act("work", "value", "fishing"),     // repeat
                act("stop_working")                  // over the cap of 2
        ), allowed, 2);
        assertEquals(List.of("follow", "work"), p.actions().stream().map(McaActions.Planned::action).toList());
        assertEquals("fishing", p.actions().get(1).mcaCommand());
        assertEquals(4, p.rejected().size());
        assertTrue(p.rejected().stream().anyMatch(r -> r.action().equals("stay") && r.reason().contains("only one")));
        assertTrue(p.rejected().stream().anyMatch(r -> r.action().equals("trade")));
        assertTrue(p.rejected().stream().anyMatch(r -> r.reason().equals("repeated")));
        assertTrue(p.rejected().stream().anyMatch(r -> r.action().equals("stop_working") && r.reason().contains("more than 2")));
    }

    @Test
    void planRejectsNotAllowedAndBadChores() {
        McaActions.Plan p = McaActions.plan(List.of(act("follow"), act("work"), act("work", "chore", "mining"), act("fish")),
                List.of("work"), 3);
        assertEquals(1, p.actions().size());
        assertEquals("fishing", p.actions().get(0).value()); // "fish" as the action name means work: fishing
        assertTrue(p.rejected().stream().anyMatch(r -> r.action().equals("follow") && r.reason().contains("allowlist")));
        assertTrue(p.rejected().stream().anyMatch(r -> r.reason().equals("missing chore")));
        assertTrue(p.rejected().stream().anyMatch(r -> r.reason().contains("unknown chore")));
    }

    @Test
    void hardCapAndEmptyInput() {
        assertTrue(McaActions.plan(null, McaActions.DEFAULT_ALLOWED, 2).actions().isEmpty());
        McaActions.Plan p = McaActions.plan(List.of(act("follow"), act("ride_along"), act("work", "value", "hunting"), act("stop_riding")),
                McaActions.DEFAULT_ALLOWED, 10);
        assertEquals(McaActions.HARD_MAX_PER_REPLY, p.actions().size());
        assertTrue(McaActions.plan(List.of(act("follow")), McaActions.DEFAULT_ALLOWED, 0).actions().isEmpty());
    }

    @Test
    void kagrenacProtocolMapping() {
        assertEquals(List.of("follow_player", "hold_position", "wander", "go_home", "mount", "dismount", "farm", "chop", "mca_chore", "stop_job"),
                McaActions.protocolNames(McaActions.DEFAULT_ALLOWED));
        assertEquals(List.of("follow_player"), McaActions.protocolNames(List.of("follow")));
        JsonObject farm = McaActions.fromProtocol("farm", "");
        assertEquals("work", farm.get("action").getAsString());
        assertEquals("harvesting", farm.get("value").getAsString());
        assertEquals("farm", farm.get("_proto").getAsString());
        assertEquals("follow", McaActions.fromProtocol("follow_player", "").get("action").getAsString());
        assertEquals("fishing", McaActions.fromProtocol("mca_chore", "fishing").get("value").getAsString());
        assertNull(McaActions.fromProtocol("give_item", "emerald"));
        assertNull(McaActions.fromProtocol("attack_target", "zombie"));
        assertTrue(McaActions.protocolNeedsValue("mca_chore"));
        // a mapped protocol action survives plan() with its proto for result.php
        McaActions.Plan p = McaActions.plan(List.of(farm), McaActions.DEFAULT_ALLOWED, 2);
        assertEquals("farm", p.actions().get(0).proto());
    }

    @Test
    void promptListNamesEachAllowedAction() {
        String s = McaActions.promptList(List.of("follow", "work"));
        assertTrue(s.contains("- follow:"));
        assertTrue(s.contains("- work (\"value\": harvesting | chopping | hunting | fishing)"));
        assertFalse(s.contains("stay"));
    }
}
