package dev.yucktheslime.tradeofimmersion.ai;

import com.google.gson.JsonParser;
import dev.yucktheslime.tradeofimmersion.villager.McaActions;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KagrenacVillagerReplyTest {
    @Test
    void offersMappedNamesAndOnlyTemplateNamesOnAPlainServer() {
        List<String> all = KagrenacBackend.villagerOffered(McaActions.DEFAULT_ALLOWED, true);
        assertTrue(all.containsAll(List.of("follow_player", "hold_position", "wander", "go_home", "farm", "chop", "mca_chore", "stop_job")));
        assertFalse(all.contains("give_item"));
        assertEquals(List.of("follow_player", "hold_position"), KagrenacBackend.villagerOffered(McaActions.DEFAULT_ALLOWED, false));
        assertTrue(KagrenacBackend.villagerOffered(List.of(), true).isEmpty());
    }

    @Test
    void validatesAndMapsVillagerActions() {
        String npc = "v-00000000-0000-0000-0000-000000000001";
        List<String> offered = KagrenacBackend.villagerOffered(McaActions.DEFAULT_ALLOWED, true);
        var o = JsonParser.parseString("""
                {"reply": "Lead the way!", "actions": [
                  {"name": "follow_player", "args": {"target_id": "%s"}},
                  {"name": "mca_chore", "args": {"target_id": "%s", "value": "fishing"}},
                  {"name": "mca_chore", "args": {"target_id": "%s", "value": "fishing"}},
                  {"name": "give_item", "args": {"target_id": "%s", "value": "emerald"}},
                  {"name": "hold_position", "args": {"target_id": "v-someone-else"}}
                ]}""".formatted(npc, npc, npc, npc)).getAsJsonObject();
        AiReply r = KagrenacBackend.parseVillagerReply(o, "mcv-1", npc, offered);
        assertEquals("Lead the way!", r.say());
        assertEquals(1, r.actions().size()); // the repeated mca_chore is dropped entirely
        assertEquals("follow", r.actions().get(0).get("action").getAsString());
        assertEquals("follow_player", r.actions().get(0).get("_proto").getAsString());
        assertNotNull(r.trace());
        var reasons = r.trace().clientRejected();
        assertTrue(reasons.stream().anyMatch(x -> x.name().equals("mca_chore") && x.reason().contains("repeated")));
        assertTrue(reasons.stream().anyMatch(x -> x.name().equals("give_item") && x.reason().contains("allowlist")));
        assertTrue(reasons.stream().anyMatch(x -> x.name().equals("hold_position") && x.reason().contains("another NPC")));
    }

    @Test
    void choreNeedsItsArgument() {
        String npc = "v-x";
        var o = JsonParser.parseString("{\"reply\": \"Sure.\", \"actions\": [{\"name\": \"mca_chore\"}, {\"name\": \"farm\"}]}").getAsJsonObject();
        AiReply r = KagrenacBackend.parseVillagerReply(o, "mcv-2", npc, List.of("mca_chore", "farm"));
        assertEquals(1, r.actions().size());
        assertEquals("harvesting", r.actions().get(0).get("value").getAsString());
        assertTrue(r.trace().clientRejected().stream().anyMatch(x -> x.name().equals("mca_chore") && x.reason().contains("missing")));
    }
}
