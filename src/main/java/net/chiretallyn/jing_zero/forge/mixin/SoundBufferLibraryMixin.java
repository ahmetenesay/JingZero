package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.audio.OggAudioStream;
import com.mojang.blaze3d.audio.SoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioResourceManager;
import net.minecraft.Util;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.LoopingAudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Pure {@code @Overwrite} Mixin upgrading {@link SoundBufferLibrary} to resolve
 * WAV (short/transient SFX), FLAC (music/boss/ambient), MP3, and fallback OGG
 * directly through Miniaudio's native C decoders ({@code ma_decoder_init_memory}).
 */
@Mixin(value = SoundBufferLibrary.class, remap = false)
public abstract class SoundBufferLibraryMixin {

    @Shadow
    @Final
    private ResourceProvider resourceManager;
    @Shadow
    @Final
    private Map<ResourceLocation, CompletableFuture<SoundBuffer>> cache;

    private static List<ResourceLocation> candidateLocations(ResourceLocation oggLoc, boolean preferLosslessStream) {
        String path = oggLoc.getPath();
        String base = path.endsWith(".ogg") ? path.substring(0, path.length() - 4) : path;
        boolean isLongForm = preferLosslessStream
                || base.contains("/music/") || base.contains("/records/")
                || base.contains("/ambient/") || base.contains("/boss");
        if (isLongForm) {
            return List.of(
                    new ResourceLocation(oggLoc.getNamespace(), base + ".flac"),
                    new ResourceLocation(oggLoc.getNamespace(), base + ".wav"),
                    new ResourceLocation(oggLoc.getNamespace(), base + ".mp3"),
                    oggLoc
            );
        }
        return List.of(
                new ResourceLocation(oggLoc.getNamespace(), base + ".wav"),
                new ResourceLocation(oggLoc.getNamespace(), base + ".flac"),
                new ResourceLocation(oggLoc.getNamespace(), base + ".mp3"),
                oggLoc
        );
    }

    /**
     * @author JingZero
     * @reason Decode WAV/FLAC/MP3 buffers natively via Miniaudio with OGG fallback for vanilla assets
     */
    @Overwrite(aliases = {"m_120202_"})
    public CompletableFuture<SoundBuffer> getCompleteBuffer(ResourceLocation soundLocation) {
        return this.cache.computeIfAbsent(soundLocation, loc -> CompletableFuture.supplyAsync(() -> {
            for (ResourceLocation candidate : candidateLocations(loc, false)) {
                var resOpt = this.resourceManager.getResource(candidate);
                if (resOpt.isEmpty()) continue;
                try (InputStream is = resOpt.get().open()) {
                    if (!candidate.getPath().endsWith(".ogg")) {
                        byte[] bytes = is.readAllBytes();
                        var decoded = MiniaudioResourceManager.decodeMemoryNative(bytes);
                        if (decoded != null) {
                            return new SoundBuffer(decoded.pcm(), decoded.format());
                        }
                    } else {
                        try (OggAudioStream ogg = new OggAudioStream(is)) {
                            return new SoundBuffer(ogg.readAll(), ogg.getFormat());
                        }
                    }
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }
            throw new CompletionException(new IOException("Missing sound resource: " + loc));
        }, Util.backgroundExecutor()));
    }

    /**
     * @author JingZero
     * @reason Stream FLAC/WAV/MP3 natively via Miniaudio with OGG fallback for vanilla assets
     */
    @Overwrite(aliases = {"m_120204_"})
    public CompletableFuture<AudioStream> getStream(ResourceLocation soundLocation, boolean isWrapper) {
        return CompletableFuture.supplyAsync(() -> {
            for (ResourceLocation candidate : candidateLocations(soundLocation, true)) {
                var resOpt = this.resourceManager.getResource(candidate);
                if (resOpt.isEmpty()) continue;
                try (InputStream is = resOpt.get().open()) {
                    if (!candidate.getPath().endsWith(".ogg")) {
                        byte[] bytes = is.readAllBytes();
                        if (isWrapper) {
                            return new LoopingAudioStream(in -> {
                                byte[] loopBytes = in.readAllBytes();
                                AudioStream s = MiniaudioResourceManager.openStream(loopBytes);
                                if (s == null) throw new IOException("Miniaudio stream open failed: " + candidate);
                                return s;
                            }, new java.io.ByteArrayInputStream(bytes));
                        }
                        AudioStream stream = MiniaudioResourceManager.openStream(bytes);
                        if (stream != null) {
                            return stream;
                        }
                    } else {
                        InputStream raw = this.resourceManager.open(candidate);
                        return isWrapper ? new LoopingAudioStream(OggAudioStream::new, raw) : new OggAudioStream(raw);
                    }
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }
            throw new CompletionException(new IOException("Missing streaming sound resource: " + soundLocation));
        }, Util.backgroundExecutor());
    }
}
