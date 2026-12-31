import dev.yucktheslime.tradeofimmersion.portrait.PortraitRaster;
import java.util.*;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
public class PortraitSmoke {
  static void check(boolean ok,String name) {
    if(!ok) throw new AssertionError(name);
    System.out.println("PASS "+name);
  }
  public static void main(String[] args)throws Exception{
    try(ZipFile zip=new ZipFile(args[0])){
      PortraitRaster.Assets assets=id->{
        if(!PortraitRaster.builtin(id)) throw new AssertionError("invalid asset source");
        var entry=zip.getEntry("assets/mca/"+id.substring(4));
        if(entry==null) return null;
        try(var in=zip.getInputStream(entry)){return ImageIO.read(in);}
        catch(Exception e){throw new RuntimeException(e);}
      };
      String skin="mca:skins/skin/female/0.png", face="mca:skins/face/normal/1.png";
      var spec=new PortraitRaster.Spec(skin,face,"mca:skins/clothing/normal/female/archer/0.png",List.of("mca:skins/layered_hair/back/1.png","mca:skins/layered_hair/bangs/3.png"),0xffe5b38d,0xff4f3321,0xff3366cc,0xff229944,true);
      var rgb=PortraitRaster.render(spec,assets).orElseThrow();
      check(rgb.length()==384 && rgb.matches("[a-f0-9]+"), "real pinned MCA textures produce 8x8 canonical head");
      check(PortraitRaster.render(spec,assets).orElseThrow().equals(rgb),"identical appearance does not change pixels");
      var dyed=new PortraitRaster.Spec(skin,face,spec.clothing(),spec.hair(),spec.skinTint(),0xffcc2244,spec.eyeTint(),spec.leftEyeTint(),true);
      check(!PortraitRaster.render(dyed,assets).orElseThrow().equals(rgb),"real hairstyle tint changes actual thumbnail");
      var custom=new PortraitRaster.Spec(skin,face,"",List.of("immersive_library:13"),-1,-1,-1,-1,false);
      check(PortraitRaster.render(custom,assets).isEmpty(),"custom library unsupported, no fake picture");
      var unknown=new PortraitRaster.Spec("mca:skins/skin/female/99999.png",face,"",List.of(),-1,-1,-1,-1,false);
      check(PortraitRaster.render(unknown,assets).isEmpty(),"missing bundled asset unavailable rather than guessed");
      for(String bad:List.of("https://example.invalid/img.png","mca:skins/hair/../secret.png","other:skins/skin/male/a.png","p-xyz")) {
        check(PortraitRaster.render(new PortraitRaster.Spec(bad,face,"",List.of(),-1,-1,-1,-1,false), id->{throw new AssertionError("unexpected read");}).isEmpty(),"reject "+bad);
      }
    }
    BufferedImage s=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB),f=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB),h=new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
    for(int y=8;y<16;y++)for(int x=8;x<16;x++)s.setRGB(x,y,0xffb08060);
    f.setRGB(10,12,0xff777777);f.setRGB(13,12,0xff777777);h.setRGB(40,8,0xff888888);h.setRGB(41,8,0xff888888);
    var map=Map.of("mca:skins/skin/female/0.png",s,"mca:skins/face/normal/0.png",f,"mca:skins/layered_hair/back/1.png",h);
    var spec=new PortraitRaster.Spec("mca:skins/skin/female/0.png","mca:skins/face/normal/0.png","",List.of("mca:skins/layered_hair/back/1.png"),-1,0xff804020,0xff0000ff,0xff00ff00,true);
    var rgb=PortraitRaster.render(spec,map::get).orElseThrow();
    check(rgb.substring(0,6).equals("442211"),"correct tint on outer hair");
    check(rgb.substring((4*8+2)*6,(4*8+3)*6).equals("000077")&&rgb.substring((4*8+5)*6,(4*8+6)*6).equals("007700"),"per-eye heterochromia");
  }
}
