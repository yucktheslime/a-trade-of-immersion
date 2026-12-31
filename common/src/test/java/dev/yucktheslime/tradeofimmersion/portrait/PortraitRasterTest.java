package dev.yucktheslime.tradeofimmersion.portrait;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PortraitRasterTest {
    private static final String SKIN = "mca:skins/skin/female/0.png";
    private static final String FACE = "mca:skins/face/normal/0.png";
    private static final String HAIR = "mca:skins/layered_hair/back/1.png";

    @Test void noArbitraryAssetPaths() {
        for (String id : List.of("https://example.invalid/1.png", "../../foo.png", "mca:skins/hair/../secret.png",
                "minecraft:textures/player.png", "immersive_library:123", "otherpack:skins/skin/male/0.png",
                "mca:skins/skin/female/0.png?url=https://example.invalid")) {
            AtomicInteger reads = new AtomicInteger();
            var spec = new PortraitRaster.Spec(id, FACE, "", List.of(), -1, -1, -1, -1, false);
            assertTrue(PortraitRaster.render(spec, ignored -> { reads.incrementAndGet(); return null; }).isEmpty(), id);
            assertEquals(0, reads.get());
        }
    }

    @Test void stableHeadRgbAndRealLayerOrder() {
        BufferedImage skin = new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        BufferedImage face = new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        BufferedImage hair = new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        for (int y=8; y<16; y++) for (int x=8; x<16; x++) skin.setRGB(x,y,0xffb08060);
        face.setRGB(10, 12, 0xff777777);
        face.setRGB(13, 12, 0xff777777);
        hair.setRGB(40, 8, 0xff888888);
        hair.setRGB(41, 8, 0xff888888);
        var inputs = Map.of(SKIN,skin,FACE,face,HAIR,hair);
        var spec = new PortraitRaster.Spec(SKIN,FACE,"",List.of(HAIR),-1,0xff804020,0xff0000ff,0xff00ff00,true);
        String rgb = PortraitRaster.render(spec, inputs::get).orElseThrow();
        assertEquals(384, rgb.length());
        assertEquals("442211", rgb.substring(0,6)); // tinted outer hair, not the base head
        assertEquals("b08060", rgb.substring(12,18));
        assertEquals("000077", rgb.substring((4*8+2)*6,(4*8+3)*6));
        assertEquals("007700", rgb.substring((4*8+5)*6,(4*8+6)*6));
        assertEquals(rgb, PortraitRaster.render(spec, inputs::get).orElseThrow());
    }

    @Test void absentOrPartialBuiltinIsNotAFabricatedFace() {
        var spec = new PortraitRaster.Spec(SKIN, FACE, "", List.of(HAIR), -1, -1, -1, -1, false);
        var transparent = new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        var incorrectSize = new BufferedImage(16,16,BufferedImage.TYPE_INT_ARGB);
        assertTrue(PortraitRaster.render(spec, id -> id.equals(SKIN) ? null : transparent).isEmpty());
        assertTrue(PortraitRaster.render(spec, id -> id.equals(HAIR) ? incorrectSize : transparent).isEmpty());
        assertTrue(PortraitRaster.render(spec, id -> transparent).isEmpty());
    }
}
