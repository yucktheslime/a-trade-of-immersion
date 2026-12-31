package dev.yucktheslime.hearthwrightintegration;
import dev.yucktheslime.tradeofimmersion.integration.ModWorldIntegration;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

@Mod("hearthwright_toi_integration")
public final class IntegrationMod {
    public static final String SOURCE = "hearthwright_toi_integration";
    public IntegrationMod() { NeoForge.EVENT_BUS.addListener(this::serverStarting); }
    private void serverStarting(ServerStartingEvent event) {
        // Re-negotiate on every logical server start, so existing witnessed history is
        // available immediately after restart, without inventing a new game observation.
        try {
            if (ModList.get().getModContainerById("tensura")
                    .map(c->"2.0.1.5".equals(c.getModInfo().getVersion().toString())).orElse(false))
                ModWorldIntegration.registerSource(SOURCE,1);
        } catch (RuntimeException | LinkageError ignored) { }
    }
}
