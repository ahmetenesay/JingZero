package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.config.ma_resource_manager_config;
import net.chiretallyn.miniaudio.dsp.ma_decoder;
import net.chiretallyn.miniaudio.dsp.ma_ltrim_node;
import net.chiretallyn.miniaudio.types.ma_resource_manager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import javax.sound.sampled.AudioFormat;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Native Miniaudio {@code ma_resource_manager} + {@code ma_decoder} + {@code ma_ltrim_node} Subsystem.
 * <p>
 * Provides:
 * <ul>
 *   <li>Dedicated native C background job thread pool ({@code jobThreadCount = 2}) for async decoding &amp; streaming.</li>
 *   <li>Zero-copy decoded buffer registration ({@code ma_resource_manager_register_decoded_data}) so repeated sounds
 *       share a single off-heap PCM allocation inside {@code miniaudio.dll}.</li>
 *   <li>Direct native C decoding of WAV/MP3/FLAC byte payloads via {@code ma_decoder_init_memory} (sync &amp; async).</li>
 *   <li>Leading-silence trimmer nodes ({@code ma_ltrim_node}) for tight zero-latency percussive sound playback.</li>
 * </ul>
 */
public final class MiniaudioResourceManager implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-MiniaudioResMgr");
    private static final ExecutorService DECODE_EXECUTOR =
            net.chiretallyn.jing_zero.threading.TbbThreadingBridge.getAudioExecutor();

    private final Arena arena;
    private final MemorySegment resourceManagerSeg;
    private final int decodedChannels;
    private final int decodedSampleRate;
    private final int jobThreadCount;
    private final Set<String> registeredKeys = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final ReentrantReadWriteLock rmLock = new ReentrantReadWriteLock();

    public MiniaudioResourceManager(int channels, int sampleRate, boolean asyncJobThreads) {
        this.decodedChannels = Math.max(0, channels);
        this.decodedSampleRate = Math.max(0, sampleRate);
        this.jobThreadCount = asyncJobThreads ? 2 : 0;
        this.arena = TbbArena.ofShared();

        try {
            MemorySegment cfg = Miniaudio.ma_resource_manager_config_init(arena);
            ma_resource_manager_config.decodedFormat(cfg, Miniaudio.ma_format_f32());
            ma_resource_manager_config.decodedChannels(cfg, this.decodedChannels);
            ma_resource_manager_config.decodedSampleRate(cfg, this.decodedSampleRate);
            ma_resource_manager_config.jobThreadCount(cfg, this.jobThreadCount);
            if (!asyncJobThreads) {
                ma_resource_manager_config.flags(cfg, Miniaudio.MA_RESOURCE_MANAGER_FLAG_NO_THREADING());
            }

            MemorySegment rm = arena.allocate(ma_resource_manager.layout());
            int rc = Miniaudio.ma_resource_manager_init(cfg, rm);
            if (rc != Miniaudio.MA_SUCCESS()) {
                throw new IllegalStateException("ma_resource_manager_init failed with code " + rc);
            }
            this.resourceManagerSeg = rm;
        } catch (Throwable t) {
            close();
            throw t;
        }
    }

    /**
     * Decodes an in-memory encoded audio asset (WAV / FLAC / MP3) natively inside {@code miniaudio.dll}
     * via {@code ma_decoder_init_memory} into a reference-counted {@link MiniaudioSoundBuffer}.
     */
    @Nullable
    public static MiniaudioSoundBuffer decodeMemory(byte[] encodedBytes, int targetChannels, int targetSampleRate) {
        if (encodedBytes == null || encodedBytes.length == 0) return null;
        int outCh = Math.max(1, targetChannels);
        int outSr = Math.max(8000, targetSampleRate);

        try (Arena tmp = TbbArena.ofConfined()) {
            MemorySegment rawSeg = tmp.allocate(encodedBytes.length, 16L);
            MemorySegment.copy(encodedBytes, 0, rawSeg, ValueLayout.JAVA_BYTE, 0L, encodedBytes.length);

            MemorySegment decCfg = Miniaudio.ma_decoder_config_init(tmp, Miniaudio.ma_format_s16(), outCh, outSr);
            MemorySegment decoder = tmp.allocate(ma_decoder.layout());
            int rc = Miniaudio.ma_decoder_init_memory(rawSeg, encodedBytes.length, decCfg, decoder);
            if (rc != Miniaudio.MA_SUCCESS()) {
                return null;
            }
            try {
                MemorySegment pLen = tmp.allocate(ValueLayout.JAVA_LONG);
                long estFrames = 0L;
                if (Miniaudio.ma_decoder_get_length_in_pcm_frames(decoder, pLen) == Miniaudio.MA_SUCCESS()) {
                    estFrames = pLen.get(ValueLayout.JAVA_LONG, 0L);
                }
                int chunkFrames = (int) Math.max(1024L, Math.min(65536L, estFrames > 0 ? estFrames : 8192L));
                long frameStride = (long) outCh * 2L;
                MemorySegment chunkBuf = tmp.allocate((long) chunkFrames * frameStride, 16L);
                MemorySegment pRead = tmp.allocate(ValueLayout.JAVA_LONG);

                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream(
                        (int) Math.min(8 * 1024 * 1024L, Math.max(4096L, estFrames * frameStride)));
                byte[] copyTmp = new byte[(int) (chunkFrames * frameStride)];

                while (true) {
                    pRead.set(ValueLayout.JAVA_LONG, 0L, 0L);
                    int rRc = Miniaudio.ma_decoder_read_pcm_frames(decoder, chunkBuf, chunkFrames, pRead);
                    long got = pRead.get(ValueLayout.JAVA_LONG, 0L);
                    if (got > 0) {
                        int bytes = (int) (got * frameStride);
                        MemorySegment.copy(chunkBuf, ValueLayout.JAVA_BYTE, 0L, copyTmp, 0, bytes);
                        baos.write(copyTmp, 0, bytes);
                    }
                    if (rRc != Miniaudio.MA_SUCCESS() || got < chunkFrames) {
                        break;
                    }
                }
                byte[] pcmBytes = baos.toByteArray();
                if (pcmBytes.length == 0) return null;
                ByteBuffer bb = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN);
                AudioFormat fmt = new AudioFormat(outSr, 16, outCh, true, false);
                return MiniaudioSoundBuffer.create(bb, fmt);
            } finally {
                Miniaudio.ma_decoder_uninit(decoder);
            }
        } catch (Throwable t) {
            LOGGER.debug("[MiniaudioResourceManager] decodeMemory failed: {}", t.getMessage());
            return null;
        }
    }

    /**
     * Asynchronously decodes an in-memory encoded audio asset off the client thread.
     */
    public static CompletableFuture<MiniaudioSoundBuffer> decodeMemoryAsync(
            byte[] encodedBytes, int targetChannels, int targetSampleRate) {
        return CompletableFuture.supplyAsync(() -> decodeMemory(encodedBytes, targetChannels, targetSampleRate), DECODE_EXECUTOR);
    }

    /**
     * Initializes a native Miniaudio leading-silence trimmer node ({@code ma_ltrim_node}) inside
     * the supplied arena &amp; node graph.
     */
    @Nullable
    public static MemorySegment createLeadingSilenceTrimmer(
            Arena arena, MemorySegment nodeGraph, int channels, float threshold) {
        if (arena == null || nodeGraph == null || nodeGraph.equals(MemorySegment.NULL)) return null;
        try (Arena tmp = TbbArena.ofConfined()) {
            MemorySegment cfg = Miniaudio.ma_ltrim_node_config_init(tmp, Math.max(1, channels), Math.max(0.0f, threshold));
            MemorySegment node = arena.allocate(ma_ltrim_node.layout());
            int rc = Miniaudio.ma_ltrim_node_init(nodeGraph, cfg, MemorySegment.NULL, node);
            return (rc == Miniaudio.MA_SUCCESS()) ? node : null;
        }
    }

    public MemorySegment getSegment() {
        return closed.get() ? MemorySegment.NULL : resourceManagerSeg;
    }

    public int getJobThreadCount() {
        return jobThreadCount;
    }

    public boolean isReady() {
        return !closed.get() && resourceManagerSeg != null && !resourceManagerSeg.equals(MemorySegment.NULL);
    }

    /**
     * Registers an off-heap {@link MiniaudioSoundBuffer} into Miniaudio's native resource manager cache
     * via {@code ma_resource_manager_register_decoded_data}.
     */
    public boolean registerDecodedBuffer(String resourceName, MiniaudioSoundBuffer buffer) {
        if (resourceName == null || resourceName.isBlank() || buffer == null || buffer.isDisposed()) {
            return false;
        }
        rmLock.readLock().lock();
        try {
            if (!isReady()) return false;
            try (Arena tmp = TbbArena.ofConfined()) {
                MemorySegment cName = tmp.allocateFrom(resourceName);
                int rc = Miniaudio.ma_resource_manager_register_decoded_data(
                        resourceManagerSeg,
                        cName,
                        buffer.getPcmSegment(),
                        buffer.getFrameCount(),
                        buffer.getMaFormat(),
                        buffer.getChannels(),
                        buffer.getSampleRate()
                );
                if (rc == Miniaudio.MA_SUCCESS()) {
                    registeredKeys.add(resourceName);
                    return true;
                }
                return false;
            }
        } catch (Throwable t) {
            LOGGER.debug("[MiniaudioResourceManager] registerDecodedBuffer failed for {}: {}", resourceName, t.getMessage());
            return false;
        } finally {
            rmLock.readLock().unlock();
        }
    }

    public void unregisterBuffer(String resourceName) {
        if (resourceName == null) return;
        rmLock.readLock().lock();
        try {
            if (!isReady() || !registeredKeys.remove(resourceName)) return;
            try (Arena tmp = TbbArena.ofConfined()) {
                Miniaudio.ma_resource_manager_unregister_data(resourceManagerSeg, tmp.allocateFrom(resourceName));
            }
        } catch (Throwable ignored) {
        } finally {
            rmLock.readLock().unlock();
        }
    }

    public int getRegisteredCount() {
        return registeredKeys.size();
    }

    @Override
    public void close() {
        rmLock.writeLock().lock();
        try {
            if (!closed.compareAndSet(false, true)) return;
            if (resourceManagerSeg != null && !resourceManagerSeg.equals(MemorySegment.NULL)) {
                try (Arena tmp = TbbArena.ofConfined()) {
                    for (String key : registeredKeys) {
                        try {
                            Miniaudio.ma_resource_manager_unregister_data(resourceManagerSeg, tmp.allocateFrom(key));
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
                registeredKeys.clear();
                try {
                    Miniaudio.ma_resource_manager_uninit(resourceManagerSeg);
                } catch (Throwable ignored) {
                }
            }
            try {
                arena.close();
            } catch (Throwable ignored) {
            }
        } finally {
            rmLock.writeLock().unlock();
        }
    }
}
