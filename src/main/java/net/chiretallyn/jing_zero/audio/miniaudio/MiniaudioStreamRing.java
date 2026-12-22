package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.types.ma_pcm_rb;

import javax.sound.sampled.AudioFormat;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lock-free native SPSC PCM ring buffer wrapping Miniaudio's {@code ma_pcm_rb} data source.
 * <p>
 * Producer writes happen strictly on Minecraft's audio stream thread; consumer reads execute
 * purely inside native C {@code miniaudio.dll} without a single JVM upcall or lock contention.
 */
public final class MiniaudioStreamRing implements AutoCloseable {

    private final Arena arena;
    private final MemorySegment rbSegment;
    private final MemorySegment tmpFramesPtr;
    private final MemorySegment tmpBufferPtr;
    private final int channels;
    private final int sampleRate;
    private final int capacityFrames;
    private final boolean float32;
    private final int frameStrideBytes;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile boolean streamEof = false;

    public MiniaudioStreamRing(AudioFormat format, int capacitySeconds) {
        this.channels = Math.max(1, format.getChannels());
        this.sampleRate = Math.max(8000, Math.round(format.getSampleRate()));
        this.float32 = (format.getEncoding() == AudioFormat.Encoding.PCM_FLOAT)
                || format.getSampleSizeInBits() >= 24
                || this.sampleRate >= 48000;
        this.frameStrideBytes = this.channels * (this.float32 ? 4 : 2);
        this.capacityFrames = Math.max(sampleRate * Math.max(2, capacitySeconds), sampleRate * 4);

        this.arena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
        try {
            this.rbSegment = arena.allocate(ma_pcm_rb.layout());
            this.tmpFramesPtr = arena.allocate(ValueLayout.JAVA_INT);
            this.tmpBufferPtr = arena.allocate(ValueLayout.ADDRESS);

            int rc = Miniaudio.ma_pcm_rb_init(
                    this.float32 ? Miniaudio.ma_format_f32() : Miniaudio.ma_format_s16(),
                    this.channels,
                    this.capacityFrames,
                    MemorySegment.NULL,
                    MemorySegment.NULL,
                    this.rbSegment
            );
            if (rc != Miniaudio.MA_SUCCESS()) {
                throw new IllegalStateException("ma_pcm_rb_init failed with error " + rc);
            }
            Miniaudio.ma_pcm_rb_set_sample_rate(this.rbSegment, this.sampleRate);
        } catch (Throwable t) {
            arena.close();
            throw t;
        }
    }

    public MemorySegment getDataSourceSegment() {
        return rbSegment;
    }

    public int getChannels() {
        return channels;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public int getCapacityFrames() {
        return capacityFrames;
    }

    public int availableReadFrames() {
        if (closed.get()) return 0;
        return Math.max(0, Miniaudio.ma_pcm_rb_available_read(rbSegment));
    }

    public int availableWriteFrames() {
        if (closed.get()) return 0;
        return Math.max(0, Miniaudio.ma_pcm_rb_available_write(rbSegment));
    }

    public void markEof() {
        this.streamEof = true;
    }

    public boolean isEof() {
        return streamEof;
    }

    public boolean isDrainedAndEof() {
        return streamEof && availableReadFrames() <= 0;
    }

    /**
     * Converts and writes PCM chunk frames into {@code ma_pcm_rb}, wrapping cleanly across buffer end.
     *
     * @return number of frames written into the native ring buffer
     */
    public int writeChunk(ByteBuffer rawChunk, AudioFormat format) {
        if (closed.get() || rawChunk == null || !rawChunk.hasRemaining()) {
            return 0;
        }
        int bits = Math.max(8, format.getSampleSizeInBits());
        int srcBytesPerFrame = channels * Math.max(1, bits / 8);
        int totalFrames = rawChunk.remaining() / srcBytesPerFrame;
        if (totalFrames <= 0) {
            return 0;
        }

        // Convert incoming chunk into native LE s16 or f32 off-heap staging segment once, then wrap-copy into ring
        long stagingBytes = (long) totalFrames * frameStrideBytes;
        try (Arena stageArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment staging = stageArena.allocate(stagingBytes, 16L);
            if (float32) {
                MiniaudioSoundBuffer.convertPcmToNativeF32(rawChunk.slice(), format, staging, totalFrames, channels);
            } else {
                MiniaudioSoundBuffer.convertPcmToNativeS16(rawChunk.slice(), format, staging, totalFrames, channels);
            }

            int writtenTotal = 0;
            int remaining = totalFrames;
            long byteOffset = 0L;

            while (remaining > 0 && !closed.get()) {
                int availWrite = availableWriteFrames();
                if (availWrite <= 0) break;

                int req = Math.min(remaining, availWrite);
                tmpFramesPtr.set(ValueLayout.JAVA_INT, 0L, req);
                int rc = Miniaudio.ma_pcm_rb_acquire_write(rbSegment, tmpFramesPtr, tmpBufferPtr);
                if (rc != Miniaudio.MA_SUCCESS()) break;

                int acquired = tmpFramesPtr.get(ValueLayout.JAVA_INT, 0L);
                if (acquired <= 0) break;

                MemorySegment dstPtr = tmpBufferPtr.get(ValueLayout.ADDRESS, 0L);
                long copyBytes = (long) acquired * frameStrideBytes;
                MemorySegment dstSlice = dstPtr.reinterpret(copyBytes);
                MemorySegment.copy(staging, byteOffset, dstSlice, 0L, copyBytes);

                Miniaudio.ma_pcm_rb_commit_write(rbSegment, acquired);
                writtenTotal += acquired;
                remaining -= acquired;
                byteOffset += copyBytes;
            }
            return writtenTotal;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            Miniaudio.ma_pcm_rb_uninit(rbSegment);
        } catch (Throwable ignored) {
        }
        try {
            arena.close();
        } catch (Throwable ignored) {
        }
    }
}
