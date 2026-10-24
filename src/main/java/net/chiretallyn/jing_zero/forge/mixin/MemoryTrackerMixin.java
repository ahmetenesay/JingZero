package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.MemoryTracker;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.nio.ByteBuffer;

/**
 * Routes all chunk mesh, vertex buffer, and Blaze3D off-heap allocations directly to
 * {@link JZMemoryEngine} (Intel oneTBB {@code tbbmalloc} C2-critical downcalls).
 */
@Mixin(value = MemoryTracker.class, remap = false)
public class MemoryTrackerMixin {

    /**
     * @author JingZero
     * @reason Route Blaze3D off-heap allocations directly to Intel oneTBB tbbmalloc via C2-critical FFM
     */
    @Overwrite(aliases = {"m_182527_", "create"})
    public static ByteBuffer create(int size) {
        return JZMemoryEngine.allocateAutoDirectByteBuffer(size);
    }

    /**
     * @author JingZero
     * @reason Route Blaze3D off-heap reallocations directly to Intel oneTBB tbbmalloc via C2-critical FFM
     */
    @Overwrite(aliases = {"m_182529_", "resize"})
    public static ByteBuffer resize(ByteBuffer buffer, int byteSize) {
        return JZMemoryEngine.resizeDirectByteBuffer(buffer, byteSize);
    }
}
