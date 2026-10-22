package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;

/**
 * Replaces Blaze3D {@link BufferBuilder}'s {@code MemoryUtil.memSlice} calls with
 * {@link JZMemoryEngine#sliceDirectByteBuffer(ByteBuffer, int, int)} (Panama zero-copy pointer slicing).
 */
@Mixin(value = BufferBuilder.class, remap = false)
public abstract class BufferBuilderMixin {

    @Shadow(aliases = {"f_85648_", "buffer"})
    private ByteBuffer buffer;

    @Inject(method = {"bufferSlice", "m_231169_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onBufferSlice(int start, int end, CallbackInfoReturnable<ByteBuffer> cir) {
        cir.setReturnValue(JZMemoryEngine.sliceDirectByteBuffer(this.buffer, start, end - start));
    }
}
