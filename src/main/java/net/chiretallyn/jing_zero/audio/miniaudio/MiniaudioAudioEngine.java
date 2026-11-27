package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.NativeAPIEventHandler.NativeAPI;
import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import net.chiretallyn.miniaudio.config.ma_engine_config;
import net.chiretallyn.miniaudio.dsp.ma_engine;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * JingZero Bare-Metal 100% OpenAL-Free Audio Engine backed by Miniaudio 0.11.26.
 * <p>
 * Supports Auto, Stereo 2.0, Quad 4.0, Surround 5.1 (e.g. Logitech Z906), and Surround 7.1
 * multichannel speaker spatialization (VBAP) without requiring headphone HRTF, integrated with
 * our shared multichannel {@link MiniaudioAcousticBusRack} driven either by manual Miniaudio DSP
 * settings or by strictly CPU Intel Embree 4 Acoustic Ray Tracing ({@link EmbreeAcousticEngine}).
 */
public final class MiniaudioAudioEngine {

    public static final int MAX_STATIC_VOICES = 255;
    public static final int MAX_STREAMING_VOICES = 8;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-MiniaudioEngine");
    private static final MiniaudioAudioEngine INSTANCE = new MiniaudioAudioEngine();
    private final ReentrantReadWriteLock nativeLock = new ReentrantReadWriteLock();
    private final Set<MiniaudioVoice> activeVoices = ConcurrentHashMap.newKeySet();
    private final AtomicInteger staticVoiceCount = new AtomicInteger(0);
    private final AtomicInteger streamingVoiceCount = new AtomicInteger(0);
    private Arena engineArena;
    private MemorySegment engineSeg = MemorySegment.NULL;
    private MemorySegment nodeGraphSeg = MemorySegment.NULL;
    private MemorySegment endpointSeg = MemorySegment.NULL;
    private MiniaudioAcousticBusRack busRack;
    private volatile boolean initialized = false;
    private volatile boolean offlineNoDevice = false;
    private volatile int channels = 2;
    private volatile int sampleRate = 48000;
    private volatile String activeDeviceName = "";
    private volatile String initialDefaultDeviceName = "";
    private volatile float masterVolume = 1.0f;
    // Listener pose & velocity state
    private float listenerPosX = 0.0f, listenerPosY = 0.0f, listenerPosZ = 0.0f;
    private float prevListenerPosX = 0.0f, prevListenerPosY = 0.0f, prevListenerPosZ = 0.0f;
    private boolean hasPrevListenerPos = false;
    private float listenerDirX = 0.0f, listenerDirY = 0.0f, listenerDirZ = -1.0f;
    private float listenerUpX = 0.0f, listenerUpY = 1.0f, listenerUpZ = 0.0f;
    private long lastTickNanos = System.nanoTime();
    private MiniaudioAudioEngine() {
    }

    public static MiniaudioAudioEngine getInstance() {
        return INSTANCE;
    }

    private static int tryInitEngine(
            Arena arena,
            MemorySegment pEngine,
            @Nullable String deviceName,
            int targetCh,
            int targetSr,
            int monoExpansionMode,
            boolean noDevice) {
        MemorySegment cfg = Miniaudio.ma_engine_config_init(arena);
        ma_engine_config.listenerCount(cfg, 1);
        ma_engine_config.channels(cfg, targetCh);
        ma_engine_config.sampleRate(cfg, targetSr);
        ma_engine_config.monoExpansionMode(cfg, monoExpansionMode);
        ma_engine_config.noDevice(cfg, noDevice ? 1 : 0);

        if (!noDevice && deviceName != null && !deviceName.isBlank()) {
            MemorySegment devId = MiniaudioDeviceManager.allocateDeviceIdFor(deviceName, arena);
            if (devId.equals(MemorySegment.NULL)) {
                return Miniaudio.MA_ERROR();
            }
            ma_engine_config.pPlaybackDeviceID(cfg, devId);
        }
        return Miniaudio.ma_engine_init(cfg, pEngine);
    }

    public static String describeLayout(int ch) {
        return switch (ch) {
            case 1 -> "Mono 1.0";
            case 2 -> "Stereo 2.0";
            case 4 -> "Quad 4.0";
            case 6 -> "5.1 Surround";
            case 8 -> "7.1 Surround";
            default -> ch + "-ch";
        };
    }

    public boolean initialize(@Nullable String requestedDeviceName) {
        return initializeInternal(requestedDeviceName, false);
    }

    /**
     * Initializes Miniaudio in headless/offline {@code noDevice} mixer mode (primarily for deterministic
     * unit/verification tests that capture rendered PCM output directly via {@link #readOfflineFrames}).
     */
    public boolean initializeOffline(int forceChannels, int forceSampleRate) {
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        int prevLayout = cfg.speakerLayout;
        int prevSr = cfg.sampleRateIndex;
        try {
            if (forceChannels == 6) cfg.speakerLayout = 3;
            else if (forceChannels == 8) cfg.speakerLayout = 4;
            else if (forceChannels == 4) cfg.speakerLayout = 2;
            else if (forceChannels == 2) cfg.speakerLayout = 1;
            if (forceSampleRate == 48000) cfg.sampleRateIndex = 2;
            else if (forceSampleRate == 44100) cfg.sampleRateIndex = 1;
            return initializeInternal(null, true);
        } finally {
            cfg.speakerLayout = prevLayout;
            cfg.sampleRateIndex = prevSr;
        }
    }

    private boolean initializeInternal(@Nullable String requestedDeviceName, boolean forceNoDevice) {
        nativeLock.writeLock().lock();
        try {
            // Promote process out of Windows 11 EcoQoS and pin audio init thread to P-Cores
            // so WASAPI/Miniaudio mixer threads never get stranded on saturated E-cores!
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.disableProcessPowerThrottling();
            shutdownLocked();

            if (!MiniaudioLoader.isAvailable()) {
                NativeAPIEventHandler.recordInit(NativeAPI.MINIAUDIO, false, "miniaudio binary unavailable");
                return false;
            }

            JZAudioConfig cfg = JZAudioConfig.getInstance();
            // Sync config device preference if explicit request was provided
            String cleanReq = MiniaudioDeviceManager.normalizeDeviceName(requestedDeviceName);
            if (cleanReq.isEmpty() && cfg.deviceName != null && !cfg.deviceName.isBlank()) {
                cleanReq = MiniaudioDeviceManager.normalizeDeviceName(cfg.deviceName);
            }

            List<MiniaudioDeviceManager.DeviceEntry> devices = MiniaudioDeviceManager.refreshDevices(true);
            String defaultDev = MiniaudioDeviceManager.getDefaultDeviceName();

            int targetCh = cfg.resolveTargetChannels();
            int targetSr = cfg.resolveTargetSampleRate();
            int monoExp = switch (cfg.monoExpansionMode) {
                case 0 -> Miniaudio.ma_mono_expansion_mode_duplicate();
                case 2 -> Miniaudio.ma_mono_expansion_mode_stereo_only();
                default -> Miniaudio.ma_mono_expansion_mode_average();
            };

            Arena a = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
            MemorySegment pEng = a.allocate(ma_engine.layout());
            boolean ok = false;
            boolean usedOffline = forceNoDevice;
            String resolvedName = cleanReq.isEmpty() ? defaultDev : cleanReq;

            if (forceNoDevice) {
                int ch = targetCh > 0 ? targetCh : 2;
                int sr = targetSr > 0 ? targetSr : 48000;
                ok = tryInitEngine(a, pEng, null, ch, sr, monoExp, true) == Miniaudio.MA_SUCCESS();
                resolvedName = "Offline Null Mixer (" + ch + "ch)";
            } else {
                // Attempt 1: requested device + requested speaker layout + requested rate
                if (tryInitEngine(a, pEng, cleanReq, targetCh, targetSr, monoExp, false) == Miniaudio.MA_SUCCESS()) {
                    ok = true;
                }
                // Attempt 2: requested device + device native channels/rate
                if (!ok && (targetCh != 0 || targetSr != 0)) {
                    if (tryInitEngine(a, pEng, cleanReq, 0, 0, monoExp, false) == Miniaudio.MA_SUCCESS()) {
                        ok = true;
                    }
                }
                // Attempt 3: system default device + device native channels/rate (only when requested device failed)
                if (!ok && !cleanReq.isEmpty()) {
                    if (tryInitEngine(a, pEng, null, 0, 0, monoExp, false) == Miniaudio.MA_SUCCESS()) {
                        ok = true;
                        resolvedName = defaultDev;
                    }
                }
                // Attempt 4: headless noDevice mixer so client never crashes if no audio endpoint exists
                if (!ok) {
                    int fallbackCh = targetCh > 0 ? targetCh : 2;
                    int fallbackSr = targetSr > 0 ? targetSr : 48000;
                    if (tryInitEngine(a, pEng, null, fallbackCh, fallbackSr, monoExp, true) == Miniaudio.MA_SUCCESS()) {
                        ok = true;
                        usedOffline = true;
                        resolvedName = "Null Mixer Fallback";
                    }
                }
            }

            if (!ok) {
                a.close();
                NativeAPIEventHandler.recordInit(NativeAPI.MINIAUDIO, false, "ma_engine_init failed across fallbacks");
                return false;
            }

            this.engineArena = a;
            this.engineSeg = pEng;
            this.offlineNoDevice = usedOffline;
            this.channels = Math.max(1, Miniaudio.ma_engine_get_channels(pEng));
            this.sampleRate = Math.max(8000, Miniaudio.ma_engine_get_sample_rate(pEng));
            this.nodeGraphSeg = Miniaudio.ma_engine_get_node_graph(pEng);
            this.endpointSeg = Miniaudio.ma_engine_get_endpoint(pEng);
            if (resolvedName == null || resolvedName.isEmpty()) {
                resolvedName = !devices.isEmpty() ? devices.get(0).name : "Unknown";
            } else if (!usedOffline) {
                MiniaudioDeviceManager.DeviceEntry exactEntry = MiniaudioDeviceManager.findDeviceEntry(resolvedName);
                if (exactEntry != null) {
                    resolvedName = exactEntry.name;
                }
            }
            this.activeDeviceName = resolvedName;
            this.initialDefaultDeviceName = defaultDev;

            try {
                this.busRack = new MiniaudioAcousticBusRack(this.nodeGraphSeg, this.endpointSeg, this.channels, this.sampleRate);
            } catch (Throwable t) {
                LOGGER.warn("[MiniaudioAudioEngine] Acoustic bus rack creation failed (dry fallback active): {}", t.getMessage());
                this.busRack = null;
            }

            Miniaudio.ma_engine_set_volume(pEng, masterVolume);
            applyListenerNativeLocked();
            this.initialized = true;
            this.lastTickNanos = System.nanoTime();
            cfg.consumeTopologyDirty();

            String layoutTag = describeLayout(this.channels);
            String detail = this.activeDeviceName + " | " + layoutTag + " @ " + this.sampleRate + " Hz (OpenAL: Disabled)";
            NativeAPIEventHandler.recordInit(NativeAPI.MINIAUDIO, true, detail);
            LOGGER.info("[MiniaudioAudioEngine] Initialized: {}", detail);
            return true;
        } finally {
            nativeLock.writeLock().unlock();
        }
    }

    public boolean acquireNativeReadLock() {
        nativeLock.readLock().lock();
        if (!initialized) {
            nativeLock.readLock().unlock();
            return false;
        }
        return true;
    }

    public void releaseNativeReadLock() {
        nativeLock.readLock().unlock();
    }

    public boolean isEngineReady() {
        return initialized && !engineSeg.equals(MemorySegment.NULL);
    }

    public MemorySegment getEnginePtr() {
        return engineSeg;
    }

    public MemorySegment getNodeGraphPtr() {
        return nodeGraphSeg;
    }

    public MemorySegment getEndpointPtr() {
        return endpointSeg;
    }

    @Nullable
    public MiniaudioAcousticBusRack getBusRack() {
        return busRack;
    }

    public int getChannels() {
        return channels;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public String getActiveDeviceName() {
        return activeDeviceName;
    }

    public boolean isOfflineNoDevice() {
        return offlineNoDevice;
    }

    public int getActiveVoiceCount() {
        return activeVoices.size();
    }

    public int getStaticVoiceCount() {
        return staticVoiceCount.get();
    }

    public int getStreamingVoiceCount() {
        return streamingVoiceCount.get();
    }

    public boolean hasDefaultDeviceChanged() {
        if (!initialized || offlineNoDevice) return false;
        String currentDefault = MiniaudioDeviceManager.getDefaultDeviceName();
        return !initialDefaultDeviceName.isEmpty()
                && !currentDefault.isEmpty()
                && !initialDefaultDeviceName.equals(currentDefault);
    }

    public boolean isCurrentDeviceDisconnected() {
        if (!initialized || offlineNoDevice) return false;
        if (activeDeviceName == null || activeDeviceName.isEmpty()) return false;
        return !MiniaudioDeviceManager.isDeviceConnected(activeDeviceName);
    }

    @Nullable
    public MiniaudioVoice acquireVoice(boolean streaming) {
        if (!initialized) return null;
        if (streaming) {
            if (streamingVoiceCount.get() >= MAX_STREAMING_VOICES) return null;
            streamingVoiceCount.incrementAndGet();
        } else {
            if (staticVoiceCount.get() >= MAX_STATIC_VOICES) return null;
            staticVoiceCount.incrementAndGet();
        }
        MiniaudioVoice voice = new MiniaudioVoice(this, streaming);
        activeVoices.add(voice);
        return voice;
    }

    public void releaseVoice(@Nullable MiniaudioVoice voice) {
        if (voice == null) return;
        if (activeVoices.remove(voice)) {
            if (voice.isStreaming()) {
                streamingVoiceCount.updateAndGet(c -> Math.max(0, c - 1));
            } else {
                staticVoiceCount.updateAndGet(c -> Math.max(0, c - 1));
            }
        }
        voice.destroy();
    }

    public void setListenerPosition(float x, float y, float z) {
        this.listenerPosX = x;
        this.listenerPosY = y;
        this.listenerPosZ = z;
        if (acquireNativeReadLock()) {
            try {
                Miniaudio.ma_engine_listener_set_position(engineSeg, 0, x, y, z);
            } finally {
                releaseNativeReadLock();
            }
        }
    }

    public void setListenerOrientation(
            float forwardX, float forwardY, float forwardZ,
            float upX, float upY, float upZ) {
        this.listenerDirX = forwardX;
        this.listenerDirY = forwardY;
        this.listenerDirZ = forwardZ;
        this.listenerUpX = upX;
        this.listenerUpY = upY;
        this.listenerUpZ = upZ;
        if (acquireNativeReadLock()) {
            try {
                Miniaudio.ma_engine_listener_set_direction(engineSeg, 0, forwardX, forwardY, forwardZ);
                Miniaudio.ma_engine_listener_set_world_up(engineSeg, 0, upX, upY, upZ);
            } finally {
                releaseNativeReadLock();
            }
        }
    }

    public float getMasterGain() {
        return masterVolume;
    }

    public void setMasterGain(float gain) {
        float clamped = Float.isNaN(gain) ? 1.0f : Math.max(0.0f, Math.min(2.0f, gain));
        this.masterVolume = clamped;
        if (acquireNativeReadLock()) {
            try {
                Miniaudio.ma_engine_set_volume(engineSeg, clamped);
            } finally {
                releaseNativeReadLock();
            }
        }
    }

    public void resetListener() {
        this.listenerPosX = 0f;
        this.listenerPosY = 0f;
        this.listenerPosZ = 0f;
        this.hasPrevListenerPos = false;
        this.listenerDirX = 0f;
        this.listenerDirY = 0f;
        this.listenerDirZ = -1f;
        this.listenerUpX = 0f;
        this.listenerUpY = 1f;
        this.listenerUpZ = 0f;
        if (acquireNativeReadLock()) {
            try {
                applyListenerNativeLocked();
            } finally {
                releaseNativeReadLock();
            }
        }
    }

    private void applyListenerNativeLocked() {
        if (engineSeg.equals(MemorySegment.NULL)) return;
        Miniaudio.ma_engine_listener_set_enabled(engineSeg, 0, 1);
        Miniaudio.ma_engine_listener_set_position(engineSeg, 0, listenerPosX, listenerPosY, listenerPosZ);
        Miniaudio.ma_engine_listener_set_direction(engineSeg, 0, listenerDirX, listenerDirY, listenerDirZ);
        Miniaudio.ma_engine_listener_set_world_up(engineSeg, 0, listenerUpX, listenerUpY, listenerUpZ);
        Miniaudio.ma_engine_listener_set_velocity(engineSeg, 0, 0.0f, 0.0f, 0.0f);
    }

    /**
     * Updates shared bus rack DSP parameters, listener velocity, and active spatial voices.
     * Called on Minecraft's tick loop.
     */
    public void tick() {
        if (!initialized) return;

        JZAudioConfig cfg = JZAudioConfig.getInstance();
        long now = System.nanoTime();
        float dt = Math.max(0.005f, Math.min(0.25f, (now - lastTickNanos) / 1_000_000_000.0f));
        lastTickNanos = now;

        if (acquireNativeReadLock()) {
            try {
                if (cfg.maSpatializationEnabled && cfg.maDopplerFactor > 0.001f) {
                    if (hasPrevListenerPos) {
                        float vx = Math.max(-60f, Math.min(60f, (listenerPosX - prevListenerPosX) / dt));
                        float vy = Math.max(-60f, Math.min(60f, (listenerPosY - prevListenerPosY) / dt));
                        float vz = Math.max(-60f, Math.min(60f, (listenerPosZ - prevListenerPosZ) / dt));
                        Miniaudio.ma_engine_listener_set_velocity(engineSeg, 0, vx, vy, vz);
                    }
                    prevListenerPosX = listenerPosX;
                    prevListenerPosY = listenerPosY;
                    prevListenerPosZ = listenerPosZ;
                    hasPrevListenerPos = true;
                } else {
                    Miniaudio.ma_engine_listener_set_velocity(engineSeg, 0, 0f, 0f, 0f);
                }

                if (busRack != null) {
                    if (cfg.embreeArtEnabled && EmbreeAcousticEngine.getInstance().isAvailable()) {
                        EnvironmentMetrics env = EmbreeAcousticEngine.getInstance().getCurrentMetrics();
                        float delayMs = cfg.artEarlyReflectionsEnabled ? env.earlyDelayMs() : 20.0f;
                        float decay = cfg.artEarlyReflectionsEnabled ? env.earlyReflectionDecay() : 0.05f;
                        float roomSize = cfg.artReverbEnabled ? env.reverbRoomSize() : 0.12f;
                        float damping = env.reverbDamping();
                        float width = env.reverbWidth();
                        busRack.updateSmooth(delayMs, decay, roomSize, damping, width, Math.min(1.0f, dt * 6.0f));
                    } else if (cfg.maBuiltInDspEnabled) {
                        busRack.updateSmooth(
                                cfg.maManualDelayTimeMs,
                                0.24f,
                                cfg.maManualReverbRoomSize,
                                cfg.maManualReverbDamping,
                                0.85f,
                                Math.min(1.0f, dt * 8.0f)
                        );
                    } else {
                        busRack.updateSmooth(20.0f, 0.05f, 0.10f, 0.50f, 0.50f, Math.min(1.0f, dt * 8.0f));
                    }
                }
            } finally {
                releaseNativeReadLock();
            }
        }

        Iterator<MiniaudioVoice> it = activeVoices.iterator();
        while (it.hasNext()) {
            MiniaudioVoice v = it.next();
            if (v.isDestroyed()) {
                it.remove();
                if (v.isStreaming()) {
                    streamingVoiceCount.updateAndGet(c -> Math.max(0, c - 1));
                } else {
                    staticVoiceCount.updateAndGet(c -> Math.max(0, c - 1));
                }
                continue;
            }
            v.tickUpdate(cfg, dt);
        }
    }

    public void onConfigChanged(JZAudioConfig cfg) {
        if (!initialized) return;
        for (MiniaudioVoice v : activeVoices) {
            if (!v.isDestroyed()) {
                v.onConfigLiveUpdate(cfg);
            }
        }
    }

    /**
     * Reads mixed floating-point PCM frames when initialized in offline {@code noDevice} mode.
     * Used exclusively for deterministic acoustic &amp; multichannel routing verification tests.
     */
    public long readOfflineFrames(MemorySegment outF32, long frameCount) {
        if (!initialized || !offlineNoDevice || outF32 == null || frameCount <= 0) return 0L;
        if (!acquireNativeReadLock()) return 0L;
        try {
            try (Arena tmp = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment pRead = tmp.allocate(ValueLayout.JAVA_LONG);
                int rc = Miniaudio.ma_engine_read_pcm_frames(engineSeg, outF32, frameCount, pRead);
                if (rc == Miniaudio.MA_SUCCESS()) {
                    return pRead.get(ValueLayout.JAVA_LONG, 0L);
                }
            }
        } finally {
            releaseNativeReadLock();
        }
        return 0L;
    }

    public String getDebugString() {
        if (!initialized) {
            return "Miniaudio (Offline)";
        }
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        EnvironmentMetrics env = EmbreeAcousticEngine.getInstance().getCurrentMetrics();
        String artStr = cfg.embreeArtEnabled
                ? String.format(" | Embree4 CPU ART: RT60 %.2fs, %s (Enc %.0f%%)",
                env.estimatedRt60Seconds(), env.dominantSurface().displayName, env.enclosureFactor() * 100f)
                : (cfg.maBuiltInDspEnabled ? " | Hazir MA DSP" : " | Direct VBAP");
        return String.format("Miniaudio %s %dHz | %d/%d + %d/%d voices%s",
                describeLayout(channels),
                sampleRate,
                staticVoiceCount.get(), MAX_STATIC_VOICES,
                streamingVoiceCount.get(), MAX_STREAMING_VOICES,
                artStr);
    }

    public void shutdown() {
        nativeLock.writeLock().lock();
        try {
            shutdownLocked();
        } finally {
            nativeLock.writeLock().unlock();
        }
    }

    private void shutdownLocked() {
        initialized = false;
        // Stop native WASAPI / device audio thread BEFORE tearing down node graph voices & racks
        if (!engineSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_engine_stop(engineSeg);
            } catch (Throwable ignored) {
            }
        }
        for (MiniaudioVoice v : activeVoices) {
            try {
                v.destroy();
            } catch (Throwable ignored) {
            }
        }
        activeVoices.clear();
        staticVoiceCount.set(0);
        streamingVoiceCount.set(0);

        if (busRack != null) {
            try {
                busRack.close();
            } catch (Throwable ignored) {
            }
            busRack = null;
        }
        if (!engineSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_engine_uninit(engineSeg);
            } catch (Throwable ignored) {
            }
            engineSeg = MemorySegment.NULL;
        }
        nodeGraphSeg = MemorySegment.NULL;
        endpointSeg = MemorySegment.NULL;
        if (engineArena != null) {
            try {
                engineArena.close();
            } catch (Throwable ignored) {
            }
            engineArena = null;
        }
    }
}
