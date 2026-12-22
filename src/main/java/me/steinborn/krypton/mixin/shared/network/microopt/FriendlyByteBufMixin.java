package me.steinborn.krypton.mixin.shared.network.microopt;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.handler.codec.EncoderException;
import me.steinborn.krypton.mod.shared.network.util.VarIntUtil;
import net.minecraft.network.FriendlyByteBuf;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.nio.charset.StandardCharsets;

@Mixin(value = FriendlyByteBuf.class, remap = false)
public abstract class FriendlyByteBufMixin {
    @Shadow(aliases = {"f_130049_"})
    @Final
    private ByteBuf source;

    /**
     * @author Andrew Steinborn
     * @reason optimized version
     */
    @Overwrite(aliases = {"m_130053_"})
    public static int getVarIntSize(int v) {
        return VarIntUtil.getVarIntLength(v);
    }

    @Unique
    private static void krypton$writeVarIntFull(ByteBuf buf, int value) {
        if ((value & (0xFFFFFFFF << 7)) == 0) {
            buf.writeByte(value);
        } else if ((value & (0xFFFFFFFF << 14)) == 0) {
            int w = (value & 0x7F | 0x80) << 8 | (value >>> 7);
            buf.writeShort(w);
        } else if ((value & (0xFFFFFFFF << 21)) == 0) {
            int w = (value & 0x7F | 0x80) << 16 | ((value >>> 7) & 0x7F | 0x80) << 8 | (value >>> 14);
            buf.writeMedium(w);
        } else if ((value & (0xFFFFFFFF << 28)) == 0) {
            int w = (value & 0x7F | 0x80) << 24 | (((value >>> 7) & 0x7F | 0x80) << 16)
                    | ((value >>> 14) & 0x7F | 0x80) << 8 | (value >>> 21);
            buf.writeInt(w);
        } else {
            int w = (value & 0x7F | 0x80) << 24 | ((value >>> 7) & 0x7F | 0x80) << 16
                    | ((value >>> 14) & 0x7F | 0x80) << 8 | ((value >>> 21) & 0x7F | 0x80);
            buf.writeInt(w);
            buf.writeByte(value >>> 28);
        }
    }

    /**
     * @author Andrew Steinborn
     * @reason optimized version
     */
    @Overwrite(aliases = {"m_130130_"})
    public FriendlyByteBuf writeVarInt(int value) {
        ByteBuf buf = this.source;
        if ((value & (0xFFFFFFFF << 7)) == 0) {
            buf.writeByte(value);
        } else if ((value & (0xFFFFFFFF << 14)) == 0) {
            int w = (value & 0x7F | 0x80) << 8 | (value >>> 7);
            buf.writeShort(w);
        } else {
            krypton$writeVarIntFull(buf, value);
        }
        return (FriendlyByteBuf) (Object) this;
    }

    /**
     * @author Andrew Steinborn
     * @reason optimized version
     */
    @Overwrite(aliases = {"m_130072_"})
    public FriendlyByteBuf writeUtf(String string, int length) {
        if (string.length() > length) {
            throw new EncoderException("String too big (was " + string.length() + " characters, max " + length + ")");
        }
        int utf8Bytes = ByteBufUtil.utf8Bytes(string);
        int maxBytesPermitted = ByteBufUtil.utf8MaxBytes(length);
        if (utf8Bytes > maxBytesPermitted) {
            throw new EncoderException("String too big (was " + utf8Bytes + " bytes encoded, max " + maxBytesPermitted + ")");
        }
        this.writeVarInt(utf8Bytes);
        this.source.writeCharSequence(string, StandardCharsets.UTF_8);
        return (FriendlyByteBuf) (Object) this;
    }
}
