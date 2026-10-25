package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.world.level.levelgen.Aquifer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * <h1>AquiferMixin</h1>
 * Prevents {@link ArrayIndexOutOfBoundsException} during extreme coordinate teleportation
 * (e.g. quintillion / quadrillion $10^{15}$ blocks) by protecting aquifer grid indexing from integer overflow.
 */
@Mixin(value = Aquifer.NoiseBasedAquifer.class, remap = false)
public abstract class AquiferMixin {

    @Shadow @Final protected int minGridX;
    @Shadow @Final protected int minGridY;
    @Shadow @Final protected int minGridZ;
    @Shadow @Final protected int gridSizeX;
    @Shadow @Final protected int gridSizeZ;
    @Shadow @Final protected long[] aquiferLocationCache;

    @Inject(method = "getIndex", at = @At("HEAD"), cancellable = true)
    private void onGetIndex(int x, int y, int z, CallbackInfoReturnable<Integer> cir) {
        int gx = Math.max(1, this.gridSizeX);
        int gz = Math.max(1, this.gridSizeZ);
        int i = Math.floorMod(x - this.minGridX, gx);
        int k = Math.floorMod(z - this.minGridZ, gz);
        
        int len = (this.aquiferLocationCache != null && this.aquiferLocationCache.length > 0) 
                ? this.aquiferLocationCache.length : 315;
        int maxJ = Math.max(1, len / (gx * gz));
        int j = Math.clamp(y - this.minGridY, 0, maxJ - 1);
        
        int idx = (j * gz + k) * gx + i;
        if (idx < 0 || idx >= len) {
            idx = Math.floorMod(idx, len);
        }
        cir.setReturnValue(idx);
    }
}
