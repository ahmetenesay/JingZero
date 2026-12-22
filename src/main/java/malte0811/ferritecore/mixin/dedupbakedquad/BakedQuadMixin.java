package malte0811.ferritecore.mixin.dedupbakedquad;

import malte0811.ferritecore.ducks.BakedQuadAccess;
import net.minecraft.client.renderer.block.model.BakedQuad;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Exposes {@code BakedQuad#vertices} for vertex array interning.
 * Ported from malte0811's FerriteCore (MIT License).
 */
@Mixin(value = BakedQuad.class, remap = false)
public class BakedQuadMixin implements BakedQuadAccess {
    @Shadow(aliases = {"f_111292_"})
    @Final
    @Mutable
    protected int[] vertices;

    @Override
    public void ferritecore$setVertices(int[] newVertexData) {
        this.vertices = newVertexData;
    }
}
