package dev.yucktheslime.tradeofimmersion.ai;

import java.util.List;
import java.util.Map;

/**
 * One line for an MCA villager. {@code line} is what was just said to it (or, for a group-conversation joiner, the
 * overheard exchange it may react to). {@code actions} are the villager actions ({@code villager.McaActions} names)
 * this turn may use; empty means talk only. {@code mayStaySilent} marks a joiner that may answer "(silent)".
 */
public record VillagerRequest(String villagerId, String villagerName, String companionName, String system, String user,
                              String line, Map<String, String> context, List<String> actions, boolean mayStaySilent) {
    public VillagerRequest(String villagerId, String villagerName, String companionName, String system, String user,
                           String line, Map<String, String> context) {
        this(villagerId, villagerName, companionName, system, user, line, context, List.of(), false);
    }
}
