package dev.yucktheslime.tradeofimmersion.portrait;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Small deterministic CPU projection of the stock MCA model's actual UV textured
 * head, hat and upper shoulders. No game clients, GL context, screenshots or
 * arbitrary source images are needed. Only the same bundled assets accepted by
 * PortraitRaster enter this renderer. This is a stock neutral-pose model thumbnail,
 * not a capture of a player's resource pack, shader, armor, pose or surroundings.
 */
public final class StockHeadRaster {
    public static final int SIZE = 32;
    private static final int WHITE = 0xffffffff;
    private static final double YAW = Math.toRadians(16), PITCH = Math.toRadians(14);
    private static final double[] D = { Math.sin(YAW)*Math.cos(PITCH), Math.sin(PITCH), Math.cos(YAW)*Math.cos(PITCH) };
    private static final double[] RIGHT = { Math.cos(YAW), 0, -Math.sin(YAW) };
    private static final double[] DOWN = {-Math.sin(YAW)*Math.sin(PITCH), Math.cos(PITCH), -Math.cos(YAW)*Math.sin(PITCH) };
    private StockHeadRaster() {}

    /**
     * MCA 7.7.36's VillagerEntityMCARenderer has a stock PlayerModel mesh for skin,
     * face, clothes and hair. The visible geometry uses deformations 0, .01,
     * .0625, .125; hairData extends the hat .3 rather than the ordinary .5.
     * Use those geometry extents and the actual six-face vanilla UV cube net.
     * Head scale and body aspect come from the server villager's dimensions.
     *
     * Output exactly 1024 RGBA pixels as 8192 lowercase hex chars. Alpha is either
     * ff (colored) or 00 (transparent edge/background). Missing/custom assets
     * return empty instead of inventing a hairstyle.
     */
    public static Optional<String> render(PortraitRaster.Spec spec, PortraitRaster.Assets assets,
                                          float headScale, float aspect) {
        if (spec == null || spec.hair().size() > 5 || !Float.isFinite(headScale) || !Float.isFinite(aspect)
                || headScale < .25f || headScale > 3f || aspect < .25f || aspect > 4f
                || !PortraitRaster.builtin(spec.skin()) || !PortraitRaster.builtin(spec.face())
                || (spec.clothing() != null && !spec.clothing().isBlank() && !PortraitRaster.builtin(spec.clothing()))
                || spec.hair().stream().anyMatch(id -> !PortraitRaster.builtin(id))) return Optional.empty();

        BufferedImage skin = assets.image(spec.skin());
        BufferedImage face = assets.image(spec.face());
        if (!valid(skin) || !valid(face)) return Optional.empty();
        int split = midpoint(face);
        if (split < 0) return Optional.empty();
        List<Box> boxes = new ArrayList<>(56);
        addLayer(boxes, skin, spec.skinTint(), 0, false, .5, false, -1, spec, headScale, aspect);
        addLayer(boxes, face, WHITE, .01, false, .5, true, split, spec, headScale, aspect);
        if (spec.clothing() != null && !spec.clothing().isBlank()) {
            BufferedImage clothing = assets.image(spec.clothing());
            if (!valid(clothing)) return Optional.empty();
            addLayer(boxes, clothing, WHITE, .0625, true, .5, false, -1, spec, headScale, aspect);
        }
        for (String id : spec.hair()) {
            BufferedImage hair = assets.image(id);
            if (!valid(hair)) return Optional.empty();
            addLayer(boxes, hair, spec.hairTint(), .125, true, .3, false, -1, spec, headScale, aspect);
            // Identical stock untinted overlay convention to MCA hair renderer.
            BufferedImage overlay = assets.image(id.substring(0,id.length()-4)+"_overlay.png");
            if (overlay != null) {
                if (!valid(overlay)) return Optional.empty();
                addLayer(boxes, overlay, WHITE, .125, true, .3, false, -1, spec, headScale, aspect);
            }
        }

        // Fit the entire outer stock head cube (including clothes' largest visible
        // headwear envelope) and retain a small shoulder frame below it. Keep the
        // same framing for different hair colors; never trim the crown or side.
        double[] bounds = headBounds(headScale, aspect);
        double pixelsPerUnit = Math.min(28.0/(bounds[1]-bounds[0]), 25.0/(bounds[3]-bounds[2]));
        double midX = (bounds[0]+bounds[1])/2;
        byte[] pixels = new byte[SIZE*SIZE*4];
        // At most 8-ish textured model layers; preallocate hit buffers per render
        // and reuse for all rays. The 4-per-30s sweep already gates this CPU work.
        double[] depths = new double[boxes.size()*6];
        int[] colors = new int[depths.length];
        int hits, visible = 0;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            double sx = midX + (x+.5-SIZE/2.0)/pixelsPerUnit;
            double sy = bounds[2] + (y+.5-2)/pixelsPerUnit;
            double ox = RIGHT[0]*sx + DOWN[0]*sy;
            double oy = RIGHT[1]*sx + DOWN[1]*sy;
            double oz = RIGHT[2]*sx + DOWN[2]*sy;
            hits = 0;
            for (Box box : boxes) {
                for (int axis = 0; axis < 3; axis++) for (int side = 0; side < 2; side++) {
                    // FaceLayer translucency is culled on the rear surfaces.
                    if (box.face && ((D[axis] > 0 && side == 1) || (D[axis] < 0 && side == 0))) continue;
                    double plane = side == 0 ? box.min[axis] : box.max[axis];
                    double origin = axis == 0 ? ox : axis == 1 ? oy : oz;
                    double t = (plane - origin) / D[axis];
                    double wx=ox+D[0]*t, wy=oy+D[1]*t, wz=oz+D[2]*t;
                    if (wx < box.min[0]-1e-7 || wx > box.max[0]+1e-7
                            || wy < box.min[1]-1e-7 || wy > box.max[1]+1e-7
                            || wz < box.min[2]-1e-7 || wz > box.max[2]+1e-7) continue;
                    double nx=(wx-box.min[0])/(box.max[0]-box.min[0]);
                    double ny=(wy-box.min[1])/(box.max[1]-box.min[1]);
                    double nz=(wz-box.min[2])/(box.max[2]-box.min[2]);
                    int u,v;
                    double shade;
                    if (axis == 2) {
                        // NORTH front, SOUTH back
                        u = side == 0 ? box.u+box.d+cell(nx,box.w)
                                : box.u+box.d+box.w+box.d+cell(1-nx,box.w);
                        v = box.v+box.d+cell(ny,box.h);
                        shade=.86;
                    } else if (axis == 0) {
                        // WEST left-on-screen, EAST right-on-screen
                        u = side == 0 ? box.u+cell(1-nz,box.d)
                                : box.u+box.d+box.w+cell(nz,box.d);
                        v = box.v+box.d+cell(ny,box.h);
                        shade=.72;
                    } else {
                        // UP and DOWN cuboid caps
                        u = side == 0 ? box.u+box.d+cell(nx,box.w)
                                : box.u+box.d+box.w+cell(nx,box.w);
                        v = box.v+(side == 0 ? cell(1-nz,box.d) : cell(nz,box.d));
                        shade=side == 0 ? 1 : .55;
                    }
                    int color = box.image.getRGB(u,v);
                    int alpha=color>>>24;
                    if (alpha == 0 || (!box.face && alpha < 26)) continue;
                    int tint = box.tint;
                    if (box.face) {
                        int cr=(color>>>16)&255,cg=(color>>>8)&255,cb=color&255;
                        int max=Math.max(cr,Math.max(cg,cb)),min=Math.min(cr,Math.min(cg,cb));
                        boolean white=alpha==1 || (alpha==255 && min>=160 && max-min<=32);
                        tint=white ? WHITE : max<32 ? 0xff808080
                                : spec.heterochromia() && u>=box.split ? spec.leftEyeTint() : spec.eyeTint();
                    }
                    int a = box.face ? alpha*(tint>>>24)/255 : 255;
                    if (a == 0) continue;
                    int argb = a<<24 | shade(color,tint,16,shade)<<16 | shade(color,tint,8,shade)<<8
                            | shade(color,tint,0,shade);
                    // Stable insertion sort far to near. For equal depths, the
                    // later MCA layer wins as it does in rendering order.
                    int where=hits++;
                    while (where>0 && depths[where-1]<t) {
                        depths[where]=depths[where-1]; colors[where]=colors[where-1]; where--;
                    }
                    depths[where]=t;colors[where]=argb;
                }
            }
            int output=0;
            for (int i=0;i<hits;i++) output=over(output,colors[i]);
            int pos=(y*SIZE+x)*4;
            if ((output>>>24)>=128) {
                pixels[pos]=(byte)(output>>>16);pixels[pos+1]=(byte)(output>>>8);
                pixels[pos+2]=(byte)output;pixels[pos+3]=(byte)255;visible++;
            }
        }
        // A skin with no resolvable head should not become an empty avatar.
        if (visible < 48) return Optional.empty();
        return Optional.of(HexFormat.of().formatHex(pixels));
    }

    private record Box(double[] min,double[] max,int u,int v,int w,int h,int d,
                       BufferedImage image,int tint,boolean face,int split) {}

    private static void addLayer(List<Box> list, BufferedImage image,int tint,double inflate,
                                 boolean wears,double hat,boolean face,int split,
                                 PortraitRaster.Spec spec,float head,float aspect) {
        // Vanilla head and 8^3 hat UVs, as inherited by the stock MCA model.
        add(list,image,tint,face,split,-4,-8,-4,8,8,8,0,0,inflate,head,aspect);
        if (face) return;
        add(list,image,tint,false,-1,-4,-8,-4,8,8,8,32,0,inflate+hat,head,aspect);
        // Neutral normal-width MCA PlayerModel shoulders and upper torso. Below
        // shoulder frame is intentionally outside the icon, not an invented bust.
        add(list,image,tint,false,-1,-4,0,-2,8,12,4,16,16,inflate,1,aspect);
        add(list,image,tint,false,-1,-8,0,-2,4,12,4,40,16,inflate,1,aspect);
        add(list,image,tint,false,-1,4,0,-2,4,12,4,32,48,inflate,1,aspect);
        if (wears) {
            add(list,image,tint,false,-1,-4,0,-2,8,12,4,16,32,inflate+.25,1,aspect);
            add(list,image,tint,false,-1,-8,0,-2,4,12,4,40,32,inflate+.25,1,aspect);
            add(list,image,tint,false,-1,4,0,-2,4,12,4,48,48,inflate+.25,1,aspect);
        }
    }
    private static void add(List<Box> list,BufferedImage img,int tint,boolean face,int split,
                            int x,int y,int z,int w,int h,int d,int u,int v,double inflate,
                            float head,float aspect) {
        double[] lo={(x-inflate)*head,(y-inflate)*head*aspect,(z-inflate)*head};
        double[] hi={(x+w+inflate)*head,(y+h+inflate)*head*aspect,(z+d+inflate)*head};
        list.add(new Box(lo,hi,u,v,w,h,d,img,tint,face,split));
    }

    private static double[] headBounds(float head,float aspect) {
        double max=4.5625*head;
        double low=-8.5625*head*aspect,high=.5625*head*aspect;
        double[] b={Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for(double x:new double[]{-max,max})for(double y:new double[]{low,high})for(double z:new double[]{-max,max}) {
            double sx=x*RIGHT[0]+y*RIGHT[1]+z*RIGHT[2],sy=x*DOWN[0]+y*DOWN[1]+z*DOWN[2];
            b[0]=Math.min(b[0],sx);b[1]=Math.max(b[1],sx);b[2]=Math.min(b[2],sy);b[3]=Math.max(b[3],sy);
        }
        return b;
    }

    private static int cell(double f,int n){return Math.max(0,Math.min(n-1,(int)Math.floor(f*n)));}
    private static boolean valid(BufferedImage i){return i!=null&&i.getWidth()==64&&i.getHeight()==64;}
    private static int midpoint(BufferedImage face){int min=64,max=-1;
        for(int y=0;y<64;y++)for(int x=0;x<64;x++)if((face.getRGB(x,y)>>>24)!=0){min=Math.min(min,x);max=Math.max(max,x);}
        return max<min?-1:min+(max-min+1)/2;}
    private static int shade(int pixel,int tint,int shift,double shade){
        int channel=((pixel>>>shift)&255)*((tint>>>shift)&255)/255;
        return Math.max(0,Math.min(255,(int)Math.round(channel*shade)));
    }
    private static int over(int back,int front){
        int a=front>>>24,b=back>>>24;
        if(a==255)return front;if(a==0)return back;
        int retain=b*(255-a);int alpha=a+retain/255;
        if(alpha==0)return 0;
        int value=alpha<<24;
        for(int shift=0;shift<24;shift+=8){
            int f=(front>>>shift)&255,g=(back>>>shift)&255;
            value|=((f*a+g*retain/255)/alpha)<<shift;
        }
        return value;
    }
}
