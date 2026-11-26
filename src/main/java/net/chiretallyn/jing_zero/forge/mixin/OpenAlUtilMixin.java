package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.audio.OpenAlUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import javax.sound.sampled.AudioFormat;

/**
 * Eliminates all static/dynamic references to {@code org.lwjgl.openal.AL10} and
 * {@code org.lwjgl.openal.ALC10} inside {@link OpenAlUtil}.
 */
@Mixin(value = OpenAlUtil.class, remap = false)
public class OpenAlUtilMixin {

    /**
     * @author JingZero
     * @reason Disable OpenAL error polling in 100% Miniaudio mode
     */
    @Overwrite(aliases = {"m_83787_", "checkALError"})
    static boolean checkALError(String operationState) {
        return false;
    }

    /**
     * @author JingZero
     * @reason Disable OpenAL context error polling in 100% Miniaudio mode
     */
    @Overwrite(aliases = {"m_83784_", "checkALCError"})
    static boolean checkALCError(long deviceHandle, String operationState) {
        return false;
    }

    /**
     * @author JingZero
     * @reason Return standard PCM format codes without touching AL10 constants
     */
    @Overwrite(aliases = {"m_83789_", "audioFormatToOpenAl"})
    static int audioFormatToOpenAl(AudioFormat format) {
        int channels = format.getChannels();
        int sampleSize = format.getSampleSizeInBits();
        if (channels == 1) {
            if (sampleSize == 8) return 0x1100;
            if (sampleSize == 16) return 0x1101;
        } else if (channels == 2) {
            if (sampleSize == 8) return 0x1102;
            if (sampleSize == 16) return 0x1103;
        }
        return 0x1103;
    }
}
