package dev.yucktheslime.hearthwrightintegration.mixin;
import net.neoforged.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import java.util.List;
import java.util.Set;
public final class VersionGate implements IMixinConfigPlugin {
    public void onLoad(String p) {}
    public String getRefMapperConfig() { return null; }
    public boolean shouldApplyMixin(String target, String mixin) {
        var list=FMLLoader.getLoadingModList();
        if (list==null) return false;
        var file=list.getModFileById("tensura");
        return file!=null && file.getMods().stream().anyMatch(
            m -> "tensura".equals(m.getModId()) && "2.0.1.5".equals(m.getVersion().toString()));
    }
    public void acceptTargets(Set<String> a, Set<String> b) {}
    public List<String> getMixins() { return null; }
    public void preApply(String a,ClassNode b,String c,IMixinInfo d) {}
    public void postApply(String a,ClassNode b,String c,IMixinInfo d) {}
}
