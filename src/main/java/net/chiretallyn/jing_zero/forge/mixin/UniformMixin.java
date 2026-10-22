package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.shaders.Uniform;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.nio.Buffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Routes Blaze3D shader {@link Uniform} off-heap {@link IntBuffer} and {@link FloatBuffer}
 * allocations and deallocations directly to Intel oneTBB {@code tbbmalloc} via {@link JZMemoryEngine}.
 */
@Mixin(value = Uniform.class, remap = false)
public abstract class UniformMixin {

    @Redirect(
            method = "*",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;memAllocInt(I)Ljava/nio/IntBuffer;"),
            require = 0
    )
    private IntBuffer redirectAllocInt(int size) {
        return JZMemoryEngine.createDirectIntBuffer(size);
    }

    @Redirect(
            method = "*",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;memAllocFloat(I)Ljava/nio/FloatBuffer;"),
            require = 0
    )
    private FloatBuffer redirectAllocFloat(int size) {
        return JZMemoryEngine.createDirectFloatBuffer(size);
    }

    @Redirect(
            method = "close",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;memFree(Ljava/nio/Buffer;)V"),
            require = 0
    )
    private void redirectFree(Buffer buffer) {
        JZMemoryEngine.freeDirectByteBuffer(buffer);
    }
}
