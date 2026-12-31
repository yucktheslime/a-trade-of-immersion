package dev.yucktheslime.toiportraitfixture;

import com.mojang.authlib.GameProfile;
import dev.yucktheslime.tradeofimmersion.ai.KagrenacBackend;
import dev.yucktheslime.tradeofimmersion.ai.KagrenacWorld;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.portrait.McaPortrait;
import dev.yucktheslime.tradeofimmersion.portrait.PortraitRaster;
import dev.yucktheslime.tradeofimmersion.portrait.StockHeadRaster;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

/**
 * Disposable fixture only. Compiles separately from TOI and executes against the exact
 * production JAR. The command is not present in the delivered mod, and even this fixture
 * refuses real world/player invocations and non-loopback Kagrenac endpoints.
 */
@Mod("toiportraitfixture")
public final class PortraitFixture {
    private static final String SKIN = "mca:skins/skin/female/0.png";
    private static final String FACE = "mca:skins/face/normal/1.png";
    private static final String CLOTHES = "mca:skins/clothing/normal/female/librarian/0.png";
    private static final String BACK = "mca:skins/layered_hair/back/1.png";
    private static final String BANGS = "mca:skins/layered_hair/bangs/7.png";
    private static final String BASE = "mca:skins/layered_hair/base/1.png";
    private static final String FRONT = "mca:skins/layered_hair/front/7.png";
    private static final List<String> HAIR = List.of(BACK, BASE, BANGS, FRONT);
    private static final int SKIN_DYE = 0xffe5b38d, HAIR_DYE = 0xff4f3321, CHANGED_HAIR = 0xffcc2244;
    private static final int EYE_DYE = 0xff3366cc, LEFT_EYE = 0xff229944;
    private static final String URL = "http://127.0.0.1:19091";
    private static final String SYNTHETIC_TOKEN = "portrait-fixture-local-token";
    private static final String WORLD = "smoke-world";

    public PortraitFixture() {
        if (Boolean.getBoolean("toi.portrait.fixture"))
            NeoForge.EVENT_BUS.addListener(this::register);
    }

    private void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("toi_portrait_fixture")
                .requires(src -> src.hasPermission(4) && src.getEntity() == null)
                .executes(ctx -> run(ctx.getSource())));
    }

    private static int run(CommandSourceStack source) {
        try {
            require(Boolean.getBoolean("toi.portrait.fixture") && source.getEntity() == null
                    && source.getServer().isDedicatedServer()
                    && WORLD.equals(source.getServer().getWorldData().getLevelName())
                    && source.getServer().getPlayerList().getPlayers().isEmpty(), "isolated empty dedicated fixture only");
            require(URL.equals(ToiConfig.get().effectiveKagrenacUrl())
                    && SYNTHETIC_TOKEN.equals(ToiConfig.get().effectiveKagrenacToken())
                    && !ToiConfig.get().kagrenacLogEvents && !ToiConfig.get().voiceEnabled,
                    "loopback synthetic backend only");
            KagrenacBackend backend = KagrenacWorld.kagrenac();
            require(backend != null, "configured Kagrenac");
            backend.refreshHealth().get(10, TimeUnit.SECONDS);
            require(backend.healthy() && backend.has("bio_sync") && backend.has("mca_stock_geometry_portraits"), "fixture capabilities");
            VillagerEntityMCA first = actual(source, 201);
            known(first);
            try (ZipFile stock = new ZipFile(Path.of("mods", "mca.jar").toFile())) {
                McaPortrait.reset();
                McaPortrait.Sweep sweep = new McaPortrait.Sweep(true);
                McaPortrait.Update initial = valid(sweep.prepare(first), first);
                verifyExpected(stock, first, initial, SKIN_DYE, HAIR_DYE);
                require(new McaPortrait.Sweep(true).prepare(first) == null, "pending upload cannot duplicate");
                System.out.println("TOI_PORTRAIT_FIXTURE PASS_ACTUAL_MCA_1024_RGBA");

                // Actual network serialization against disposable loopback stub. Initial
                // request intentionally returns 503, then retry is acknowledged.
                boolean failed = false;
                try { send(backend, first, initial); }
                catch (java.util.concurrent.ExecutionException expected) { failed = true; }
                require(failed, "synthetic failed HTTP send");
                McaPortrait.retry(initial);
                McaPortrait.Update retry = valid(new McaPortrait.Sweep(true).prepare(first), first);
                require(retry.sequence() != initial.sequence() && retry.rgb().equals(initial.rgb()), "retry identical pixels");
                // A late acknowledgement of the older version must not acknowledge the retry.
                McaPortrait.confirm(initial);
                McaPortrait.retry(retry);
                McaPortrait.Update newest = valid(new McaPortrait.Sweep(true).prepare(first), first);
                require(newest.sequence() != retry.sequence() && newest.rgb().equals(retry.rgb()), "older acknowledgement did not consume retry");
                send(backend, first, newest);
                McaPortrait.confirm(newest);
                require(new McaPortrait.Sweep(true).prepare(first) == null, "confirmed unchanged upload skipped");
                System.out.println("TOI_PORTRAIT_FIXTURE PASS_HTTP_RETRY_AND_CACHE");

                // Real MCA appearance mutation, not fabricated drawing. Expected RGB is
                // independently composed directly from the installed pinned JAR using
                // exact known stock layer IDs and eye/skin dyes from the live villager.
                first.setHairDye(CHANGED_HAIR);
                require(first.getHairDye() == CHANGED_HAIR, "MCA editor dye retained");
                McaPortrait.Update changed = valid(new McaPortrait.Sweep(true).prepare(first), first);
                require(!changed.rgb().equals(initial.rgb()), "actual visible dye changes pixels");
                verifyExpected(stock, first, changed, SKIN_DYE, CHANGED_HAIR);
                send(backend, first, changed);
                McaPortrait.confirm(changed);
                require(new McaPortrait.Sweep(true).prepare(first) == null, "changed appearance acknowledged");

                first.setLayeredHair(LayeredHair.Category.BANGS, "immersive_library:123");
                McaPortrait.Update unavailable = new McaPortrait.Sweep(true).prepare(first);
                require(unavailable != null && unavailable.npcId().equals(first.getUUID()) && unavailable.rgb().isEmpty(),
                        "unsupported custom asset clears instead of faking");
                send(backend, first, unavailable);
                McaPortrait.confirm(unavailable);
                require(new McaPortrait.Sweep(true).prepare(first) == null, "unavailable marker not repeated");
                first.setLayeredHair(LayeredHair.Category.BANGS, BANGS);
                McaPortrait.Update restored = valid(new McaPortrait.Sweep(true).prepare(first), first);
                require(restored.rgb().equals(changed.rgb()), "restored stock appearance");
                send(backend, first, restored);
                McaPortrait.confirm(restored);
                System.out.println("TOI_PORTRAIT_FIXTURE PASS_MCA_DYE_AND_UNSUPPORTED_ASSET");

                // Natural genetics palettes (not player skin APIs). Verify actual
                // stock server palette data produces the same RGB as reference assets.
                first.clearSkinDye();
                first.clearHairDye();
                first.getGenetics().setGene(Genetics.MELANIN, .5f);
                first.getGenetics().setGene(Genetics.HEMOGLOBIN, .25f);
                first.getGenetics().setGene(Genetics.EUMELANIN, .25f);
                first.getGenetics().setGene(Genetics.PHEOMELANIN, .5f);
                require(first.getInfectionProgress() == 0f, "fixture villager has no infection");
                int skinColor = stockImage(stock, "textures/colormap/villager_skin.png").getRGB(7,15);
                int hairColor = stockImage(stock, "textures/colormap/villager_hair.png").getRGB(15,7);
                McaPortrait.Update natural = valid(new McaPortrait.Sweep(true).prepare(first), first);
                verifyExpected(stock, first, natural, skinColor, hairColor);
                McaPortrait.confirm(natural); // dry cache exercise, do not send
                System.out.println("TOI_PORTRAIT_FIXTURE PASS_REAL_GENETIC_PALETTES");
            }

            // Five real server-side MCA NPCs, one sweep budget, fifth deferred.
            McaPortrait.reset();
            McaPortrait.Sweep budget = new McaPortrait.Sweep(true);
            for (long id = 201; id <= 205; id++) {
                VillagerEntityMCA v = actual(source, id);
                known(v);
                McaPortrait.Update item = budget.prepare(v);
                if (id < 205) McaPortrait.confirm(valid(item, v));
                else require(item == null, "fifth actual villager deferred");
            }
            McaPortrait.confirm(valid(new McaPortrait.Sweep(true).prepare(actual(source,205)), actual(source,205)));
            System.out.println("TOI_PORTRAIT_FIXTURE PASS_FOUR_PER_SWEEP");

            // Real NeoForge server fake player is deliberately not added to the world,
            // joined or passed through any skin/texture pipeline. No client/player photos.
            ServerPlayer player = FakePlayerFactory.get(source.getLevel(), new GameProfile(new UUID(0,299), "PortraitFixturePlayer"));
            require(!VillagerEntityMCA.class.isInstance(player) && source.getServer().getPlayerList().getPlayers().isEmpty(),
                    "real ServerPlayer type is not MCA portrait source");
            try {
                McaPortrait.Sweep.class.getMethod("prepare", VillagerEntityMCA.class)
                        .invoke(new McaPortrait.Sweep(true), player);
                throw new AssertionError("player unexpectedly accepted by MCA-only signature");
            } catch (IllegalArgumentException expected) {
                // JVM checks the server-authoritative NPC type before entering prepare.
            }
            System.out.println("TOI_PORTRAIT_FIXTURE PASS_NO_PLAYER_SOURCE");
            System.out.println("TOI_PORTRAIT_FIXTURE PASS_ALL");
            return 1;
        } catch (Throwable problem) {
            System.err.println("TOI_PORTRAIT_FIXTURE FAIL " + problem.getClass().getSimpleName() + ": " + problem.getMessage());
            problem.printStackTrace(System.err);
            return 0;
        }
    }

    private static VillagerEntityMCA actual(CommandSourceStack source, long least) {
        var found = source.getLevel().getEntity(new UUID(0,least));
        if (!(found instanceof VillagerEntityMCA v) || !v.isAlive())
            throw new AssertionError("missing actual fixture MCA villager " + least);
        return v;
    }

    private static void known(VillagerEntityMCA v) {
        v.getTraits().removeTrait(Traits.RAINBOW);
        v.getTraits().removeTrait(Traits.RAINBOW_EYES);
        v.getTraits().removeTrait(Traits.ALBINISM);
        v.getTraits().addTrait(Traits.HETEROCHROMIA);
        v.setSkin(SKIN);
        v.setClothes(CLOTHES);
        v.clearLayeredHair();
        v.setLayeredHair(LayeredHair.Category.BACK, BACK);
        v.setLayeredHair(LayeredHair.Category.BASE, BASE);
        v.setLayeredHair(LayeredHair.Category.FRONT, FRONT);
        v.setLayeredHair(LayeredHair.Category.BANGS, BANGS);
        v.setSkinDye(SKIN_DYE);
        v.setHairDye(HAIR_DYE);
        v.setEyeDye(EYE_DYE);
        v.setEyeLeftDye(LEFT_EYE);
        v.getGenetics().setGene(Genetics.FACE, .1f);
        v.getGenetics().setGene(Genetics.EYE_BRIGHTNESS, .5f);
        require(!v.isBurned() && CLOTHES.equals(v.getClothes()) && SKIN.equals(v.getSkin())
                && BACK.equals(v.getLayeredHair(LayeredHair.Category.BACK))
                && BASE.equals(v.getLayeredHair(LayeredHair.Category.BASE))
                && FRONT.equals(v.getLayeredHair(LayeredHair.Category.FRONT))
                && BANGS.equals(v.getLayeredHair(LayeredHair.Category.BANGS)), "live MCA stock appearance");
    }

    private static McaPortrait.Update valid(McaPortrait.Update update, VillagerEntityMCA v) {
        require(update != null && update.npcId().equals(v.getUUID()) && update.rgb().matches("[a-f0-9]{8192}"),
                "live UUID and exactly 1024 actual RGBA pixels");
        return update;
    }

    private static void verifyExpected(ZipFile stock, VillagerEntityMCA v, McaPortrait.Update update, int skin, int hair) {
        var spec = new PortraitRaster.Spec(SKIN, FACE, CLOTHES, HAIR, skin, hair, EYE_DYE, LEFT_EYE, true);
        String expected = StockHeadRaster.render(spec, id -> {
            if (!PortraitRaster.builtin(id)) throw new AssertionError("invalid reference texture");
            return stockImage(stock, id.substring(4));
        }, v.getVillagerDimensions().getHead(), v.getRawVerticalScaleFactor()/v.getRawHorizontalScaleFactor()).orElseThrow(() -> new AssertionError("reference stock assets missing"));
        require(expected.equals(update.rgb()), "server appearance equals independently selected actual bundled face, hair, palette and clothing");
    }

    private static BufferedImage stockImage(ZipFile stock, String name) {
        var entry = stock.getEntry("assets/mca/" + name);
        if (entry == null) return null;
        try (var in = stock.getInputStream(entry)) { return ImageIO.read(in); }
        catch (IOException problem) { throw new IllegalStateException("fixture stock texture read failed", problem); }
    }

    private static void send(KagrenacBackend backend, VillagerEntityMCA v, McaPortrait.Update update) throws Exception {
        KagrenacBackend.Bio bio = KagrenacWorld.villagerBio(v);
        require(bio.id().equals("v-" + v.getUUID()), "actual backend villager id");
        backend.syncBios(List.of(new KagrenacBackend.Bio(bio.id(), bio.name(), bio.role(), bio.bio(), update.rgb())))
                .get(15, TimeUnit.SECONDS);
    }

    private static void require(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
