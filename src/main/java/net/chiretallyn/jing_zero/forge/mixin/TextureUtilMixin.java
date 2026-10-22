package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.TextureUtil;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.nio.ByteBuffer;

/**
 * Routes Blaze3D {@link TextureUtil} resource reading off-heap allocations and reallocations
 * directly to Intel oneTBB {@code tbbmalloc} via {@link JZMemoryEngine}.
 */
@Mixin(value = TextureUtil.class, remap = false)
public abstract class TextureUtilMixin {

    @Redirect(
            method = {"readResource(Ljava/io/InputStream;)Ljava/nio/ByteBuffer;", "m_85303_"},
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;memAlloc(I)Ljava/nio/ByteBuffer;"),
            require = 0
    )
    private static ByteBuffer redirectMemAlloc(int size) {
        return JZMemoryEngine.createDirectByteBuffer(size);
    }

    @Redirect(
            method = {"readResource(Ljava/io/InputStream;)Ljava/nio/ByteBuffer;", "m_85303_"},
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;memRealloc(Ljava/nio/ByteBuffer;I)Ljava/nio/ByteBuffer;"),
            require = 0
    )
    private static ByteBuffer redirectMemRealloc(ByteBuffer buffer, int newSize) {
        return JZMemoryEngine.resizeDirectByteBuffer(buffer, newSize);
    }
}
