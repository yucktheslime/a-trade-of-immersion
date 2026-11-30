package dev.yucktheslime.tradeofimmersion.ai;

import java.util.concurrent.CompletableFuture;

public interface AiBackend {
    String name();

    /** Companion reply + actions. Called off the server thread; must not touch the world. */
    CompletableFuture<AiReply> companionTurn(TurnRequest req);

    /** A single in-character line for an MCA villager. */
    CompletableFuture<String> villagerLine(VillagerRequest req);

    /**
     * A villager line plus the villager actions it asks for ({@code {"action": name, "value": arg}}, validated later by
     * {@code villager.McaActions}). Backends that cannot return actions answer with the line alone.
     */
    default CompletableFuture<AiReply> villagerTurn(VillagerRequest req) {
        return villagerLine(req).thenApply(s -> AiReply.text(s == null ? "" : s));
    }
}
