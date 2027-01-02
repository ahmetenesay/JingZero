package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.NativeAPIEventHandler.NativeAPI;
import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.AcousticCategory;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import net.chiretallyn.miniaudio.callbacks.ma_device_data_proc;
import net.chiretallyn.miniaudio.callbacks.ma_engine_process_proc;
import net.chiretallyn.miniaudio.config.ma_device_config;
import net.chiretallyn.miniaudio.config.ma_engine_config;
import net.chiretallyn.miniaudio.device.ma_context;
import net.chiretallyn.miniaudio.device.ma_device;
import net.chiretallyn.miniaudio.dsp.ma_engine;
import net.chiretallyn.miniaudio.dsp.ma_sound_group;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * JingZero Bare-Metal 100% OpenAL-Free Audio Engine backed by Miniaudio 0.11.26.
 * <p>
 * Full native Miniaudio feature stack:
 * <ul>
 *   <li>Low-latency WASAPI Shared &amp; Exclusive device profiles ({@code periodSizeInFrames}, {@code ma_share_mode_exclusive},
 *       {@code ma_performance_profile_low_latency}, {@code ma_wasapi_usage_games}) with safe automatic fallback.</li>
 *   <li>Native {@link MiniaudioResourceManager} ({@code ma_resource_manager}) background async job thread pool.</li>
 *   <li>Discrete multichannel speaker spatialization (Auto / 2.0 / 4.0 / 5.1 Z906 / 7.1) + Stereo Binaural HRTF
 *       ({@link MiniaudioBinauralHrtf}) + Directional Sound &amp; Listener Cones + Dynamic Medium Speed-of-Sound.</li>
 *   <li>Full native DSP Bus Rack ({@link MiniaudioAcousticBusRack}) utilizing {@code ma_lpf_node}, {@code ma_hpf_node},
 *       {@code ma_bpf_node}, {@code ma_biquad_node}, {@code ma_peak_node}, {@code ma_loshelf_node}, {@code ma_hishelf_node},
 *       {@code ma_notch_node}, {@code ma_delay_node}, {@code ma_reverb_node}, {@code ma_splitter_node}, and
 *       {@code ma_channel_separator/combiner_node}.</li>
 *   <li>Native {@code ma_sound_group} category bus hierarchy + zero-allocation master true-peak soft-knee limiter &amp; dBFS meter.</li>
 * </ul>
 */
public final class MiniaudioAudioEngine {

    public static final int MAX_STATIC_VOICES = 255;
    public static final int MAX_STREAMING_VOICES = 8;
    private static final float LIMITER_KNEE = 0.85f;
    private static final float LIMITER_HEADROOM = 0.14f; // Soft-clips asymptotically to 0.99f

    private static final Logger LOGGER = LogManager.getLogger("JingZero-MiniaudioEngine");
    private static final MiniaudioAudioEngine INSTANCE = new MiniaudioAudioEngine();

    private final ReentrantReadWriteLock nativeLock = new ReentrantReadWriteLock();
    private final Set<MiniaudioVoice> activeVoices = ConcurrentHashMap.newKeySet();
    private final AtomicInteger staticVoiceCount = new AtomicInteger(0);
    private final AtomicInteger streamingVoiceCount = new AtomicInteger(0);
    private final AtomicLong limiterEngagedSamples = new AtomicLong(0L);

    private Arena engineArena;
    private Arena exclusiveArena;
    private final Map<CategoryBus, MemorySegment> categoryGroups = new EnumMap<>(CategoryBus.class);
    private MemorySegment customContextSeg = MemorySegment.NULL;
    private MemorySegment engineSeg = MemorySegment.NULL;
    private MemorySegment nodeGraphSeg = MemorySegment.NULL;
    private MemorySegment endpointSeg = MemorySegment.NULL;
    private MemorySegment customDeviceSeg = MemorySegment.NULL;
    private MiniaudioAcousticBusRack busRack;
    private MiniaudioResourceManager resourceManager;

    private volatile boolean initialized = false;
    private volatile boolean offlineNoDevice = false;
    private volatile boolean wasapiExclusiveActive = false;
    private volatile int channels = 2;
    private volatile int sampleRate = 48000;
    private volatile int activePeriodFrames = 0;
    private volatile String activeDeviceName = "";
    private volatile String initialDefaultDeviceName = "";
    private volatile float masterVolume = 1.0f;
    private volatile float appliedSpeedOfSound = 343.0f;

    // Live audio-thread telemetry (written atomically from onProcess callback, zero allocation)
    private final AtomicLong pinnedAudioThreadId = new AtomicLong(-1L);
    private volatile float lastMasterPeakLinear = 0.0f;
    private volatile float lastMasterRmsLinear = 0.0f;

    // Listener pose & velocity state
    private volatile float listenerPosX = 0.0f, listenerPosY = 0.0f, listenerPosZ = 0.0f;
    private float prevListenerPosX = 0.0f, prevListenerPosY = 0.0f, prevListenerPosZ = 0.0f;
    private boolean hasPrevListenerPos = false;
    private volatile float listenerDirX = 0.0f, listenerDirY = 0.0f, listenerDirZ = -1.0f;
    private volatile float listenerUpX = 0.0f, listenerUpY = 1.0f, listenerUpZ = 0.0f;
    private long lastTickNanos = System.nanoTime();

    private int tryInitEngine(
            Arena arena,
            MemorySegment pEngine,
            @Nullable String deviceName,
            int targetCh,
            int targetSr,
            int monoExpansionMode,
            int periodFrames,
            @Nullable MiniaudioResourceManager rm,
            MemorySegment onProcessStub,
            boolean noDevice) {
        MemorySegment cfg = Miniaudio.ma_engine_config_init(arena);
        ma_engine_config.listenerCount(cfg, 1);
        ma_engine_config.channels(cfg, targetCh);
        ma_engine_config.sampleRate(cfg, targetSr);
        ma_engine_config.monoExpansionMode(cfg, monoExpansionMode);
        ma_engine_config.noDevice(cfg, noDevice ? 1 : 0);
        // Defer audio thread start until channels/sampleRate/busRack/groups are 100% initialized (prevents onProcess race!)
        if (!noDevice) {
            ma_engine_config.noAutoStart(cfg, 1);
        }
        if (!noDevice && periodFrames > 0) {
            ma_engine_config.periodSizeInFrames(cfg, periodFrames);
        }
        ma_engine_config.gainSmoothTimeInFrames(cfg, noDevice ? 0 : 64);
        if (rm != null && rm.isReady()) {
            ma_engine_config.pResourceManager(cfg, rm.getSegment());
        }
        if (onProcessStub != null && !onProcessStub.equals(MemorySegment.NULL)) {
            ma_engine_config.onProcess(cfg, onProcessStub);
        }

        if (!noDevice && deviceName != null && !deviceName.isBlank()) {
            MemorySegment devId = MiniaudioDeviceManager.allocateDeviceIdFor(deviceName, arena);
            if (devId.equals(MemorySegment.NULL)) {
                return Miniaudio.MA_ERROR();
            }
            ma_engine_config.pPlaybackDeviceID(cfg, devId);
        }
        return Miniaudio.ma_engine_init(cfg, pEngine);
    }

    private MiniaudioAudioEngine() {
    }

    public static MiniaudioAudioEngine getInstance() {
        return INSTANCE;
    }

    /**
     * Attempts WASAPI Exclusive Mode via explicit {@code ma_context} + {@code ma_device} + {@code ma_engine}.
     * Allocates context/device/callback in an isolated {@code TbbArena} so failed attempts leak zero memory,
     * and defers {@code ma_device_start} until {@code channels}, {@code busRack}, and listener state are ready.
     */
    private boolean tryInitExclusiveWasapi(
            MemorySegment pEngine,
            @Nullable String deviceName,
            int targetCh,
            int targetSr,
            int monoExpansionMode,
            int periodFrames,
            @Nullable MiniaudioResourceManager rm,
            MemorySegment onProcessStub) {
        Arena exArena = TbbArena.ofShared();
        MemorySegment ctx = exArena.allocate(ma_context.layout());
        MemorySegment ctxCfg = Miniaudio.ma_context_config_init(exArena);
        if (Miniaudio.ma_context_init(MemorySegment.NULL, 0, ctxCfg, ctx) != Miniaudio.MA_SUCCESS()) {
            exArena.close();
            return false;
        }

        MemorySegment dev = exArena.allocate(ma_device.layout());
        boolean devInited = false;
        try {
            MemorySegment dCfg = Miniaudio.ma_device_config_init(exArena, Miniaudio.ma_device_type_playback());
            ma_device_config.sampleRate(dCfg, targetSr);
            ma_device_config.performanceProfile(dCfg, Miniaudio.ma_performance_profile_low_latency());
            if (periodFrames > 0) {
                ma_device_config.periodSizeInFrames(dCfg, periodFrames);
            }

            MemorySegment pb = ma_device_config.playback(dCfg);
            ma_device_config.playback.format(pb, Miniaudio.ma_format_f32());
            ma_device_config.playback.channels(pb, targetCh);
            ma_device_config.playback.shareMode(pb, Miniaudio.ma_share_mode_exclusive());
            if (deviceName != null && !deviceName.isBlank()) {
                MemorySegment devId = MiniaudioDeviceManager.allocateDeviceIdFor(deviceName, exArena);
                if (!devId.equals(MemorySegment.NULL)) {
                    ma_device_config.playback.pDeviceID(pb, devId);
                }
            }

            MemorySegment wasapi = ma_device_config.wasapi(dCfg);
            ma_device_config.wasapi.usage(wasapi, Miniaudio.ma_wasapi_usage_games());

            // Zero-allocation device data callback forwarding directly to ma_engine_read_pcm_frames
            MemorySegment dataStub = ma_device_data_proc.allocate((pDev, pOut, pIn, frameCount) -> {
                if (!pOut.equals(MemorySegment.NULL) && frameCount > 0) {
                    Miniaudio.ma_engine_read_pcm_frames(pEngine, pOut, Integer.toUnsignedLong(frameCount), MemorySegment.NULL);
                }
            }, exArena);
            ma_device_config.dataCallback(dCfg, dataStub);

            if (Miniaudio.ma_device_init(ctx, dCfg, dev) != Miniaudio.MA_SUCCESS()) {
                Miniaudio.ma_context_uninit(ctx);
                exArena.close();
                return false;
            }
            devInited = true;

            MemorySegment eCfg = Miniaudio.ma_engine_config_init(exArena);
            ma_engine_config.pContext(eCfg, ctx);
            ma_engine_config.pDevice(eCfg, dev);
            ma_engine_config.listenerCount(eCfg, 1);
            ma_engine_config.monoExpansionMode(eCfg, monoExpansionMode);
            ma_engine_config.gainSmoothTimeInFrames(eCfg, 64);
            ma_engine_config.noAutoStart(eCfg, 1);
            if (rm != null && rm.isReady()) {
                ma_engine_config.pResourceManager(eCfg, rm.getSegment());
            }
            if (onProcessStub != null && !onProcessStub.equals(MemorySegment.NULL)) {
                ma_engine_config.onProcess(eCfg, onProcessStub);
            }

            if (Miniaudio.ma_engine_init(eCfg, pEngine) != Miniaudio.MA_SUCCESS()) {
                Miniaudio.ma_device_uninit(dev);
                Miniaudio.ma_context_uninit(ctx);
                exArena.close();
                return false;
            }

            this.exclusiveArena = exArena;
            this.customContextSeg = ctx;
            this.customDeviceSeg = dev;
            return true;
        } catch (Throwable t) {
            LOGGER.debug("[MiniaudioAudioEngine] WASAPI Exclusive attempt declined ({}), falling back to Shared Low-Latency", t.getMessage());
            if (devInited) {
                try {
                    Miniaudio.ma_device_uninit(dev);
                } catch (Throwable ignored) {
                }
            }
            try {
                Miniaudio.ma_context_uninit(ctx);
            } catch (Throwable ignored) {
            }
            try {
                exArena.close();
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    /**
     * Zero-allocation native {@code ma_engine_process_proc} callback executing master soft-knee peak
     * limiting ({@code <= 0.99f}) and live RMS / Peak telemetry right inside Miniaudio's mix buffer.
     */
    private MemorySegment createMasterProcessCallback(Arena arena) {
        this.pinnedAudioThreadId.set(-1L);
        return ma_engine_process_proc.allocate((pUserData, pFramesOut, frameCount) -> {
            if (!this.offlineNoDevice) {
                long tid = Thread.currentThread().threadId();
                if (this.pinnedAudioThreadId.get() != tid) {
                    this.pinnedAudioThreadId.set(tid);
                    net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForAudio();
                }
            }
            if (pFramesOut == null || pFramesOut.equals(MemorySegment.NULL) || frameCount <= 0L) return;
            int ch = this.channels;
            if (ch <= 0) return;
            long sampleCount = frameCount * (long) ch;
            long byteLen = sampleCount * (long) Float.BYTES;
            MemorySegment buf = pFramesOut.reinterpret(byteLen);

            boolean limitOn = JZAudioConfig.getInstance().maMasterLimiterEnabled;
            float peak = 0.0f;
            double sumSq = 0.0;
            long clippedNow = 0L;

            for (long i = 0L; i < sampleCount; i++) {
                float s = buf.getAtIndex(ValueLayout.JAVA_FLOAT, i);
                if (Float.isNaN(s) || Float.isInfinite(s)) {
                    s = 0.0f;
                    buf.setAtIndex(ValueLayout.JAVA_FLOAT, i, 0.0f);
                } else if (limitOn) {
                    float abs = Math.abs(s);
                    if (abs > LIMITER_KNEE) {
                        float over = (abs - LIMITER_KNEE) / LIMITER_HEADROOM;
                        float limited = LIMITER_KNEE + LIMITER_HEADROOM * (float) Math.tanh(over);
                        s = (s >= 0.0f) ? limited : -limited;
                        buf.setAtIndex(ValueLayout.JAVA_FLOAT, i, s);
                        clippedNow++;
                    }
                }
                float a = Math.abs(s);
                if (a > peak) peak = a;
                sumSq += (double) s * (double) s;
            }

            this.lastMasterPeakLinear = peak;
            this.lastMasterRmsLinear = (float) Math.sqrt(sumSq / Math.max(1L, sampleCount));
            if (clippedNow > 0L) {
                this.limiterEngagedSamples.addAndGet(clippedNow);
            }
        }, arena);
    }

    /**
     * Initializes Miniaudio in headless/offline {@code noDevice} mixer mode (for deterministic
     * unit/verification tests capturing rendered PCM output directly via {@link #readOfflineFrames}).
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
            else if (forceSampleRate == 96000) cfg.sampleRateIndex = 3;
            return initializeInternal(null, true);
        } finally {
            cfg.speakerLayout = prevLayout;
            cfg.sampleRateIndex = prevSr;
        }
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

    private boolean initializeInternal(@Nullable String requestedDeviceName, boolean forceNoDevice) {
        nativeLock.writeLock().lock();
        try {
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.disableProcessPowerThrottling();
            shutdownLocked();

            if (!MiniaudioLoader.isAvailable()) {
                NativeAPIEventHandler.recordInit(NativeAPI.MINIAUDIO, false, "miniaudio binary unavailable");
                return false;
            }

            JZAudioConfig cfg = JZAudioConfig.getInstance();
            String cleanReq = MiniaudioDeviceManager.normalizeDeviceName(requestedDeviceName);
            if (cleanReq.isEmpty() && cfg.deviceName != null && !cfg.deviceName.isBlank()) {
                cleanReq = MiniaudioDeviceManager.normalizeDeviceName(cfg.deviceName);
            }

            List<MiniaudioDeviceManager.DeviceEntry> devices = MiniaudioDeviceManager.refreshDevices(true);
            String defaultDev = MiniaudioDeviceManager.getDefaultDeviceName();

            int targetCh = cfg.resolveTargetChannels();
            int targetSr = cfg.resolveTargetSampleRate();
            int periodFrames = cfg.resolvePeriodSizeInFrames();
            int monoExp = switch (cfg.monoExpansionMode) {
                case 0 -> Miniaudio.ma_mono_expansion_mode_duplicate();
                case 2 -> Miniaudio.ma_mono_expansion_mode_stereo_only();
                default -> Miniaudio.ma_mono_expansion_mode_average();
            };

            Arena a = TbbArena.ofShared();
            MemorySegment pEng = a.allocate(ma_engine.layout());
            MemorySegment onProcessStub = createMasterProcessCallback(a);

            // Initialize native Miniaudio Resource Manager (async native job threads)
            MiniaudioResourceManager rm = null;
            try {
                rm = new MiniaudioResourceManager(targetCh, targetSr, cfg.maResourceManagerAsync && !forceNoDevice);
            } catch (Throwable t) {
                LOGGER.debug("[MiniaudioAudioEngine] Resource manager init skipped: {}", t.getMessage());
            }

            boolean ok = false;
            boolean usedOffline = forceNoDevice;
            boolean usedExclusive = false;
            String resolvedName = cleanReq.isEmpty() ? defaultDev : cleanReq;

            if (forceNoDevice) {
                int ch = targetCh > 0 ? targetCh : 2;
                int sr = targetSr > 0 ? targetSr : 48000;
                ok = tryInitEngine(a, pEng, null, ch, sr, monoExp, periodFrames, rm, onProcessStub, true) == Miniaudio.MA_SUCCESS();
                resolvedName = "Offline Null Mixer (" + ch + "ch)";
            } else {
                // Attempt 0 (Optional): WASAPI Exclusive Low-Latency Mode when explicitly requested
                if (cfg.maWasapiExclusive) {
                    if (tryInitExclusiveWasapi(pEng, cleanReq, targetCh, targetSr, monoExp, periodFrames, rm, onProcessStub)) {
                        ok = true;
                        usedExclusive = true;
                    }
                }
                // Attempt 1: requested device + requested speaker layout + requested rate + latency profile
                if (!ok && tryInitEngine(a, pEng, cleanReq, targetCh, targetSr, monoExp, periodFrames, rm, onProcessStub, false) == Miniaudio.MA_SUCCESS()) {
                    ok = true;
                }
                // Attempt 2: requested device + device native channels/rate/period
                if (!ok && (targetCh != 0 || targetSr != 0 || periodFrames != 0)) {
                    if (tryInitEngine(a, pEng, cleanReq, 0, 0, monoExp, 0, rm, onProcessStub, false) == Miniaudio.MA_SUCCESS()) {
                        ok = true;
                    }
                }
                // Attempt 3: system default device + device native channels/rate
                if (!ok && !cleanReq.isEmpty()) {
                    if (tryInitEngine(a, pEng, null, 0, 0, monoExp, 0, rm, onProcessStub, false) == Miniaudio.MA_SUCCESS()) {
                        ok = true;
                        resolvedName = defaultDev;
                    }
                }
                // Attempt 4: headless noDevice mixer so client never crashes if no audio endpoint exists
                if (!ok) {
                    int fallbackCh = targetCh > 0 ? targetCh : 2;
                    int fallbackSr = targetSr > 0 ? targetSr : 48000;
                    if (tryInitEngine(a, pEng, null, fallbackCh, fallbackSr, monoExp, 0, rm, onProcessStub, true) == Miniaudio.MA_SUCCESS()) {
                        ok = true;
                        usedOffline = true;
                        resolvedName = "Null Mixer Fallback";
                    }
                }
            }

            if (!ok) {
                if (rm != null) rm.close();
                a.close();
                NativeAPIEventHandler.recordInit(NativeAPI.MINIAUDIO, false, "ma_engine_init failed across fallbacks");
                return false;
            }

            this.engineArena = a;
            this.engineSeg = pEng;
            this.resourceManager = rm;
            this.offlineNoDevice = usedOffline;
            this.wasapiExclusiveActive = usedExclusive;
            this.activePeriodFrames = periodFrames;
            this.channels = Math.max(1, Miniaudio.ma_engine_get_channels(pEng));
            this.sampleRate = Math.max(8000, Miniaudio.ma_engine_get_sample_rate(pEng));
            this.nodeGraphSeg = Miniaudio.ma_engine_get_node_graph(pEng);
            this.endpointSeg = Miniaudio.ma_engine_get_endpoint(pEng);
            this.lastMasterPeakLinear = 0.0f;
            this.lastMasterRmsLinear = 0.0f;
            this.limiterEngagedSamples.set(0L);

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

            // Build full multichannel DSP bus rack FIRST so MASTER ma_sound_group attaches directly into dryOutputTarget
            try {
                this.busRack = new MiniaudioAcousticBusRack(this.nodeGraphSeg, this.endpointSeg, this.channels, this.sampleRate);
            } catch (Throwable t) {
                LOGGER.warn("[MiniaudioAudioEngine] Acoustic bus rack creation failed (dry fallback active): {}", t.getMessage());
                this.busRack = null;
            }

            // Initialize live native ma_sound_group category bus hierarchy (MASTER -> dryOutputTarget, 9 sub-buses -> MASTER)
            initCategorySoundGroupsLocked(a, pEng);

            Miniaudio.ma_engine_set_volume(pEng, masterVolume);
            applyListenerNativeLocked();
            applyListenerConeNativeLocked(cfg);
            applySpeedOfSoundLocked(343.0f);

            // Start WASAPI playback thread ONLY AFTER channels, busRack, categoryGroups, and listener state are initialized!
            if (usedExclusive) {
                if (Miniaudio.ma_device_start(this.customDeviceSeg) != Miniaudio.MA_SUCCESS()) {
                    LOGGER.warn("[MiniaudioAudioEngine] WASAPI Exclusive device start failed; retrying Shared mode");
                    shutdownLocked();
                    boolean prevEx = cfg.maWasapiExclusive;
                    cfg.maWasapiExclusive = false;
                    try {
                        return initializeInternal(requestedDeviceName, false);
                    } finally {
                        cfg.maWasapiExclusive = prevEx;
                    }
                }
            } else if (!usedOffline) {
                int startRc = Miniaudio.ma_engine_start(pEng);
                if (startRc != Miniaudio.MA_SUCCESS()) {
                    LOGGER.warn("[MiniaudioAudioEngine] ma_engine_start returned {}, falling back to Offline null mixer", startRc);
                    shutdownLocked();
                    return initializeInternal(null, true);
                }
            }

            this.initialized = true;
            this.lastTickNanos = System.nanoTime();
            cfg.consumeTopologyDirty();

            String layoutTag = describeLayout(this.channels);
            String modeTag = usedExclusive ? "WASAPI-Exclusive" : (usedOffline ? "Offline" : "WASAPI-Shared");
            String detail = this.activeDeviceName + " | " + layoutTag + " @ " + this.sampleRate + " Hz [" + modeTag + "] (OpenAL: Disabled)";
            NativeAPIEventHandler.recordInit(NativeAPI.MINIAUDIO, true, detail);
            LOGGER.info("[MiniaudioAudioEngine] Initialized: {}", detail);
            return true;
        } finally {
            nativeLock.writeLock().unlock();
        }
    }

    private void initCategorySoundGroupsLocked(Arena a, MemorySegment pEng) {
        categoryGroups.clear();
        try {
            // NO_SPATIALIZATION keeps category groups as pure unity multichannel submix buses without double-panning!
            int groupFlags = Miniaudio.MA_SOUND_FLAG_NO_SPATIALIZATION();
            MemorySegment dryTarget = (this.busRack != null) ? this.busRack.getDryOutputTarget() : this.endpointSeg;
            MemorySegment masterGroup = a.allocate(ma_sound_group.layout());
            if (Miniaudio.ma_sound_group_init(pEng, groupFlags, MemorySegment.NULL, masterGroup) == Miniaudio.MA_SUCCESS()) {
                if (dryTarget != null && !dryTarget.equals(MemorySegment.NULL)) {
                    Miniaudio.ma_node_attach_output_bus(masterGroup, 0, dryTarget, 0);
                }
                categoryGroups.put(CategoryBus.MASTER, masterGroup);
                for (CategoryBus bus : CategoryBus.values()) {
                    if (bus == CategoryBus.MASTER) continue;
                    MemorySegment sub = a.allocate(ma_sound_group.layout());
                    if (Miniaudio.ma_sound_group_init(pEng, groupFlags, masterGroup, sub) == Miniaudio.MA_SUCCESS()) {
                        categoryGroups.put(bus, sub);
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[MiniaudioAudioEngine] ma_sound_group hierarchy init skipped: {}", t.getMessage());
        }
    }

    /**
     * Resolves the live dry-mix node target for a voice's {@link CategoryBus}, routing through
     * the native {@code ma_sound_group} submix bus -> {@code MASTER} group -> {@code busRack.dryOutputTarget}.
     */
    public MemorySegment getDryTargetForCategory(@Nullable CategoryBus bus) {
        CategoryBus key = (bus != null) ? bus : CategoryBus.MASTER;
        MemorySegment seg = categoryGroups.get(key);
        if (seg != null && !seg.equals(MemorySegment.NULL)) {
            return seg;
        }
        MemorySegment master = categoryGroups.get(CategoryBus.MASTER);
        if (master != null && !master.equals(MemorySegment.NULL)) {
            return master;
        }
        return (busRack != null) ? busRack.getDryOutputTarget() : endpointSeg;
    }

    public MemorySegment getCategoryGroupPtr(@Nullable CategoryBus bus) {
        if (bus == null) return MemorySegment.NULL;
        MemorySegment seg = categoryGroups.get(bus);
        return (seg != null) ? seg : MemorySegment.NULL;
    }

    public void setCategoryBusVolume(CategoryBus bus, float volume) {
        if (bus == null) return;
        float clamped = Float.isNaN(volume) ? 1.0f : Math.max(0.0f, Math.min(2.0f, volume));
        if (acquireNativeReadLock()) {
            try {
                MemorySegment seg = categoryGroups.get(bus);
                if (seg != null && !seg.equals(MemorySegment.NULL)) {
                    Miniaudio.ma_sound_group_set_volume(seg, clamped);
                }
            } finally {
                releaseNativeReadLock();
            }
        }
    }

    public int getActiveCategoryGroupCount() {
        return categoryGroups.size();
    }

    @Nullable
    public MiniaudioResourceManager getResourceManager() {
        return resourceManager;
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

    public int getActivePeriodFrames() {
        return activePeriodFrames;
    }

    public int getChannels() {
        return channels;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public boolean isWasapiExclusiveActive() {
        return wasapiExclusiveActive;
    }

    public float getLastMasterPeakLinear() {
        return lastMasterPeakLinear;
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

    public float getLastMasterRmsLinear() {
        return lastMasterRmsLinear;
    }

    public float getLastMasterPeakDbfs() {
        float p = lastMasterPeakLinear;
        return (p <= 1e-6f) ? -96.0f : (float) (20.0 * Math.log10(p));
    }

    public long getLimiterEngagedSamples() {
        return limiterEngagedSamples.get();
    }

    public float getAppliedSpeedOfSound() {
        return appliedSpeedOfSound;
    }

    public float getListenerPosX() {
        return listenerPosX;
    }

    public float getListenerPosY() {
        return listenerPosY;
    }

    public float getListenerPosZ() {
        return listenerPosZ;
    }

    public float getListenerDirX() {
        return listenerDirX;
    }

    public float getListenerDirY() {
        return listenerDirY;
    }

    public float getListenerDirZ() {
        return listenerDirZ;
    }

    public float getListenerUpX() {
        return listenerUpX;
    }

    public float getListenerUpY() {
        return listenerUpY;
    }

    public float getListenerUpZ() {
        return listenerUpZ;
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
                applyListenerConeNativeLocked(JZAudioConfig.getInstance());
            } finally {
                releaseNativeReadLock();
            }
        }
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

    private void applyListenerConeNativeLocked(JZAudioConfig cfg) {
        if (engineSeg.equals(MemorySegment.NULL)) return;
        if (cfg.maSoundConesEnabled && cfg.maSpatializationEnabled) {
            float innerRad = (float) Math.toRadians(130.0);
            float outerRad = (float) Math.toRadians(250.0);
            float outerGain = Math.max(0.25f, Math.min(1.0f, cfg.maListenerConeOuterGain));
            Miniaudio.ma_engine_listener_set_cone(engineSeg, 0, innerRad, outerRad, outerGain);
        } else {
            float twoPi = (float) (Math.PI * 2.0);
            Miniaudio.ma_engine_listener_set_cone(engineSeg, 0, twoPi, twoPi, 1.0f);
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

    private void applySpeedOfSoundLocked(float speedMps) {
        if (engineSeg.equals(MemorySegment.NULL)) return;
        if (Math.abs(speedMps - appliedSpeedOfSound) < 1.0f) return;
        try {
            MemorySegment listener0 = ma_engine.listeners(engineSeg, 0);
            Miniaudio.ma_spatializer_listener_set_speed_of_sound(listener0, speedMps);
            appliedSpeedOfSound = speedMps;
        } catch (Throwable ignored) {
        }
    }

    /**
     * Updates shared bus rack DSP parameters, 3-band spectral EQ, fluid resonance, speed of sound,
     * listener velocity, and active spatial/HRTF voices.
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

                AcousticCategory fluid = cfg.artAirAndFluidDamping
                        ? EmbreeAcousticEngine.getInstance().getListenerFluid()
                        : AcousticCategory.AIR;
                float targetSos = (fluid == AcousticCategory.LIQUID_LAVA) ? 2200.0f
                        : ((fluid == AcousticCategory.LIQUID_WATER) ? 1482.0f : 343.0f);
                applySpeedOfSoundLocked(targetSos);

                if (busRack != null) {
                    if (cfg.embreeArtEnabled && EmbreeAcousticEngine.getInstance().isAvailable()) {
                        EnvironmentMetrics env = EmbreeAcousticEngine.getInstance().getCurrentMetrics();
                        float delayMs = cfg.artEarlyReflectionsEnabled ? env.earlyDelayMs() : 20.0f;
                        float decay = cfg.artEarlyReflectionsEnabled ? env.earlyReflectionDecay() : 0.05f;
                        float roomSize = cfg.artReverbEnabled ? env.reverbRoomSize() : 0.12f;
                        float damping = env.reverbDamping();
                        float width = env.reverbWidth();
                        busRack.updateSmooth(delayMs, decay, roomSize, damping, width, Math.min(1.0f, dt * 6.0f));

                        boolean fluidActive = cfg.artAirAndFluidDamping && (env.listenerUnderwater() || env.listenerUnderLava());
                        busRack.updateSpectralFilters(
                                20.0f,
                                cfg.maEqLowGainDb,
                                cfg.maEqMidGainDb,
                                cfg.maEqHighGainDb,
                                env.materialEqLowDb(),
                                env.materialEqMidDb(),
                                env.materialPeakFreqHz(),
                                env.materialPeakGainDb(),
                                env.materialEqHighDb(),
                                env.meanFreePathBlocks(),
                                fluidActive && env.listenerUnderwater(),
                                fluidActive && env.listenerUnderLava(),
                                cfg.maMaterialEqEnabled,
                                cfg.maLfsEnabled,
                                cfg.maHfsEnabled
                        );
                    } else if (cfg.maBuiltInDspEnabled) {
                        busRack.updateSmooth(
                                cfg.maManualDelayTimeMs,
                                0.24f,
                                cfg.maManualReverbRoomSize,
                                cfg.maManualReverbDamping,
                                0.85f,
                                Math.min(1.0f, dt * 8.0f)
                        );
                        busRack.updateSpectralFilters(
                                cfg.maManualHpfCutoffHz,
                                cfg.maEqLowGainDb,
                                cfg.maEqMidGainDb,
                                cfg.maEqHighGainDb,
                                0.0f,
                                0.0f,
                                1200.0f,
                                0.0f,
                                0.0f,
                                24.0f,
                                false,
                                false,
                                cfg.maMaterialEqEnabled,
                                cfg.maLfsEnabled,
                                cfg.maHfsEnabled
                        );
                    } else {
                        busRack.updateSmooth(20.0f, 0.05f, 0.10f, 0.50f, 0.50f, Math.min(1.0f, dt * 8.0f));
                        busRack.updateSpectralFilters(
                                20.0f,
                                cfg.maEqLowGainDb,
                                cfg.maEqMidGainDb,
                                cfg.maEqHighGainDb,
                                0.0f,
                                0.0f,
                                1200.0f,
                                0.0f,
                                0.0f,
                                24.0f,
                                false,
                                false,
                                cfg.maMaterialEqEnabled,
                                cfg.maLfsEnabled,
                                cfg.maHfsEnabled
                        );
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
        if (acquireNativeReadLock()) {
            try {
                applyListenerConeNativeLocked(cfg);
                if (busRack != null) {
                    float hpf = (!cfg.embreeArtEnabled && cfg.maBuiltInDspEnabled) ? cfg.maManualHpfCutoffHz : 20.0f;
                    busRack.updateSpectralFilters(
                            hpf,
                            cfg.maEqLowGainDb,
                            cfg.maEqMidGainDb,
                            cfg.maEqHighGainDb,
                            0.0f,
                            0.0f,
                            1200.0f,
                            0.0f,
                            0.0f,
                            24.0f,
                            false,
                            false,
                            cfg.maMaterialEqEnabled,
                            cfg.maLfsEnabled,
                            cfg.maHfsEnabled
                    );
                }
            } finally {
                releaseNativeReadLock();
            }
        }
        for (MiniaudioVoice v : activeVoices) {
            if (!v.isDestroyed()) {
                v.onConfigLiveUpdate(cfg);
            }
        }
    }

    /**
     * Reads mixed floating-point PCM frames when initialized in offline {@code noDevice} mode.
     */
    public long readOfflineFrames(MemorySegment outF32, long frameCount) {
        if (!initialized || !offlineNoDevice || outF32 == null || frameCount <= 0) return 0L;
        if (!acquireNativeReadLock()) return 0L;
        try {
            try (Arena tmp = TbbArena.ofConfined()) {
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
        String mode = (cfg.maHrtfEnabled && channels == 2) ? "HRTF" : "VBAP";
        String excl = wasapiExclusiveActive ? "+EXCL" : "";
        String artStr = cfg.embreeArtEnabled
                ? String.format(" | Embree4 ART(%dr/%db/%.0fm): RT60 %.2fs, %s (Enc %.0f%%)",
                cfg.resolveRayCount(), cfg.resolveMaxBounces(), cfg.resolveMaxRange(),
                env.estimatedRt60Seconds(), env.dominantSurface().displayName, env.enclosureFactor() * 100f)
                : (cfg.maBuiltInDspEnabled ? " | Hazir MA DSP" : " | Direct " + mode);
        return String.format("Miniaudio %s %dHz [%s%s %.1fdBFS] | %d/%d + %d/%d voices%s",
                describeLayout(channels),
                sampleRate,
                mode, excl,
                getLastMasterPeakDbfs(),
                staticVoiceCount.get(), MAX_STATIC_VOICES,
                streamingVoiceCount.get(), MAX_STREAMING_VOICES,
                artStr);
    }

    private void shutdownLocked() {
        initialized = false;
        wasapiExclusiveActive = false;

        if (!customDeviceSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_device_stop(customDeviceSeg);
            } catch (Throwable ignored) {
            }
        }
        if (!engineSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_engine_stop(engineSeg);
            } catch (Throwable ignored) {
            }
        }
        // Reset channels strictly after playback threads stop so no stale channel count survives across reloads
        this.channels = 0;

        for (MiniaudioVoice v : activeVoices) {
            try {
                v.destroyUnderEngineWriteLock();
            } catch (Throwable ignored) {
            }
        }
        activeVoices.clear();
        staticVoiceCount.set(0);
        streamingVoiceCount.set(0);

        // Uninit child ma_sound_groups first, then MASTER, then busRack (clean reverse-topological teardown)
        for (Map.Entry<CategoryBus, MemorySegment> e : categoryGroups.entrySet()) {
            if (e.getKey() == CategoryBus.MASTER) continue;
            MemorySegment grp = e.getValue();
            if (grp != null && !grp.equals(MemorySegment.NULL)) {
                try {
                    Miniaudio.ma_node_detach_all_output_buses(grp);
                    Miniaudio.ma_sound_group_uninit(grp);
                } catch (Throwable ignored) {
                }
            }
        }
        MemorySegment masterGrp = categoryGroups.get(CategoryBus.MASTER);
        if (masterGrp != null && !masterGrp.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_node_detach_all_output_buses(masterGrp);
                Miniaudio.ma_sound_group_uninit(masterGrp);
            } catch (Throwable ignored) {
            }
        }
        categoryGroups.clear();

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
        if (!customDeviceSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_device_uninit(customDeviceSeg);
            } catch (Throwable ignored) {
            }
            customDeviceSeg = MemorySegment.NULL;
        }
        if (!customContextSeg.equals(MemorySegment.NULL)) {
            try {
                Miniaudio.ma_context_uninit(customContextSeg);
            } catch (Throwable ignored) {
            }
            customContextSeg = MemorySegment.NULL;
        }
        if (exclusiveArena != null) {
            try {
                exclusiveArena.close();
            } catch (Throwable ignored) {
            }
            exclusiveArena = null;
        }
        if (resourceManager != null) {
            try {
                resourceManager.close();
            } catch (Throwable ignored) {
            }
            resourceManager = null;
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

    public void shutdown() {
        nativeLock.writeLock().lock();
        try {
            shutdownLocked();
        } finally {
            nativeLock.writeLock().unlock();
        }
    }

    /**
     * Native {@code ma_sound_group} category bus identifiers matching Minecraft {@code SoundSource} channels.
     */
    public enum CategoryBus {
        MASTER, MUSIC, RECORDS, WEATHER, BLOCKS, HOSTILE, NEUTRAL, PLAYERS, AMBIENT, VOICE
    }
}
