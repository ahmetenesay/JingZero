package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.TextureUtil;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ReadableByteChannel;

/**
 * Routes Blaze3D {@link TextureUtil} resource reading off-heap allocations and reallocations
 * directly to Intel oneTBB {@code tbbmalloc} via {@link JZMemoryEngine}.
 */
@Mixin(value = TextureUtil.class, remap = false)
public abstract class TextureUtilMixin {

    /**
     * @author JingZero
     * @reason Direct Intel oneTBB tbbmalloc allocation for resource decoding
     */
    @Overwrite(aliases = {"m_85305_"})
    private static ByteBuffer readResource(ReadableByteChannel channel, int bufferSize) throws IOException {
        ByteBuffer bytebuffer = JZMemoryEngine.createDirectByteBuffer(bufferSize);
        try {
            while (channel.read(bytebuffer) != -1) {
                if (!bytebuffer.hasRemaining()) {
                    bytebuffer = JZMemoryEngine.resizeDirectByteBuffer(bytebuffer, bytebuffer.capacity() * 2);
                }
            }
            bytebuffer.flip();
            return JZMemoryEngine.asAutoDirectByteBuffer(bytebuffer);
        } catch (IOException ioexception) {
            JZMemoryEngine.freeDirectByteBuffer(bytebuffer);
            throw ioexception;
        }
    }
}
