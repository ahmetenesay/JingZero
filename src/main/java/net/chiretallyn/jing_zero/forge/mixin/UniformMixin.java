package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.shaders.Uniform;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Routes Blaze3D shader {@link Uniform} deallocations directly to Intel oneTBB {@code tbbmalloc} via {@link JZMemoryEngine}.
 * Uses strict {@code @Overwrite} (zero call interception).
 */
@Mixin(value = Uniform.class, remap = false)
public abstract class UniformMixin {

    @Shadow private IntBuffer intValues;
    @Shadow private FloatBuffer floatValues;

    /**
     * @author JingZero
     * @reason Direct TBBMalloc deallocation for Uniform off-heap buffers via @Overwrite
     */
    @Overwrite
    public void close() {
        if (this.intValues != null) {
            JZMemoryEngine.freeDirectByteBuffer(this.intValues);
        }
        if (this.floatValues != null) {
            JZMemoryEngine.freeDirectByteBuffer(this.floatValues);
        }
    }
}
