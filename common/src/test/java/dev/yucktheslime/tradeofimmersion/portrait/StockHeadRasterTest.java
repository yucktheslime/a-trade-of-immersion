package dev.yucktheslime.tradeofimmersion.portrait;

import org.junit.jupiter.api.Test;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class StockHeadRasterTest {
    static final String SKIN="mca:skins/skin/female/0.png", FACE="mca:skins/face/normal/1.png",
            BASE="mca:skins/layered_hair/base/1.png";
    static BufferedImage image(){return new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);}
    static void fill(BufferedImage image,int x,int y,int w,int h,int c){
        for(int j=y;j<y+h;j++)for(int i=x;i<x+w;i++)image.setRGB(i,j,c);
    }

    @Test void fullGeometryUsesTopSideAndFrontInsteadOfEightPixelCrop() {
        BufferedImage skin=image(),face=image();
        // Distinct stock vanilla cube-net faces.
        fill(skin,0,8,8,8,0xff0000ff); // west
        fill(skin,8,8,8,8,0xffff0000); // north
        fill(skin,8,0,8,8,0xff00ff00); // top
        face.setRGB(10,12,0xffffffff);face.setRGB(13,12,0xffffffff);
        Map<String,BufferedImage> local=Map.of(SKIN,skin,FACE,face);
        var spec=new PortraitRaster.Spec(SKIN,FACE,"",List.of(),-1,-1,-1,-1,false);
        String rgb=StockHeadRaster.render(spec,local::get,1,1).orElseThrow();
        assertEquals(8192,rgb.length());
        // 32 pixel silhouette includes actual blue side, green crown, red front plus
        // transparent outside geometry (not an enlarged front texture).
        List<String> pixels=java.util.stream.IntStream.range(0,1024)
                .mapToObj(i->rgb.substring(i*8,i*8+8)).toList();
        assertTrue(pixels.contains("0000b8ff"));
        assertTrue(pixels.contains("00ff00ff"));
        assertTrue(pixels.contains("db0000ff"));
        assertTrue(pixels.contains("00000000"));
        assertEquals(rgb,StockHeadRaster.render(spec,local::get,1,1).orElseThrow());
    }

    @Test void exactLayersAndNoInventedHair() {
        BufferedImage skin=image(),face=image(),hair=image();
        fill(skin,0,0,32,16,0xffd0a080);
        face.setRGB(10,12,0xff777777);face.setRGB(13,12,0xff777777);
        fill(hair,8,0,8,8,0xffffffff);
        Map<String,BufferedImage> local=Map.of(SKIN,skin,FACE,face,BASE,hair);
        var bald=new PortraitRaster.Spec(SKIN,FACE,"",List.of(),-1,-1,-1,-1,false);
        var crown=new PortraitRaster.Spec(SKIN,FACE,"",List.of(BASE),-1,0xff703030,-1,-1,false);
        String noHair=StockHeadRaster.render(bald,local::get,1,1).orElseThrow();
        String withHair=StockHeadRaster.render(crown,local::get,1,1).orElseThrow();
        assertNotEquals(noHair,withHair);
        assertTrue(withHair.contains("703030ff"));
        assertFalse(noHair.contains("703030ff"));
        var custom=new PortraitRaster.Spec(SKIN,FACE,"",List.of("immersive_library:42"),-1,-1,-1,-1,false);
        AtomicInteger reads=new AtomicInteger();
        assertTrue(StockHeadRaster.render(custom,id->{reads.incrementAndGet();return null;},1,1).isEmpty());
        assertEquals(0,reads.get());
        assertTrue(StockHeadRaster.render(crown,id->id.equals(BASE)?null:local.get(id),1,1).isEmpty());
    }
}
