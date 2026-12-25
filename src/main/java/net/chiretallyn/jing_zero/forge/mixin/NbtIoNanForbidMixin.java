package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.jing_zero.safety.security.ServerThreatShield;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * <h1>NbtIoNanForbidMixin</h1>
 * Enforces {@link NaNForbidEngine} scrubbing on every binary/compressed {@code .dat} and NBT I/O operation
 * ({@code level.dat}, {@code playerdata/*.dat}, {@code raids.dat}, structure &amp; chunk tags) during both load and save.
 */
@Mixin(value = NbtIo.class, remap = false)
public abstract class NbtIoNanForbidMixin {

    @Inject(method = {"read(Ljava/io/DataInput;Lnet/minecraft/nbt/NbtAccounter;)Lnet/minecraft/nbt/CompoundTag;", "m_128934_"}, at = @At("RETURN"))
    private static void jingZero$onReadDataInput(DataInput input, NbtAccounter accounter, CallbackInfoReturnable<CompoundTag> cir) {
        CompoundTag tag = cir.getReturnValue();
        if (tag != null) {
            ServerThreatShield.enforceNbtSafetyLimits(tag);
            NaNForbidEngine.sanitizeCompoundTag(tag);
        }
    }

    @Inject(method = {"readCompressed(Ljava/io/InputStream;)Lnet/minecraft/nbt/CompoundTag;", "m_128939_"}, at = @At("RETURN"))
    private static void jingZero$onReadCompressedStream(InputStream stream, CallbackInfoReturnable<CompoundTag> cir) {
        CompoundTag tag = cir.getReturnValue();
        if (tag != null) {
            ServerThreatShield.enforceNbtSafetyLimits(tag);
            NaNForbidEngine.sanitizeCompoundTag(tag);
        }
    }

    @Inject(method = {"write(Lnet/minecraft/nbt/CompoundTag;Ljava/io/DataOutput;)V", "m_128941_"}, at = @At("HEAD"))
    private static void jingZero$onWriteDataOutput(CompoundTag tag, DataOutput output, CallbackInfo ci) {
        if (tag != null) {
            ServerThreatShield.enforceNbtSafetyLimits(tag);
            NaNForbidEngine.sanitizeCompoundTag(tag);
        }
    }

    @Inject(method = {"write(Lnet/minecraft/nbt/CompoundTag;Ljava/io/File;)V", "m_128955_"}, at = @At("HEAD"))
    private static void jingZero$onWriteFile(CompoundTag tag, File file, CallbackInfo ci) {
        if (tag != null) {
            ServerThreatShield.enforceNbtSafetyLimits(tag);
            NaNForbidEngine.sanitizeCompoundTag(tag);
        }
    }

    @Inject(method = {"writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/io/OutputStream;)V", "m_128947_"}, at = @At("HEAD"))
    private static void jingZero$onWriteCompressedStream(CompoundTag tag, OutputStream output, CallbackInfo ci) {
        if (tag != null) {
            ServerThreatShield.enforceNbtSafetyLimits(tag);
            NaNForbidEngine.sanitizeCompoundTag(tag);
        }
    }

    @Inject(method = {"writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/io/File;)V", "m_128944_"}, at = @At("HEAD"))
    private static void jingZero$onWriteCompressedFile(CompoundTag tag, File file, CallbackInfo ci) {
        if (tag != null) {
            ServerThreatShield.enforceNbtSafetyLimits(tag);
            NaNForbidEngine.sanitizeCompoundTag(tag);
        }
    }
}
