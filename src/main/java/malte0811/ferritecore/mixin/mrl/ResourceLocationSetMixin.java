package malte0811.ferritecore.mixin.mrl;

import malte0811.ferritecore.ducks.ResourceLocationAccess;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Exposes {@code ResourceLocation} namespace/path mutators for {@link ModelResourceLocationMixin}.
 * Does not touch {@code isValidPath} (handled by JingZero's {@code ResourceLocationMixin} for KTX2).
 */
@Mixin(value = ResourceLocation.class, remap = false)
public class ResourceLocationSetMixin implements ResourceLocationAccess {
    @Shadow(aliases = {"f_135804_"})
    @Final
    @Mutable
    private String namespace;
    @Shadow(aliases = {"f_135805_"})
    @Final
    @Mutable
    private String path;

    @Override
    public void ferritecore$setNamespace(String newNamespace) {
        this.namespace = newNamespace;
    }

    @Override
    public void ferritecore$setPath(String newPath) {
        this.path = newPath;
    }
}
