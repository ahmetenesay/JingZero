package me.steinborn.krypton.mixin.shared.network.pipeline.compression;

import com.velocitypowered.natives.compression.VelocityCompressor;
import com.velocitypowered.natives.util.Natives;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import me.steinborn.krypton.mod.shared.misc.KryptonPipelineEvent;
import me.steinborn.krypton.mod.shared.network.compression.MinecraftCompressDecoder;
import me.steinborn.krypton.mod.shared.network.compression.MinecraftCompressEncoder;
import net.minecraft.network.CompressionDecoder;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Connection.class, remap = false)
public class ConnectionMixin {
    @Shadow(aliases = {"f_129468_"})
    private Channel channel;

    @Unique
    private static boolean krypton$isKryptonOrVanillaDecompressor(Object o) {
        return o instanceof CompressionDecoder || o instanceof MinecraftCompressDecoder;
    }

    @Unique
    private static boolean krypton$isKryptonOrVanillaCompressor(Object o) {
        return o instanceof CompressionEncoder || o instanceof MinecraftCompressEncoder;
    }

    @Inject(method = {"setupCompression", "m_129484_"}, at = @At("HEAD"), cancellable = true)
    public void setupCompression$replace(final int threshold, final boolean validateDecompressed, final CallbackInfo ci) {
        if (threshold < 0) {
            return;
        }

        ChannelHandler existingDecompress = this.channel.pipeline().get("decompress");
        if (existingDecompress instanceof MinecraftCompressDecoder compressionDecoder) {
            compressionDecoder.setThreshold(threshold, validateDecompressed);
            this.channel.pipeline().fireUserEventTriggered(KryptonPipelineEvent.COMPRESSION_THRESHOLD_UPDATED);
        } else {
            if (krypton$isKryptonOrVanillaDecompressor(existingDecompress)) {
                this.channel.pipeline().remove("decompress");
            }
            VelocityCompressor compressor = Natives.compress.get().create(4);
            MinecraftCompressDecoder decoder = new MinecraftCompressDecoder(threshold, validateDecompressed, compressor);
            this.channel.pipeline().addAfter("splitter", "decompress", decoder);
        }

        ChannelHandler existingCompress = this.channel.pipeline().get("compress");
        if (existingCompress instanceof MinecraftCompressEncoder compressionEncoder) {
            compressionEncoder.setThreshold(threshold);
            this.channel.pipeline().fireUserEventTriggered(KryptonPipelineEvent.COMPRESSION_THRESHOLD_UPDATED);
        } else {
            if (krypton$isKryptonOrVanillaCompressor(existingCompress)) {
                this.channel.pipeline().remove("compress");
            }
            VelocityCompressor compressor = Natives.compress.get().create(4);
            MinecraftCompressEncoder encoder = new MinecraftCompressEncoder(threshold, compressor);
            this.channel.pipeline().addAfter("prepender", "compress", encoder);
        }

        ci.cancel();
    }

    @Inject(method = {"setupCompression", "m_129484_"}, at = @At("RETURN"))
    public void setupCompression$injectDisableEvent(int compressionThreshold, boolean validate, CallbackInfo ci) {
        if (compressionThreshold < 0) {
            this.channel.pipeline().fireUserEventTriggered(KryptonPipelineEvent.COMPRESSION_DISABLED);
        }
    }
}
