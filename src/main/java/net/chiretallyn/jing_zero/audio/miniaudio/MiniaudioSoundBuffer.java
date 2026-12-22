package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.miniaudio.Miniaudio;

import javax.annotation.Nullable;
import javax.sound.sampled.AudioFormat;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Reference-counted off-heap native PCM sample buffer stored in a Panama {@link Arena}.
 * <p>
 * Completely replaces OpenAL {@code AL10.alGenBuffers} / {@code alBufferData} while allowing any
 * number of concurrent {@link MiniaudioVoice} instances to share the immutable PCM frame data zero-copy
 * (each voice owning an independent {@code ma_audio_buffer} read cursor).
 */
public final class MiniaudioSoundBuffer {

    private static final AtomicLong BUFFER_ID_GEN = new AtomicLong(1L);

    private final Arena arena;
    private final MemorySegment pcmSegment;
    private final int maFormat;
    private final int channels;
    private final int sampleRate;
    private final long frameCount;
    private final String resourceKey;
    private volatile MiniaudioResourceManager registeredManager;

    private final AtomicInteger refCount = new AtomicInteger(1);
    private final AtomicBoolean disposed = new AtomicBoolean(false);

    private MiniaudioSoundBuffer(
            Arena arena,
            MemorySegment pcmSegment,
            int maFormat,
            int channels,
            int sampleRate,
            long frameCount) {
        this.arena = arena;
        this.pcmSegment = pcmSegment;
        this.maFormat = maFormat;
        this.channels = channels;
        this.sampleRate = sampleRate;
        this.frameCount = frameCount;
        this.resourceKey = "jz_pcm_" + BUFFER_ID_GEN.getAndIncrement();
    }

    @Nullable
    public static MiniaudioSoundBuffer create(@Nullable ByteBuffer rawData, @Nullable AudioFormat format) {
        if (rawData == null || format == null) return null;
        ByteBuffer dup = rawData.slice();
        int remaining = dup.remaining();
        int channels = Math.max(1, format.getChannels());
        int bits = format.getSampleSizeInBits();
        int sampleRate = Math.max(8000, Math.round(format.getSampleRate()));
        int srcBytesPerSample = Math.max(1, bits / 8);
        long frameCount = remaining / ((long) channels * srcBytesPerSample);
        if (frameCount <= 0) {
            return null;
        }

        // Preserve full >120 dB float32 dynamic range for 24-bit and ultra-hi-res (>48 kHz, e.g. 96 kHz SoXR) assets
        boolean useFloat32 = (bits == 24) || (sampleRate > 48000);
        return createInternal(dup, format, channels, sampleRate, frameCount, useFloat32);
    }

    @Nullable
    public static MiniaudioSoundBuffer createFloat32(@Nullable ByteBuffer rawData, @Nullable AudioFormat format) {
        if (rawData == null || format == null) return null;
        ByteBuffer dup = rawData.slice();
        int remaining = dup.remaining();
        int channels = Math.max(1, format.getChannels());
        int bits = format.getSampleSizeInBits();
        int sampleRate = Math.max(8000, Math.round(format.getSampleRate()));
        int srcBytesPerSample = Math.max(1, bits / 8);
        long frameCount = remaining / ((long) channels * srcBytesPerSample);
        if (frameCount <= 0) {
            return null;
        }
        return createInternal(dup, format, channels, sampleRate, frameCount, true);
    }

    private static MiniaudioSoundBuffer createInternal(
            ByteBuffer dup, AudioFormat format, int channels, int sampleRate, long frameCount, boolean useFloat32) {
        long dstBytes = frameCount * channels * (useFloat32 ? 4L : 2L);
        Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
        try {
            MemorySegment pcmSeg = arena.allocate(dstBytes, 16L);
            if (useFloat32) {
                convertPcmToNativeF32(dup, format, pcmSeg, frameCount, channels);
            } else {
                convertPcmToNativeS16(dup, format, pcmSeg, frameCount, channels);
            }
            int maFmt = useFloat32 ? Miniaudio.ma_format_f32() : Miniaudio.ma_format_s16();
            MiniaudioSoundBuffer buf = new MiniaudioSoundBuffer(arena, pcmSeg, maFmt, channels, sampleRate, frameCount);
            MiniaudioResourceManager rm = MiniaudioAudioEngine.getInstance().getResourceManager();
            if (rm != null && rm.isReady() && rm.registerDecodedBuffer(buf.resourceKey, buf)) {
                buf.registeredManager = rm;
            }
            return buf;
        } catch (Throwable t) {
            arena.close();
            throw t;
        }
    }

    public static void convertPcmToNativeS16(
            ByteBuffer src,
            AudioFormat format,
            MemorySegment dstS16,
            long frameCount,
            int channels) {
        long sampleCount = frameCount * channels;
        int bits = format.getSampleSizeInBits();
        AudioFormat.Encoding enc = format.getEncoding();

        if (bits == 16 && !format.isBigEndian() && enc == AudioFormat.Encoding.PCM_SIGNED) {
            long byteLen = sampleCount * 2L;
            if (src.isDirect()) {
                MemorySegment.copy(MemorySegment.ofBuffer(src), 0L, dstS16, 0L, byteLen);
            } else if (src.hasArray()) {
                MemorySegment.copy(src.array(), src.arrayOffset() + src.position(),
                        dstS16, ValueLayout.JAVA_BYTE, 0L, (int) byteLen);
            } else {
                src.order(ByteOrder.LITTLE_ENDIAN);
                for (long i = 0; i < sampleCount; i++) {
                    dstS16.setAtIndex(ValueLayout.JAVA_SHORT, i, src.getShort());
                }
            }
            return;
        }

        if (bits == 16) {
            src.order(format.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
            boolean unsigned = (enc == AudioFormat.Encoding.PCM_UNSIGNED);
            for (long i = 0; i < sampleCount; i++) {
                int s = unsigned ? ((src.getShort() & 0xFFFF) - 32768) : src.getShort();
                dstS16.setAtIndex(ValueLayout.JAVA_SHORT, i, (short) s);
            }
            return;
        }

        if (bits == 8) {
            boolean unsigned = (enc == AudioFormat.Encoding.PCM_UNSIGNED);
            for (long i = 0; i < sampleCount; i++) {
                int b = src.get();
                int s16 = unsigned ? (((b & 0xFF) - 128) << 8) : (b << 8);
                dstS16.setAtIndex(ValueLayout.JAVA_SHORT, i, (short) s16);
            }
            return;
        }

        if (bits == 24) {
            boolean bigEndian = format.isBigEndian();
            for (long i = 0; i < sampleCount; i++) {
                int b0 = src.get() & 0xFF;
                int b1 = src.get() & 0xFF;
                int b2 = src.get() & 0xFF;
                int s24 = bigEndian ? ((b0 << 16) | (b1 << 8) | b2) : ((b2 << 16) | (b1 << 8) | b0);
                if ((s24 & 0x800000) != 0) s24 |= 0xFF000000;
                dstS16.setAtIndex(ValueLayout.JAVA_SHORT, i, (short) (s24 >> 8));
            }
            return;
        }

        if (bits == 32 && enc == AudioFormat.Encoding.PCM_FLOAT) {
            src.order(format.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
            for (long i = 0; i < sampleCount; i++) {
                float f = Math.max(-1.0f, Math.min(1.0f, src.getFloat()));
                dstS16.setAtIndex(ValueLayout.JAVA_SHORT, i, (short) Math.round(f * 32767.0f));
            }
            return;
        }

        // Generic fallback silence
        dstS16.fill((byte) 0);
    }

    public static void convertPcmToNativeF32(
            ByteBuffer src,
            AudioFormat format,
            MemorySegment dstF32,
            long frameCount,
            int channels) {
        long sampleCount = frameCount * channels;
        int bits = format.getSampleSizeInBits();
        AudioFormat.Encoding enc = format.getEncoding();

        if (bits == 32 && enc == AudioFormat.Encoding.PCM_FLOAT) {
            if (!format.isBigEndian()) {
                long byteLen = sampleCount * 4L;
                if (src.isDirect()) {
                    MemorySegment.copy(MemorySegment.ofBuffer(src), 0L, dstF32, 0L, byteLen);
                    return;
                } else if (src.hasArray()) {
                    MemorySegment.copy(src.array(), src.arrayOffset() + src.position(),
                            dstF32, ValueLayout.JAVA_BYTE, 0L, (int) byteLen);
                    return;
                }
            }
            src.order(format.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
            for (long i = 0; i < sampleCount; i++) {
                float f = src.getFloat();
                dstF32.setAtIndex(ValueLayout.JAVA_FLOAT, i, Float.isFinite(f) ? f : 0.0f);
            }
            return;
        }

        if (bits == 24) {
            boolean bigEndian = format.isBigEndian();
            for (long i = 0; i < sampleCount; i++) {
                int b0 = src.get() & 0xFF;
                int b1 = src.get() & 0xFF;
                int b2 = src.get() & 0xFF;
                int s24 = bigEndian ? ((b0 << 16) | (b1 << 8) | b2) : ((b2 << 16) | (b1 << 8) | b0);
                if ((s24 & 0x800000) != 0) s24 |= 0xFF000000;
                dstF32.setAtIndex(ValueLayout.JAVA_FLOAT, i, s24 * (1.0f / 8388608.0f));
            }
            return;
        }

        if (bits == 16) {
            src.order(format.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
            boolean unsigned = (enc == AudioFormat.Encoding.PCM_UNSIGNED);
            for (long i = 0; i < sampleCount; i++) {
                int s = unsigned ? ((src.getShort() & 0xFFFF) - 32768) : src.getShort();
                dstF32.setAtIndex(ValueLayout.JAVA_FLOAT, i, s * (1.0f / 32768.0f));
            }
            return;
        }

        if (bits == 8) {
            boolean unsigned = (enc == AudioFormat.Encoding.PCM_UNSIGNED);
            for (long i = 0; i < sampleCount; i++) {
                int b = src.get();
                int s = unsigned ? ((b & 0xFF) - 128) : b;
                dstF32.setAtIndex(ValueLayout.JAVA_FLOAT, i, s * (1.0f / 128.0f));
            }
            return;
        }

        dstF32.fill((byte) 0);
    }

    public boolean retain() {
        while (true) {
            int cur = refCount.get();
            if (cur <= 0 || disposed.get()) return false;
            if (refCount.compareAndSet(cur, cur + 1)) return true;
        }
    }

    public void release() {
        if (refCount.decrementAndGet() <= 0) {
            if (disposed.compareAndSet(false, true)) {
                MiniaudioResourceManager rm = this.registeredManager;
                this.registeredManager = null;
                if (rm != null) {
                    try {
                        rm.unregisterBuffer(resourceKey);
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    arena.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public String getResourceKey() {
        return resourceKey;
    }

    public MemorySegment getPcmSegment() {
        return pcmSegment;
    }

    public int getMaFormat() {
        return maFormat;
    }

    public int getChannels() {
        return channels;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public long getFrameCount() {
        return frameCount;
    }

    public boolean isDisposed() {
        return disposed.get();
    }
}
