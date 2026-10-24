package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.shaders.Uniform;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Routes Blaze3D shader {@link Uniform} deallocations directly to Intel oneTBB {@code tbbmalloc} via {@link JZMemoryEngine}.
 */
@Mixin(value = Uniform.class, remap = false)
public abstract class UniformMixin {

    @Shadow private IntBuffer intValues;
    @Shadow private FloatBuffer floatValues;

    @Inject(method = "close", at = @At("HEAD"), cancellable = true)
    private void onClose(CallbackInfo ci) {
        if (this.intValues != null) {
            JZMemoryEngine.freeDirectByteBuffer(this.intValues);
        }
        if (this.floatValues != null) {
            JZMemoryEngine.freeDirectByteBuffer(this.floatValues);
        }
        ci.cancel();
    }
}
