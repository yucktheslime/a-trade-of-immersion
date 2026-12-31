package dev.yucktheslime.tradeofimmersion.neoforge;

import dev.yucktheslime.tradeofimmersion.client.TradeOfImmersionClient;

/** Client-only setup; loaded only on the client dist. */
final class NeoForgeClient {
    private NeoForgeClient() {
    }

    static void init() {
        TradeOfImmersionClient.init();
    }
}
