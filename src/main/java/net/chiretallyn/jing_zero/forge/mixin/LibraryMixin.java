package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.audio.Channel;
import com.mojang.blaze3d.audio.Library;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioChannelAccessor;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioVoice;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import javax.annotation.Nullable;
import java.util.List;
import java.util.OptionalLong;

/**
 * Replaces 100% of Minecraft's OpenAL {@link Library} implementation with JingZero's
 * bare-metal Miniaudio 0.11.26 multichannel engine (2.0 / 4.0 / 5.1 Z906 / 7.1).
 * <p>
 * {@code org.lwjgl.openal.ALC10}, {@code ALC11}, {@code AL}, and {@code EXTHrtf} are never invoked.
 */
@Mixin(value = Library.class, remap = false)
public abstract class LibraryMixin {

    @Shadow(aliases = {"f_83685_"})
    @Final
    static Logger LOGGER;

    /**
     * @author JingZero
     * @reason Query default playback device directly from Miniaudio without ALC
     */
    @Nullable
    @Overwrite(aliases = {"m_193468_", "getDefaultDeviceName"})
    public static String getDefaultDeviceName() {
        String name = MiniaudioDeviceManager.getDefaultDeviceName();
        return name == null || name.isEmpty() ? null : name;
    }

    /**
     * @author JingZero
     * @reason Stub legacy OpenAL device handle lookup cleanly
     */
    @Overwrite(aliases = {"m_193472_", "openDeviceOrFallback"})
    private static long openDeviceOrFallback(@Nullable String deviceName) {
        return 1L;
    }

    /**
     * @author JingZero
     * @reason Stub legacy OpenAL device open cleanly
     */
    @Overwrite(aliases = {"m_193475_", "tryOpenDevice"})
    private static OptionalLong tryOpenDevice(String deviceName) {
        return OptionalLong.of(1L);
    }

    /**
     * @author JingZero
     * @reason Route audio engine startup 100% to Miniaudio multichannel backend without OpenAL
     */
    @Overwrite(aliases = {"m_231084_", "init"})
    public void init(@Nullable String deviceName, boolean enableDirectionalAudio) {
        MiniaudioAudioEngine engine = MiniaudioAudioEngine.getInstance();
        boolean ok = engine.initialize(deviceName);
        if (!ok) {
            LOGGER.error("[JingZero-Audio] Miniaudio engine initialization failed for device: {}", deviceName);
            throw new IllegalStateException("Failed to initialize Miniaudio audio engine");
        }
    }

    /**
     * @author JingZero
     * @reason Disable OpenAL EXTHrtf completely (speaker VBAP / Embree CPU ART handles spatialization)
     */
    @Overwrite(aliases = {"m_241879_", "setHrtf"})
    private void setHrtf(boolean enable) {
        // Intentional no-op: OpenAL EXTHrtf disabled in favor of Miniaudio multichannel VBAP & Embree CPU ART
    }

    /**
     * @author JingZero
     * @reason Report active Miniaudio source pool capacity
     */
    @Overwrite(aliases = {"m_83703_", "getChannelCount"})
    private int getChannelCount() {
        return MiniaudioAudioEngine.MAX_STATIC_VOICES + MiniaudioAudioEngine.MAX_STREAMING_VOICES;
    }

    /**
     * @author JingZero
     * @reason Query active playback device name from Miniaudio engine without ALC
     */
    @Overwrite(aliases = {"m_193471_", "getCurrentDeviceName"})
    public String getCurrentDeviceName() {
        String name = MiniaudioAudioEngine.getInstance().getActiveDeviceName();
        return (name == null || name.isEmpty()) ? "Unknown" : name;
    }

    /**
     * @author JingZero
     * @reason Detect system default audio endpoint changes via Miniaudio without ALC
     */
    @Overwrite(aliases = {"m_193474_", "hasDefaultDeviceChanged"})
    public synchronized boolean hasDefaultDeviceChanged() {
        return MiniaudioAudioEngine.getInstance().hasDefaultDeviceChanged();
    }

    /**
     * @author JingZero
     * @reason Shut down Miniaudio engine deterministically without ALC cleanup
     */
    @Overwrite(aliases = {"m_83699_", "cleanup"})
    public void cleanup() {
        MiniaudioAudioEngine.getInstance().shutdown();
    }

    /**
     * @author JingZero
     * @reason Acquire a Miniaudio voice instead of AL10.alGenSources
     */
    @Nullable
    @Overwrite(aliases = {"m_83697_", "acquireChannel"})
    public Channel acquireChannel(Library.Pool pool) {
        boolean streaming = (pool == Library.Pool.STREAMING);
        MiniaudioVoice voice = MiniaudioAudioEngine.getInstance().acquireVoice(streaming);
        if (voice == null) {
            return null;
        }
        try {
            Channel ch = MiniaudioChannelAccessor.Factory.newChannelInstance(streaming ? 2 : 1);
            ((MiniaudioChannelAccessor) (Object) ch).jingZero$bindVoice(voice);
            return ch;
        } catch (Throwable t) {
            MiniaudioAudioEngine.getInstance().releaseVoice(voice);
            LOGGER.error("[JingZero-Audio] Failed constructing Miniaudio Channel wrapper", t);
            return null;
        }
    }

    /**
     * @author JingZero
     * @reason Release Miniaudio voice back to engine pool cleanly
     */
    @Overwrite(aliases = {"m_83695_", "releaseChannel"})
    public void releaseChannel(Channel channel) {
        if (channel == null) return;
        channel.destroy();
    }

    /**
     * @author JingZero
     * @reason Provide live Miniaudio + Embree CPU ART diagnostics in F3 / debug overlay
     */
    @Overwrite(aliases = {"m_83701_", "getDebugString"})
    public String getDebugString() {
        return MiniaudioAudioEngine.getInstance().getDebugString();
    }

    /**
     * @author JingZero
     * @reason Enumerate OS playback endpoints via Miniaudio ma_context_get_devices
     */
    @Overwrite(aliases = {"m_193477_", "getAvailableSoundDevices"})
    public List<String> getAvailableSoundDevices() {
        return MiniaudioDeviceManager.getAvailableDeviceNames();
    }

    /**
     * @author JingZero
     * @reason Monitor endpoint disconnection via Miniaudio without ALC_EXT_disconnect
     */
    @Overwrite(aliases = {"m_193478_", "isCurrentDeviceDisconnected"})
    public boolean isCurrentDeviceDisconnected() {
        return MiniaudioAudioEngine.getInstance().isCurrentDeviceDisconnected();
    }
}
