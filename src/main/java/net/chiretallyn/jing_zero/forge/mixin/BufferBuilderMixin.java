package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.nio.ByteBuffer;

/**
 * Direct bytecode patch for Blaze3D {@link BufferBuilder}, routing buffer slicing
 * directly to {@link JZMemoryEngine#sliceDirectByteBuffer(ByteBuffer, int, int)}
 * (Panama zero-copy pointer slicing) without callback interception or indirection.
 */
@Mixin(value = BufferBuilder.class, remap = false)
public abstract class BufferBuilderMixin {

    @Shadow(aliases = {"f_85648_", "buffer"})
    private ByteBuffer buffer;

    /**
     * @author JingZero
     * @reason Direct Panama zero-copy pointer slicing via JZMemoryEngine without callback indirection
     */
    @Overwrite(aliases = {"m_231169_", "bufferSlice"})
    public ByteBuffer bufferSlice(int start, int end) {
        return JZMemoryEngine.sliceDirectByteBuffer(this.buffer, start, end - start);
    }
}
