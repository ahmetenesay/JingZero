package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.GlUtil;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.nio.Buffer;
import java.nio.ByteBuffer;

/**
 * Bypasses legacy memory systems inside Minecraft's {@link GlUtil}, routing off-heap
 * memory allocations and deallocations directly to Intel oneTBB {@code tbbmalloc}.
 */
@Mixin(value = GlUtil.class, remap = false)
public class GlUtilMixin {

    /**
     * @author JingZero
     * @reason Route GlUtil off-heap allocations directly to Intel oneTBB tbbmalloc
     */
    @Overwrite(aliases = {"m_166247_", "allocateMemory"})
    public static ByteBuffer allocateMemory(int size) {
        return JZMemoryEngine.allocateAutoDirectByteBuffer(size);
    }

    /**
     * @author JingZero
     * @reason Route GlUtil off-heap deallocations directly to Intel oneTBB tbbmalloc
     */
    @Overwrite(aliases = {"m_166251_", "freeMemory"})
    public static void freeMemory(Buffer buffer) {
        JZMemoryEngine.freeDirectByteBuffer(buffer);
    }
}
