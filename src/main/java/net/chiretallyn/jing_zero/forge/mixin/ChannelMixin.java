package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.audio.Channel;
import com.mojang.blaze3d.audio.SoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioChannelAccessor;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioSoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioSoundBufferAccessor;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioStreamRing;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioVoice;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import javax.annotation.Nullable;
import javax.sound.sampled.AudioFormat;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Replaces 100% of OpenAL {@code AL10} source/queue calls inside {@link Channel}
 * with {@link MiniaudioVoice}, native {@code ma_audio_buffer}, and {@link MiniaudioStreamRing}
 * ({@code ma_pcm_rb}) + per-voice DSP occlusion &amp; reverb sends.
 */
@Mixin(value = Channel.class, remap = false)
public abstract class ChannelMixin implements MiniaudioChannelAccessor {

    @Shadow(aliases = {"f_83641_"})
    @Final
    private static Logger LOGGER;
    @Shadow(aliases = {"f_83645_"})
    @Nullable
    private AudioStream stream;
    @Shadow(aliases = {"f_83644_"})
    private int streamingBufferSize;

    @Unique
    @Nullable
    private MiniaudioVoice jingZero$voice;
    @Unique
    @Nullable
    private MiniaudioStreamRing jingZero$ring;
    @Unique
    @Nullable
    private ByteBuffer jingZero$pendingStreamChunk;
    @Unique
    private AudioFormat jingZero$streamFormat;
    @Unique
    private boolean jingZero$bypassDsp = false;
    @Unique
    private MiniaudioAudioEngine.CategoryBus jingZero$categoryBus = MiniaudioAudioEngine.CategoryBus.MASTER;
    @Unique
    private MiniaudioVoice.AcousticProfile jingZero$acousticProfile = MiniaudioVoice.AcousticProfile.NORMAL;
    @Unique
    private boolean jingZero$destroyed = false;

    /**
     * @author JingZero
     * @reason Create Miniaudio-backed Channel without OpenAL AL10.alGenSources
     */
    @Nullable
    @Overwrite(aliases = {"m_83649_", "create"})
    static Channel create() {
        MiniaudioVoice voice = MiniaudioAudioEngine.getInstance().acquireVoice(false);
        if (voice == null) return null;
        try {
            Channel ch = MiniaudioChannelAccessor.Factory.newChannelInstance(1);
            ((MiniaudioChannelAccessor) ch).jingZero$bindVoice(voice);
            return ch;
        } catch (Throwable t) {
            MiniaudioAudioEngine.getInstance().releaseVoice(voice);
            return null;
        }
    }

    /**
     * @author JingZero
     * @reason Pure audio format frame byte calculation helper
     */
    @Overwrite(aliases = {"m_83660_", "calculateBufferSize"})
    private static int calculateBufferSize(AudioFormat format, int seconds) {
        return (int) ((float) (seconds * format.getSampleSizeInBits()) / 8.0F * (float) format.getChannels() * format.getSampleRate());
    }

    @Override
    public void jingZero$setSoundAcoustics(float gainMultiplier, float maxDistance, float rolloff) {
        if (this.jingZero$voice != null && !this.jingZero$voice.isDestroyed()) {
            this.jingZero$voice.applyAcousticOverride(gainMultiplier, maxDistance, rolloff);
        }
    }

    @Override
    public void jingZero$bindVoice(MiniaudioVoice voice) {
        this.jingZero$voice = voice;
        if (voice != null) {
            if (this.jingZero$bypassDsp) {
                voice.setBypassAcousticDsp(true);
            }
            if (this.jingZero$categoryBus != MiniaudioAudioEngine.CategoryBus.MASTER) {
                voice.setCategoryBus(this.jingZero$categoryBus);
            }
            if (this.jingZero$acousticProfile != MiniaudioVoice.AcousticProfile.NORMAL) {
                voice.setAcousticProfile(this.jingZero$acousticProfile);
            }
        }
    }

    @Override
    public void jingZero$setBypassAcousticDsp(boolean bypass) {
        this.jingZero$bypassDsp = bypass;
        if (this.jingZero$voice != null) {
            this.jingZero$voice.setBypassAcousticDsp(bypass);
        }
    }

    @Override
    public void jingZero$setCategoryBus(MiniaudioAudioEngine.CategoryBus bus) {
        MiniaudioAudioEngine.CategoryBus resolved = (bus != null) ? bus : MiniaudioAudioEngine.CategoryBus.MASTER;
        this.jingZero$categoryBus = resolved;
        if (this.jingZero$voice != null) {
            this.jingZero$voice.setCategoryBus(resolved);
        }
    }

    @Override
    public void jingZero$setAcousticProfile(MiniaudioVoice.AcousticProfile profile) {
        MiniaudioVoice.AcousticProfile resolved = (profile != null) ? profile : MiniaudioVoice.AcousticProfile.NORMAL;
        this.jingZero$acousticProfile = resolved;
        if (this.jingZero$voice != null) {
            this.jingZero$voice.setAcousticProfile(resolved);
        }
    }

    @Override
    public void jingZero$setDirectionalCone(
            float dirX, float dirY, float dirZ,
            float innerAngleDeg, float outerAngleDeg, float outerGain) {
        if (this.jingZero$voice != null) {
            this.jingZero$voice.setDirectionalCone(dirX, dirY, dirZ, innerAngleDeg, outerAngleDeg, outerGain);
        }
    }

    @Unique
    private MiniaudioVoice jingZero$ensureVoice() {
        if (this.jingZero$destroyed) {
            return null;
        }
        if (this.jingZero$voice == null) {
            this.jingZero$voice = MiniaudioAudioEngine.getInstance().acquireVoice(false);
            if (this.jingZero$voice != null) {
                if (this.jingZero$bypassDsp) {
                    this.jingZero$voice.setBypassAcousticDsp(true);
                }
                if (this.jingZero$categoryBus != MiniaudioAudioEngine.CategoryBus.MASTER) {
                    this.jingZero$voice.setCategoryBus(this.jingZero$categoryBus);
                }
                if (this.jingZero$acousticProfile != MiniaudioVoice.AcousticProfile.NORMAL) {
                    this.jingZero$voice.setAcousticProfile(this.jingZero$acousticProfile);
                }
            }
        }
        return this.jingZero$voice;
    }

    /**
     * @author JingZero
     * @reason Tear down Miniaudio voice and AudioStream cleanly without OpenAL
     */
    @Overwrite(aliases = {"m_83665_", "destroy"})
    public void destroy() {
        this.jingZero$destroyed = true;
        this.jingZero$pendingStreamChunk = null;
        if (this.stream != null) {
            try {
                this.stream.close();
            } catch (IOException e) {
                LOGGER.error("Failed to close audio stream", e);
            }
            this.stream = null;
        }
        this.jingZero$ring = null;
        if (this.jingZero$voice != null) {
            MiniaudioAudioEngine.getInstance().releaseVoice(this.jingZero$voice);
            this.jingZero$voice = null;
        }
    }

    /**
     * @author JingZero
     * @reason Route play command to Miniaudio ma_sound_start
     */
    @Overwrite(aliases = {"m_83672_", "play"})
    public void play() {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null) v.play();
    }

    /**
     * @author JingZero
     * @reason Return OpenAL-equivalent state IDs cleanly from Miniaudio voice state machine
     */
    @Overwrite(aliases = {"m_83683_", "getState"})
    private int getState() {
        MiniaudioVoice v = this.jingZero$voice;
        return (v != null) ? v.getState() : MiniaudioVoice.STATE_STOPPED;
    }

    /**
     * @author JingZero
     * @reason Pause Miniaudio voice cleanly
     */
    @Overwrite(aliases = {"m_83677_", "pause"})
    public void pause() {
        if (this.jingZero$voice != null) this.jingZero$voice.pause();
    }

    /**
     * @author JingZero
     * @reason Unpause Miniaudio voice cleanly
     */
    @Overwrite(aliases = {"m_83678_", "unpause"})
    public void unpause() {
        if (this.jingZero$voice != null) this.jingZero$voice.unpause();
    }

    /**
     * @author JingZero
     * @reason Stop Miniaudio voice cleanly
     */
    @Overwrite(aliases = {"m_83679_", "stop"})
    public void stop() {
        if (this.jingZero$voice != null) this.jingZero$voice.stop();
    }

    /**
     * @author JingZero
     * @reason Query Miniaudio voice active playback status
     */
    @Overwrite(aliases = {"m_166126_", "playing"})
    public boolean playing() {
        return getState() == MiniaudioVoice.STATE_PLAYING;
    }

    /**
     * @author JingZero
     * @reason Query Miniaudio voice completion/stopped state
     */
    @Overwrite(aliases = {"m_83680_", "stopped"})
    public boolean stopped() {
        return getState() == MiniaudioVoice.STATE_STOPPED;
    }

    /**
     * @author JingZero
     * @reason Update Miniaudio 3D source coordinates cleanly
     */
    @Overwrite(aliases = {"m_83654_", "setSelfPosition"})
    public void setSelfPosition(Vec3 pos) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null && pos != null) {
            v.setPosition((float) pos.x, (float) pos.y, (float) pos.z);
        }
    }

    /**
     * @author JingZero
     * @reason Update Miniaudio source playback pitch
     */
    @Overwrite(aliases = {"m_83650_", "setPitch"})
    public void setPitch(float pitch) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null) v.setPitch(pitch);
    }

    /**
     * @author JingZero
     * @reason Update Miniaudio looping flag
     */
    @Overwrite(aliases = {"m_83663_", "setLooping"})
    public void setLooping(boolean looping) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null) v.setLooping(looping);
    }

    /**
     * @author JingZero
     * @reason Update Miniaudio source volume
     */
    @Overwrite(aliases = {"m_83666_", "setVolume"})
    public void setVolume(float volume) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null) v.setVolume(volume);
    }

    /**
     * @author JingZero
     * @reason Disable distance attenuation on this Miniaudio voice
     */
    @Overwrite(aliases = {"m_83681_", "disableAttenuation"})
    public void disableAttenuation() {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null) v.disableAttenuation();
    }

    /**
     * @author JingZero
     * @reason Configure distance attenuation rolloff range for Miniaudio spatializer
     */
    @Overwrite(aliases = {"m_83673_", "linearAttenuation"})
    public void linearAttenuation(float distance) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null) v.linearAttenuation(distance);
    }

    /**
     * @author JingZero
     * @reason Configure listener-relative (2D) vs world-absolute (3D) positioning
     */
    @Overwrite(aliases = {"m_83670_", "setRelative"})
    public void setRelative(boolean relative) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v != null) v.setRelative(relative);
    }

    /**
     * @author JingZero
     * @reason Attach off-heap Panama MiniaudioSoundBuffer zero-copy to MiniaudioVoice
     */
    @Overwrite(aliases = {"m_83656_", "attachStaticBuffer"})
    public void attachStaticBuffer(SoundBuffer soundBuffer) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v == null || soundBuffer == null) return;
        MiniaudioSoundBuffer maBuf = ((MiniaudioSoundBufferAccessor) soundBuffer).jingZero$getOrCreateMiniaudioBuffer();
        if (maBuf != null) {
            v.attachStaticBuffer(maBuf);
        }
    }

    /**
     * @author JingZero
     * @reason Stream AudioStream chunks directly into lock-free native ma_pcm_rb ring buffer
     */
    @Overwrite(aliases = {"m_83658_", "attachBufferStream"})
    public void attachBufferStream(AudioStream stream) {
        MiniaudioVoice v = jingZero$ensureVoice();
        if (v == null || stream == null) return;

        if (this.stream != null && this.stream != stream) {
            try {
                this.stream.close();
            } catch (IOException ignored) {
            }
        }
        this.stream = stream;
        AudioFormat fmt = stream.getFormat();
        this.jingZero$streamFormat = fmt;
        this.streamingBufferSize = calculateBufferSize(fmt, 1);

        MiniaudioStreamRing ring = new MiniaudioStreamRing(fmt, 6);
        this.jingZero$ring = ring;
        jingZero$pumpFramesIntoRing(4);
        v.attachStreamRing(ring);
    }

    /**
     * @author JingZero
     * @reason Pump PCM chunks cleanly into native ma_pcm_rb without AL10 buffer queues
     */
    @Overwrite(aliases = {"m_83652_", "pumpBuffers"})
    private void pumpBuffers(int count) {
        jingZero$pumpFramesIntoRing(count);
    }

    /**
     * @author JingZero
     * @reason Top up lock-free Miniaudio streaming ring buffer cleanly on scheduleTick
     */
    @Overwrite(aliases = {"m_83682_", "updateStream"})
    public void updateStream() {
        if (this.jingZero$destroyed) return;
        MiniaudioStreamRing ring = this.jingZero$ring;
        if (this.stream == null || ring == null || ring.isEof()) {
            return;
        }
        int targetHighWater = ring.getSampleRate() * 3;
        if (this.jingZero$pendingStreamChunk != null || ring.availableReadFrames() < targetHighWater) {
            jingZero$pumpFramesIntoRing(2);
        }
    }

    /**
     * @author JingZero
     * @reason No-op OpenAL unqueue count (ma_pcm_rb handles read pointers atomically in C)
     */
    @Overwrite(aliases = {"m_83684_", "removeProcessedBuffers"})
    private int removeProcessedBuffers() {
        return 0;
    }

    @Unique
    private boolean jingZero$flushPendingChunk(MiniaudioStreamRing ring) {
        ByteBuffer buf = this.jingZero$pendingStreamChunk;
        if (buf == null || !buf.hasRemaining()) {
            this.jingZero$pendingStreamChunk = null;
            return true;
        }
        AudioFormat fmt = this.jingZero$streamFormat;
        int channels = Math.max(1, fmt.getChannels());
        int bits = Math.max(8, fmt.getSampleSizeInBits());
        int bytesPerFrame = channels * Math.max(1, bits / 8);
        int written = ring.writeChunk(buf, fmt);
        int consumedBytes = written * bytesPerFrame;
        if (consumedBytes > 0) {
            buf.position(Math.min(buf.limit(), buf.position() + consumedBytes));
        }
        if (buf.remaining() < bytesPerFrame) {
            this.jingZero$pendingStreamChunk = null;
            return true;
        }
        return false;
    }

    @Unique
    private void jingZero$pumpFramesIntoRing(int maxChunks) {
        MiniaudioStreamRing ring = this.jingZero$ring;
        if (this.jingZero$destroyed || this.stream == null || ring == null || ring.isEof()) return;

        try {
            int maxBuffered = ring.getSampleRate() * 4;
            if (this.jingZero$pendingStreamChunk != null && !jingZero$flushPendingChunk(ring)) {
                return;
            }
            for (int i = 0; i < maxChunks; i++) {
                if (ring.availableReadFrames() >= maxBuffered) break;
                ByteBuffer buf = this.stream.read(this.streamingBufferSize);
                if (buf == null || !buf.hasRemaining()) {
                    ring.markEof();
                    break;
                }
                this.jingZero$pendingStreamChunk = buf;
                if (!jingZero$flushPendingChunk(ring)) {
                    break;
                }
            }
        } catch (IOException e) {
            LOGGER.error("Failed to read from audio stream", e);
            ring.markEof();
        }
    }
}
