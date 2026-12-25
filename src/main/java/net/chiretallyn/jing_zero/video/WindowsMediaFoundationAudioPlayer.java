package net.chiretallyn.jing_zero.video;

import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import net.chiretallyn.miniaudio.config.ma_audio_buffer_config;
import net.chiretallyn.miniaudio.config.ma_engine_config;
import net.chiretallyn.miniaudio.dsp.ma_engine;
import net.chiretallyn.miniaudio.dsp.ma_sound;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Decodes AAC-LC stereo audio from an MP4 container using Windows Media Foundation
 * ({@code mfplat.dll} + {@code mfreadwrite.dll}) and plays it with sample-accurate timing
 * via a standalone {@code ma_engine} + {@code ma_audio_buffer}.
 */
public final class WindowsMediaFoundationAudioPlayer implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-VideoAudio");
    private static final int MF_VERSION = 0x00020070;
    private static final int MF_SOURCE_READER_FIRST_AUDIO_STREAM = 0xFFFFFFFD;
    private static final int MF_SOURCE_READERF_ENDOFSTREAM = 0x00000001;

    private Arena playbackArena;
    private MemorySegment engineSeg = MemorySegment.NULL;
    private MemorySegment audioBufferSeg = MemorySegment.NULL;
    private MemorySegment soundSeg = MemorySegment.NULL;
    private boolean started = false;
    private long startNanoTime = 0L;

    private WindowsMediaFoundationAudioPlayer(byte[] pcmFloat32, int sampleRate, int channels) {
        this.playbackArena = Arena.ofShared();
        long frameCount = pcmFloat32.length / ((long) channels * 4L);

        MemorySegment pcmNative = playbackArena.allocate(pcmFloat32.length, 16L);
        MemorySegment.copy(pcmFloat32, 0, pcmNative, ValueLayout.JAVA_BYTE, 0, pcmFloat32.length);

        MemorySegment engCfg = Miniaudio.ma_engine_config_init(playbackArena);
        ma_engine_config.channels(engCfg, channels);
        ma_engine_config.sampleRate(engCfg, sampleRate);
        this.engineSeg = ma_engine.allocate(playbackArena);
        if (Miniaudio.ma_engine_init(engCfg, engineSeg) != 0) {
            close();
            throw new IllegalStateException("ma_engine_init failed for intro video audio");
        }

        MemorySegment abCfg = Miniaudio.ma_audio_buffer_config_init(
                playbackArena, Miniaudio.ma_format_f32(), channels, frameCount, pcmNative, MemorySegment.NULL);
        ma_audio_buffer_config.sampleRate(abCfg, sampleRate);
        this.audioBufferSeg = playbackArena.allocate(256L, 16L); // sizeof(ma_audio_buffer) <= 256
        if (Miniaudio.ma_audio_buffer_init(abCfg, audioBufferSeg) != 0) {
            close();
            throw new IllegalStateException("ma_audio_buffer_init failed for intro video audio");
        }

        this.soundSeg = ma_sound.allocate(playbackArena);
        if (Miniaudio.ma_sound_init_from_data_source(engineSeg, audioBufferSeg, 0, MemorySegment.NULL, soundSeg) != 0) {
            close();
            throw new IllegalStateException("ma_sound_init_from_data_source failed for intro video audio");
        }
    }

    public static WindowsMediaFoundationAudioPlayer createFromMp4Bytes(byte[] mp4Bytes) {
        if (mp4Bytes == null || mp4Bytes.length == 0) return null;
        String os = System.getProperty("os.name", "").toLowerCase();
        try {
            MiniaudioLoader.ensureLoaded();
            byte[] pcmFloat32 = null;
            if (os.contains("win")) {
                // Run Windows Media Foundation on a dedicated MTA thread so COM never conflicts
                // with GLFW/Win32's STA Render Thread and cannot deadlock the window.
                java.util.concurrent.CompletableFuture<byte[]> fut = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try {
                        return decodeMp4AudioToFloat32(mp4Bytes);
                    } catch (Throwable t) {
                        LOGGER.warn("[VideoAudio] MF decode error: {}", t.getMessage());
                        return null;
                    }
                });
                try {
                    pcmFloat32 = fut.get(4, java.util.concurrent.TimeUnit.SECONDS);
                } catch (java.util.concurrent.TimeoutException te) {
                    LOGGER.warn("[VideoAudio] MF decode timed out after 4s; continuing silent.");
                    return null;
                }
            } else if (os.contains("mac")) {
                pcmFloat32 = decodeMacOsAudioToFloat32(mp4Bytes);
            } else if (os.contains("nix") || os.contains("nux") || os.contains("aix")) {
                pcmFloat32 = decodeLinuxAudioToFloat32(mp4Bytes);
            }
            if (pcmFloat32 == null || pcmFloat32.length < 16) {
                LOGGER.warn("[VideoAudio] No PCM decoded (os={}); continuing silent.", os);
                return null;
            }
            LOGGER.info("[VideoAudio] Decoded {} bytes of 48kHz stereo float32 PCM (os={}).", pcmFloat32.length, os);
            return new WindowsMediaFoundationAudioPlayer(pcmFloat32, 48000, 2);
        } catch (Throwable t) {
            LOGGER.warn("[VideoAudio] Cross-platform AAC decode unavailable ({}), continuing silent: {}", os, t.getMessage());
            return null;
        }
    }

    private static byte[] decodeMacOsAudioToFloat32(byte[] mp4Bytes) throws Throwable {
        Path tmpMp4 = Files.createTempFile("jz_intro_mac_", ".mp4");
        Path tmpWav = Files.createTempFile("jz_intro_mac_", ".wav");
        try {
            Files.write(tmpMp4, mp4Bytes);
            Process p = new ProcessBuilder(
                    "/usr/bin/afconvert", "-f", "WAVE", "-d", "LEF32@48000", "-c", "2",
                    tmpMp4.toAbsolutePath().toString(), tmpWav.toAbsolutePath().toString()
            ).redirectErrorStream(true).start();
            if (p.waitFor() != 0 || !Files.exists(tmpWav)) return null;
            byte[] wav = Files.readAllBytes(tmpWav);
            return stripWavHeaderToPcm(wav);
        } finally {
            try {
                Files.deleteIfExists(tmpMp4);
            } catch (Throwable ignored) {
            }
            try {
                Files.deleteIfExists(tmpWav);
            } catch (Throwable ignored) {
            }
        }
    }

    private static byte[] decodeLinuxAudioToFloat32(byte[] mp4Bytes) throws Throwable {
        Path tmpMp4 = Files.createTempFile("jz_intro_lnx_", ".mp4");
        try {
            Files.write(tmpMp4, mp4Bytes);
            String path = tmpMp4.toAbsolutePath().toString();
            String[][] cmds = {
                    {"ffmpeg", "-v", "error", "-i", path, "-vn", "-f", "f32le", "-acodec", "pcm_f32le", "-ar", "48000", "-ac", "2", "pipe:1"},
                    {"gst-launch-1.0", "-q", "filesrc", "location=" + path, "!", "qtdemux", "!", "decodebin", "!", "audioconvert", "!", "audioresample", "!", "audio/x-raw,format=F32LE,rate=48000,channels=2", "!", "fdsink", "fd=1"}
            };
            for (String[] cmd : cmds) {
                try {
                    Process p = new ProcessBuilder(cmd).start();
                    byte[] pcm = p.getInputStream().readAllBytes();
                    if (p.waitFor() == 0 && pcm.length > 16) {
                        return pcm;
                    }
                } catch (Throwable ignored) {
                }
            }
            return null;
        } finally {
            try {
                Files.deleteIfExists(tmpMp4);
            } catch (Throwable ignored) {
            }
        }
    }

    private static byte[] stripWavHeaderToPcm(byte[] wav) {
        if (wav == null || wav.length < 44) return null;
        int pos = 12;
        while (pos + 8 <= wav.length) {
            int chunkSize = (wav[pos + 4] & 0xFF)
                    | ((wav[pos + 5] & 0xFF) << 8)
                    | ((wav[pos + 6] & 0xFF) << 16)
                    | ((wav[pos + 7] & 0xFF) << 24);
            if (wav[pos] == 'd' && wav[pos + 1] == 'a' && wav[pos + 2] == 't' && wav[pos + 3] == 'a') {
                int start = pos + 8;
                int len = Math.min(chunkSize, wav.length - start);
                if (len <= 0) return null;
                byte[] pcm = new byte[len];
                System.arraycopy(wav, start, pcm, 0, len);
                return pcm;
            }
            pos += 8 + Math.max(0, chunkSize) + (chunkSize & 1);
        }
        return null;
    }

    private static byte[] decodeMp4AudioToFloat32(byte[] mp4Bytes) throws Throwable {
        Path tmpFile = Files.createTempFile("jz_intro_", ".mp4");
        try {
            Files.write(tmpFile, mp4Bytes);
            try (Arena arena = Arena.ofConfined()) {
                Linker linker = Linker.nativeLinker();
                SymbolLookup ole32 = SymbolLookup.libraryLookup("ole32.dll", arena);
                SymbolLookup mfplat = SymbolLookup.libraryLookup("mfplat.dll", arena);
                SymbolLookup mfreadwrite = SymbolLookup.libraryLookup("mfreadwrite.dll", arena);

                MethodHandle mhCoInit = linker.downcallHandle(
                        ole32.find("CoInitializeEx").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
                MethodHandle mhMfStartup = linker.downcallHandle(
                        mfplat.find("MFStartup").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                MethodHandle mhMfShutdown = linker.downcallHandle(
                        mfplat.find("MFShutdown").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT));
                MethodHandle mhMfCreateMediaType = linker.downcallHandle(
                        mfplat.find("MFCreateMediaType").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                MethodHandle mhCreateReader = linker.downcallHandle(
                        mfreadwrite.find("MFCreateSourceReaderFromURL").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));

                mhCoInit.invoke(MemorySegment.NULL, 0 /* COINIT_MULTITHREADED */);
                if ((int) mhMfStartup.invoke(MF_VERSION, 0) < 0) return null;

                MemorySegment pReader = arena.allocate(ValueLayout.ADDRESS);
                try {
                    String pathStr = tmpFile.toAbsolutePath() + "\0";
                    char[] utf16 = pathStr.toCharArray();
                    MemorySegment wPath = arena.allocate(utf16.length * 2L, 2L);
                    MemorySegment.copy(utf16, 0, wPath, ValueLayout.JAVA_CHAR, 0, utf16.length);

                    int hr = (int) mhCreateReader.invoke(wPath, MemorySegment.NULL, pReader);
                    if (hr < 0) {
                        LOGGER.warn("[VideoAudio] MFCreateSourceReaderFromURL failed: 0x{}", Integer.toHexString(hr));
                        return null;
                    }
                    MemorySegment reader = pReader.get(ValueLayout.ADDRESS, 0);

                    // Configure output audio type: MFAudioFormat_Float, 48000 Hz, 2 channels
                    MemorySegment pType = arena.allocate(ValueLayout.ADDRESS);
                    if ((int) mhMfCreateMediaType.invoke(pType) < 0) return null;
                    MemorySegment mediaType = pType.get(ValueLayout.ADDRESS, 0);

                    // IMFAttributes::SetGUID (vtable slot 24 on x64 COM) & SetUINT32 (vtable slot 21)
                    // MFMediaType_Audio = {73647561-0000-0010-8000-00AA00389B71}
                    // MFAudioFormat_Float = {00000003-0000-0010-8000-00AA00389B71}
                    // MF_MT_MAJOR_TYPE = {48eba18e-f8c9-4687-bf11-0a74c9f96a8f}
                    // MF_MT_SUBTYPE = {f7e34c9a-42e8-4714-b74b-cb29d72c35e5}
                    // MF_MT_AUDIO_NUM_CHANNELS = {37e48bf5-645e-4c5b-89de-ada22e99729c}
                    // MF_MT_AUDIO_SAMPLES_PER_SECOND = {5faeeae7-0290-4c31-9e8a-c534f68d9dba}
                    MemorySegment gMajor = guid(arena, 0x48eba18e, (short) 0xf8c9, (short) 0x4687, 0xbf, 0x11, 0x0a, 0x74, 0xc9, 0xf9, 0x6a, 0x8f);
                    MemorySegment gAudio = guid(arena, 0x73647561, (short) 0x0000, (short) 0x0010, 0x80, 0x00, 0x00, 0xAA, 0x00, 0x38, 0x9B, 0x71);
                    MemorySegment gSub = guid(arena, 0xf7e34c9a, (short) 0x42e8, (short) 0x4714, 0xb7, 0x4b, 0xcb, 0x29, 0xd7, 0x2c, 0x35, 0xe5);
                    MemorySegment gFloat = guid(arena, 0x00000003, (short) 0x0000, (short) 0x0010, 0x80, 0x00, 0x00, 0xAA, 0x00, 0x38, 0x9B, 0x71);
                    MemorySegment gCh = guid(arena, 0x37e48bf5, (short) 0x645e, (short) 0x4c5b, 0x89, 0xde, 0xad, 0xa2, 0x2e, 0x99, 0x72, 0x9c);
                    MemorySegment gSr = guid(arena, 0x5faeeae7, (short) 0x0290, (short) 0x4c31, 0x9e, 0x8a, 0xc5, 0x34, 0xf6, 0x8d, 0x9d, 0xba);

                    MethodHandle mhSetGuid = comSlot(linker, mediaType, 24,
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                    MethodHandle mhSetUint32 = comSlot(linker, mediaType, 21,
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));

                    mhSetGuid.invoke(mediaType, gMajor, gAudio);
                    mhSetGuid.invoke(mediaType, gSub, gFloat);
                    mhSetUint32.invoke(mediaType, gCh, 2);
                    mhSetUint32.invoke(mediaType, gSr, 48000);

                    // IMFSourceReader::SetCurrentMediaType = vtable slot 7
                    MethodHandle mhSetCurrentMediaType = comSlot(linker, reader, 7,
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                    hr = (int) mhSetCurrentMediaType.invoke(reader, MF_SOURCE_READER_FIRST_AUDIO_STREAM, MemorySegment.NULL, mediaType);
                    comRelease(linker, mediaType);
                    if (hr < 0) {
                        comRelease(linker, reader);
                        return null;
                    }

                    // IMFSourceReader::ReadSample = vtable slot 9
                    MethodHandle mhReadSample = comSlot(linker, reader, 9,
                            FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                    ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                    ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));

                    MemorySegment pActualStream = arena.allocate(ValueLayout.JAVA_INT);
                    MemorySegment pStreamFlags = arena.allocate(ValueLayout.JAVA_INT);
                    MemorySegment pTimestamp = arena.allocate(ValueLayout.JAVA_LONG);
                    MemorySegment pSample = arena.allocate(ValueLayout.ADDRESS);

                    ByteArrayOutputStream pcmOut = new ByteArrayOutputStream(6 * 1024 * 1024);
                    int reads = 0;
                    while (++reads < 5000) {
                        pSample.set(ValueLayout.ADDRESS, 0, MemorySegment.NULL);
                        hr = (int) mhReadSample.invoke(reader, MF_SOURCE_READER_FIRST_AUDIO_STREAM, 0,
                                pActualStream, pStreamFlags, pTimestamp, pSample);
                        if (hr < 0) {
                            LOGGER.warn("[VideoAudio] ReadSample stopped with hr=0x{} at read {}", Integer.toHexString(hr), reads);
                            break;
                        }
                        int flags = pStreamFlags.get(ValueLayout.JAVA_INT, 0);
                        MemorySegment sample = pSample.get(ValueLayout.ADDRESS, 0);
                        if (!sample.equals(MemorySegment.NULL)) {
                            // IMFSample::ConvertToContiguousBuffer = vtable slot 41
                            MethodHandle mhConv = comSlot(linker, sample, 41,
                                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                            MemorySegment pBuf = arena.allocate(ValueLayout.ADDRESS);
                            if ((int) mhConv.invoke(sample, pBuf) >= 0) {
                                MemorySegment buf = pBuf.get(ValueLayout.ADDRESS, 0);
                                if (!buf.equals(MemorySegment.NULL)) {
                                    // IMFMediaBuffer::Lock = slot 3, Unlock = slot 4
                                    MethodHandle mhLock = comSlot(linker, buf, 3,
                                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                                    MethodHandle mhUnlock = comSlot(linker, buf, 4,
                                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                                    MemorySegment pData = arena.allocate(ValueLayout.ADDRESS);
                                    MemorySegment pMaxLen = arena.allocate(ValueLayout.JAVA_INT);
                                    MemorySegment pCurLen = arena.allocate(ValueLayout.JAVA_INT);
                                    if ((int) mhLock.invoke(buf, pData, pMaxLen, pCurLen) >= 0) {
                                        int len = pCurLen.get(ValueLayout.JAVA_INT, 0);
                                        if (len > 0) {
                                            MemorySegment bytesSeg = pData.get(ValueLayout.ADDRESS, 0).reinterpret(len);
                                            pcmOut.write(bytesSeg.toArray(ValueLayout.JAVA_BYTE));
                                        }
                                        mhUnlock.invoke(buf);
                                    }
                                    comRelease(linker, buf);
                                }
                            }
                            comRelease(linker, sample);
                        }
                        if ((flags & MF_SOURCE_READERF_ENDOFSTREAM) != 0) break;
                    }
                    comRelease(linker, reader);
                    return pcmOut.toByteArray();
                } finally {
                    mhMfShutdown.invoke();
                }
            }
        } finally {
            try {
                Files.deleteIfExists(tmpFile);
            } catch (Throwable ignored) {
            }
        }
    }

    private static MethodHandle comSlot(Linker linker, MemorySegment comObj, int slotIndex, FunctionDescriptor desc) {
        MemorySegment vtable = comObj.reinterpret(8).get(ValueLayout.ADDRESS, 0).reinterpret((long) (slotIndex + 1) * 8L);
        MemorySegment fnPtr = vtable.get(ValueLayout.ADDRESS, (long) slotIndex * 8L);
        return linker.downcallHandle(fnPtr, desc);
    }

    private static void comRelease(Linker linker, MemorySegment comObj) {
        try {
            comSlot(linker, comObj, 2, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)).invoke(comObj);
        } catch (Throwable ignored) {
        }
    }

    private static MemorySegment guid(Arena arena, int d1, short d2, short d3, int... b) {
        MemorySegment seg = arena.allocate(16, 4);
        seg.set(ValueLayout.JAVA_INT, 0, d1);
        seg.set(ValueLayout.JAVA_SHORT, 4, d2);
        seg.set(ValueLayout.JAVA_SHORT, 6, d3);
        for (int i = 0; i < 8; i++) seg.set(ValueLayout.JAVA_BYTE, 8 + i, (byte) b[i]);
        return seg;
    }

    public void start() {
        if (started || soundSeg.equals(MemorySegment.NULL)) return;
        Miniaudio.ma_sound_start(soundSeg);
        this.startNanoTime = System.nanoTime();
        this.started = true;
    }

    public double getElapsedSeconds() {
        if (!started) return 0.0;
        return (System.nanoTime() - startNanoTime) * 1e-9;
    }

    @Override
    public void close() {
        if (!soundSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_sound_stop(soundSeg);
                Miniaudio.ma_sound_uninit(soundSeg);
            } catch (Throwable ignored) {
            }
            soundSeg = MemorySegment.NULL;
        }
        if (!audioBufferSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_audio_buffer_uninit(audioBufferSeg);
            } catch (Throwable ignored) {
            }
            audioBufferSeg = MemorySegment.NULL;
        }
        if (!engineSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_engine_uninit(engineSeg);
            } catch (Throwable ignored) {
            }
            engineSeg = MemorySegment.NULL;
        }
        if (playbackArena != null) {
            try {
                playbackArena.close();
            } catch (Throwable ignored) {
            }
            playbackArena = null;
        }
    }
}
