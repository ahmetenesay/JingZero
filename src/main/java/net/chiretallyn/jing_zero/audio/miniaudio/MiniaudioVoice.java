package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.OcclusionMetrics;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.config.ma_audio_buffer_config;
import net.chiretallyn.miniaudio.config.ma_sound_config;
import net.chiretallyn.miniaudio.config.ma_splitter_node_config;
import net.chiretallyn.miniaudio.dsp.ma_lpf_node;
import net.chiretallyn.miniaudio.dsp.ma_sound;
import net.chiretallyn.miniaudio.dsp.ma_splitter_node;
import net.chiretallyn.miniaudio.types.ma_audio_buffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bare-metal Miniaudio playback voice backing one Minecraft {@code Channel}.
 * <p>
 * Signal graph per 3D spatialized voice:
 * <pre>
 *   [ma_audio_buffer | ma_pcm_rb]
 *              │
 *         [ma_sound]  (multichannel VBAP 2.0/4.0/5.1 Z906/7.1, pitch, distance attenuation, doppler)
 *              │  (pInitialAttachment)
 *       [ma_lpf_node] (Embree CPU ART occlusion &amp; fluid/air HF cutoff OR manual DSP LPF)
 *              │
 *     [ma_splitter_node]
 *       ├─ Bus 0 ──► endpoint                  (direct dry gain)
 *       ├─ Bus 1 ──► earlyInputSplitter        (3-tap ma_delay_node early reflections)
 *       └─ Bus 2 ──► reverbInputNode           (multichannel verblib rack)
 * </pre>
 * Relative 2D UI &amp; Music voices attach directly to {@code endpoint} with {@code NO_SPATIALIZATION}
 * so music and interface sounds stay dry, crisp, and unaffected by room walls.
 */
public final class MiniaudioVoice {

    public static final int STATE_INITIAL = 4113; // AL_INITIAL
    public static final int STATE_PLAYING = 4114; // AL_PLAYING
    public static final int STATE_PAUSED = 4115; // AL_PAUSED
    public static final int STATE_STOPPED = 4116; // AL_STOPPED
    private static final Logger LOGGER = LogManager.getLogger("JingZero-MiniaudioVoice");
    private final MiniaudioAudioEngine engine;
    private final boolean streaming;
    private final AtomicBoolean destroyed = new AtomicBoolean(false);
    // Native resources guarded by `voiceLock`
    private final Object voiceLock = new Object();
    private volatile int state = STATE_INITIAL;
    // Channel attributes staged before or updated during playback
    private volatile float volume = 1.0f;
    private volatile float pitch = 1.0f;
    private volatile boolean looping = false;
    private volatile boolean relative = false;
    private volatile boolean attenuationEnabled = true;
    private volatile float maxDistance = 16.0f;
    private volatile float posX = 0.0f;
    private volatile float posY = 0.0f;
    private volatile float posZ = 0.0f;
    private float prevPosX = 0.0f;
    private float prevPosY = 0.0f;
    private float prevPosZ = 0.0f;
    private boolean hasPrevPos = false;
    private volatile boolean bypassAcousticDsp = false;
    private Arena voiceArena;
    private MemorySegment soundSeg;
    private MemorySegment audioBufferSeg;
    private MemorySegment lpfNodeSeg;
    private MemorySegment splitterNodeSeg;
    private boolean hasDspChain = false;
    private boolean hasAudioBuffer = false;
    private boolean hasSound = false;
    private MiniaudioSoundBuffer retainedStaticBuffer;
    private MiniaudioStreamRing streamRing;

    // Smoothed DSP telemetry & state
    private float curLpfCutoffHz = 20000.0f;
    private float targetLpfCutoffHz = 20000.0f;
    private float curDirectGain = 1.0f;
    private float targetDirectGain = 1.0f;
    private float curEarlySend = 0.0f;
    private float targetEarlySend = 0.0f;
    private float curReverbSend = 0.0f;
    private float targetReverbSend = 0.0f;
    private float appliedLpfCutoffHz = -1.0f;
    private long lastOcclusionTraceNs = 0L;

    public MiniaudioVoice(MiniaudioAudioEngine engine, boolean streaming) {
        this.engine = engine;
        this.streaming = streaming;
    }

    private static float clamp(float v, float min, float max) {
        if (Float.isNaN(v)) return min;
        return Math.max(min, Math.min(max, v));
    }

    public boolean isStreaming() {
        return streaming;
    }

    public boolean isDestroyed() {
        return destroyed.get();
    }

    public void setBypassAcousticDsp(boolean bypass) {
        this.bypassAcousticDsp = bypass;
        synchronized (voiceLock) {
            if (bypass) {
                curLpfCutoffHz = 20000.0f;
                targetLpfCutoffHz = 20000.0f;
                curDirectGain = 1.0f;
                targetDirectGain = 1.0f;
                curEarlySend = 0.0f;
                targetEarlySend = 0.0f;
                curReverbSend = 0.0f;
                targetReverbSend = 0.0f;
            }
            if (hasSound && soundSeg != null) {
                evaluateTargets(JZAudioConfig.getInstance(), true);
                if (bypass && hasDspChain && lpfNodeSeg != null && engine.acquireNativeReadLock()) {
                    try {
                        applyCurrentDspOutputsLocked();
                    } finally {
                        engine.releaseNativeReadLock();
                    }
                }
            }
        }
    }

    public int getState() {
        if (destroyed.get()) {
            return STATE_STOPPED;
        }
        synchronized (voiceLock) {
            if (state == STATE_PLAYING && hasSound && soundSeg != null) {
                if (streamRing != null) {
                    if (streamRing.isDrainedAndEof()) {
                        Miniaudio.ma_sound_stop(soundSeg);
                        state = STATE_STOPPED;
                    }
                } else if (!looping && Miniaudio.ma_sound_at_end(soundSeg) != 0) {
                    state = STATE_STOPPED;
                }
            }
            return state;
        }
    }

    public boolean playing() {
        return getState() == STATE_PLAYING;
    }

    public boolean stopped() {
        return getState() == STATE_STOPPED;
    }

    public void play() {
        if (destroyed.get()) return;
        synchronized (voiceLock) {
            state = STATE_PLAYING;
            if (hasSound && soundSeg != null) {
                Miniaudio.ma_sound_start(soundSeg);
            }
        }
    }

    public void pause() {
        if (destroyed.get()) return;
        synchronized (voiceLock) {
            if (state == STATE_PLAYING) {
                state = STATE_PAUSED;
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_stop(soundSeg);
                }
            }
        }
    }

    public void unpause() {
        if (destroyed.get()) return;
        synchronized (voiceLock) {
            if (state == STATE_PAUSED) {
                state = STATE_PLAYING;
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_start(soundSeg);
                }
            }
        }
    }

    public void stop() {
        synchronized (voiceLock) {
            state = STATE_STOPPED;
            if (hasSound && soundSeg != null) {
                Miniaudio.ma_sound_stop(soundSeg);
            }
        }
    }

    public void setVolume(float vol) {
        float clamped = Float.isNaN(vol) ? 1.0f : Math.max(0.0f, Math.min(4.0f, vol));
        this.volume = clamped;
        synchronized (voiceLock) {
            if (hasSound && soundSeg != null) {
                Miniaudio.ma_sound_set_volume(soundSeg, clamped);
            }
        }
    }

    public void setPitch(float pitchVal) {
        float clamped = Float.isNaN(pitchVal) ? 1.0f : Math.max(0.10f, Math.min(4.0f, pitchVal));
        this.pitch = clamped;
        synchronized (voiceLock) {
            if (hasSound && soundSeg != null) {
                Miniaudio.ma_sound_set_pitch(soundSeg, clamped);
            }
        }
    }

    public void setLooping(boolean looping) {
        this.looping = looping;
        synchronized (voiceLock) {
            if (hasSound && soundSeg != null) {
                Miniaudio.ma_sound_set_looping(soundSeg, looping ? 1 : 0);
            }
        }
    }

    public void setRelative(boolean rel) {
        this.relative = rel;
        synchronized (voiceLock) {
            if (hasSound && soundSeg != null) {
                applySpatialSettingsLocked(JZAudioConfig.getInstance());
            }
        }
    }

    public void disableAttenuation() {
        this.attenuationEnabled = false;
        synchronized (voiceLock) {
            if (hasSound && soundSeg != null) {
                applySpatialSettingsLocked(JZAudioConfig.getInstance());
            }
        }
    }

    public void linearAttenuation(float maxDist) {
        this.attenuationEnabled = true;
        this.maxDistance = Float.isNaN(maxDist) ? 16.0f : Math.max(1.0f, maxDist);
        synchronized (voiceLock) {
            if (hasSound && soundSeg != null) {
                applySpatialSettingsLocked(JZAudioConfig.getInstance());
            }
        }
    }

    public void setPosition(float x, float y, float z) {
        this.posX = x;
        this.posY = y;
        this.posZ = z;
        synchronized (voiceLock) {
            if (hasSound && soundSeg != null) {
                Miniaudio.ma_sound_set_position(soundSeg, x, y, z);
            }
        }
    }

    @Nullable
    public MiniaudioStreamRing getStreamRing() {
        synchronized (voiceLock) {
            return streamRing;
        }
    }

    /**
     * Attaches an immutable shared {@link MiniaudioSoundBuffer} with an independent per-voice
     * {@code ma_audio_buffer} cursor and Miniaudio DSP node chain.
     */
    public void attachStaticBuffer(MiniaudioSoundBuffer buffer) {
        if (destroyed.get() || buffer == null || buffer.isDisposed()) return;
        if (!buffer.retain()) return;

        synchronized (voiceLock) {
            if (destroyed.get()) {
                buffer.release();
                return;
            }
            cleanupNativeLocked();
            this.retainedStaticBuffer = buffer;

            if (!engine.acquireNativeReadLock()) {
                cleanupNativeLocked();
                return;
            }
            try {
                if (!engine.isEngineReady()) {
                    return;
                }
                Arena a = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
                this.voiceArena = a;

                MemorySegment ab = a.allocate(ma_audio_buffer.layout());
                MemorySegment abCfg = Miniaudio.ma_audio_buffer_config_init(
                        a, buffer.getMaFormat(), buffer.getChannels(),
                        buffer.getFrameCount(), buffer.getPcmSegment(), MemorySegment.NULL);
                ma_audio_buffer_config.sampleRate(abCfg, buffer.getSampleRate());
                int abRc = Miniaudio.ma_audio_buffer_init(abCfg, ab);
                if (abRc != Miniaudio.MA_SUCCESS()) {
                    LOGGER.warn("[MiniaudioVoice] ma_audio_buffer_init failed: {}", abRc);
                    cleanupNativeLocked();
                    return;
                }
                this.audioBufferSeg = ab;
                this.hasAudioBuffer = true;

                initSoundAndDspLocked(a, ab);
            } finally {
                engine.releaseNativeReadLock();
            }
        }
    }

    /**
     * Attaches a streaming {@link MiniaudioStreamRing} ({@code ma_pcm_rb}) to this voice.
     */
    public void attachStreamRing(MiniaudioStreamRing ring) {
        if (destroyed.get() || ring == null) return;
        synchronized (voiceLock) {
            if (destroyed.get()) {
                ring.close();
                return;
            }
            cleanupNativeLocked();
            this.streamRing = ring;

            if (!engine.acquireNativeReadLock()) {
                cleanupNativeLocked();
                return;
            }
            try {
                if (!engine.isEngineReady()) {
                    return;
                }
                Arena a = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
                this.voiceArena = a;
                initSoundAndDspLocked(a, ring.getDataSourceSegment());
            } finally {
                engine.releaseNativeReadLock();
            }
        }
    }

    private void initSoundAndDspLocked(Arena a, MemorySegment dataSourceSeg) {
        MemorySegment pEngine = engine.getEnginePtr();
        MemorySegment nodeGraph = engine.getNodeGraphPtr();
        MemorySegment endpoint = engine.getEndpointPtr();
        MiniaudioAcousticBusRack busRack = engine.getBusRack();
        int outCh = engine.getChannels();
        int outSr = engine.getSampleRate();
        JZAudioConfig cfg = JZAudioConfig.getInstance();

        boolean useDsp = !bypassAcousticDsp && !relative && attenuationEnabled
                && !nodeGraph.equals(MemorySegment.NULL);

        // Evaluate immediate first-frame occlusion before sound starts so walls muffle frame 0 cleanly
        evaluateTargets(cfg, true);
        curLpfCutoffHz = targetLpfCutoffHz;
        curDirectGain = targetDirectGain;
        curEarlySend = targetEarlySend;
        curReverbSend = targetReverbSend;

        MemorySegment dryTarget = (busRack != null) ? busRack.getDryOutputTarget() : endpoint;
        MemorySegment attachTarget = dryTarget;
        if (useDsp) {
            try (Arena tmp = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                double safeCutoff = Math.max(80.0, Math.min(curLpfCutoffHz, outSr * 0.45));
                MemorySegment lpfCfg = Miniaudio.ma_lpf_node_config_init(tmp, outCh, outSr, safeCutoff, 2);
                MemorySegment lpf = a.allocate(ma_lpf_node.layout());
                int lpfRc = Miniaudio.ma_lpf_node_init(nodeGraph, lpfCfg, MemorySegment.NULL, lpf);

                if (busRack != null) {
                    MemorySegment splCfg = Miniaudio.ma_splitter_node_config_init(tmp, outCh);
                    ma_splitter_node_config.outputBusCount(splCfg, 3);
                    MemorySegment spl = a.allocate(ma_splitter_node.layout());
                    int splRc = Miniaudio.ma_splitter_node_init(nodeGraph, splCfg, MemorySegment.NULL, spl);

                    if (lpfRc == Miniaudio.MA_SUCCESS() && splRc == Miniaudio.MA_SUCCESS()) {
                        Miniaudio.ma_node_attach_output_bus(lpf, 0, spl, 0);
                        Miniaudio.ma_node_attach_output_bus(spl, 0, dryTarget, 0);
                        Miniaudio.ma_node_attach_output_bus(spl, 1, busRack.getEarlyInputNode(), 0);
                        Miniaudio.ma_node_attach_output_bus(spl, 2, busRack.getReverbInputNode(), 0);

                        Miniaudio.ma_node_set_output_bus_volume(spl, 0, curDirectGain);
                        Miniaudio.ma_node_set_output_bus_volume(spl, 1, curEarlySend);
                        Miniaudio.ma_node_set_output_bus_volume(spl, 2, curReverbSend);

                        this.lpfNodeSeg = lpf;
                        this.splitterNodeSeg = spl;
                        this.hasDspChain = true;
                        this.appliedLpfCutoffHz = curLpfCutoffHz;
                        attachTarget = lpf;
                    } else {
                        if (lpfRc == Miniaudio.MA_SUCCESS()) Miniaudio.ma_lpf_node_uninit(lpf, MemorySegment.NULL);
                        if (splRc == Miniaudio.MA_SUCCESS()) Miniaudio.ma_splitter_node_uninit(spl, MemorySegment.NULL);
                    }
                } else if (lpfRc == Miniaudio.MA_SUCCESS()) {
                    // Dry-only fallback if acoustic bus rack is unavailable: preserve direct occlusion LPF + attenuation
                    Miniaudio.ma_node_attach_output_bus(lpf, 0, dryTarget, 0);
                    Miniaudio.ma_node_set_output_bus_volume(lpf, 0, curDirectGain);
                    this.lpfNodeSeg = lpf;
                    this.splitterNodeSeg = null;
                    this.hasDspChain = true;
                    this.appliedLpfCutoffHz = curLpfCutoffHz;
                    attachTarget = lpf;
                }
            }
        }

        try (Arena tmp = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment sCfg = Miniaudio.ma_sound_config_init_2(tmp, pEngine);
            ma_sound_config.pDataSource(sCfg, dataSourceSeg);
            ma_sound_config.channelsOut(sCfg, outCh);
            ma_sound_config.pInitialAttachment(sCfg, attachTarget);
            ma_sound_config.initialAttachmentInputBusIndex(sCfg, 0);

            int flags = 0;
            if (looping) {
                flags |= Miniaudio.MA_SOUND_FLAG_LOOPING();
            }
            if (relative || !cfg.maSpatializationEnabled) {
                flags |= Miniaudio.MA_SOUND_FLAG_NO_SPATIALIZATION();
            }
            ma_sound_config.flags(sCfg, flags);

            MemorySegment snd = a.allocate(ma_sound.layout());
            int rc = Miniaudio.ma_sound_init_ex(pEngine, sCfg, snd);
            if (rc != Miniaudio.MA_SUCCESS()) {
                LOGGER.warn("[MiniaudioVoice] ma_sound_init_ex failed: {}", rc);
                cleanupNativeLocked();
                return;
            }
            this.soundSeg = snd;
            this.hasSound = true;

            Miniaudio.ma_sound_set_volume(snd, volume);
            Miniaudio.ma_sound_set_pitch(snd, pitch);
            Miniaudio.ma_sound_set_looping(snd, looping ? 1 : 0);
            Miniaudio.ma_sound_set_position(snd, posX, posY, posZ);
            this.prevPosX = posX;
            this.prevPosY = posY;
            this.prevPosZ = posZ;
            this.hasPrevPos = true;

            applySpatialSettingsLocked(cfg);

            if (state == STATE_PLAYING) {
                Miniaudio.ma_sound_start(snd);
            }
        }
    }

    private void applySpatialSettingsLocked(JZAudioConfig cfg) {
        if (!hasSound || soundSeg == null) return;
        boolean spatial = !relative && cfg.maSpatializationEnabled;
        Miniaudio.ma_sound_set_spatialization_enabled(soundSeg, spatial ? 1 : 0);
        Miniaudio.ma_sound_set_positioning(
                soundSeg, relative ? Miniaudio.ma_positioning_relative() : Miniaudio.ma_positioning_absolute());

        if (!attenuationEnabled || !spatial) {
            Miniaudio.ma_sound_set_attenuation_model(soundSeg, Miniaudio.ma_attenuation_model_none());
            Miniaudio.ma_sound_set_doppler_factor(soundSeg, 0.0f);
        } else {
            int model = switch (cfg.maAttenuationModel) {
                case 0 -> Miniaudio.ma_attenuation_model_none();
                case 1 -> Miniaudio.ma_attenuation_model_inverse();
                case 3 -> Miniaudio.ma_attenuation_model_exponential();
                default -> Miniaudio.ma_attenuation_model_linear();
            };
            Miniaudio.ma_sound_set_attenuation_model(soundSeg, model);
            Miniaudio.ma_sound_set_min_distance(soundSeg, 1.0f);
            Miniaudio.ma_sound_set_max_distance(soundSeg, Math.max(1.5f, maxDistance));
            Miniaudio.ma_sound_set_rolloff(soundSeg, cfg.maRolloff);
            Miniaudio.ma_sound_set_doppler_factor(soundSeg, cfg.maDopplerFactor);
        }
    }

    /**
     * Evaluates live Miniaudio spatial &amp; DSP targets + Embree CPU ART occlusion smoothly.
     */
    public void tickUpdate(JZAudioConfig cfg, float dtSeconds) {
        if (destroyed.get()) return;

        synchronized (voiceLock) {
            if (!hasSound || soundSeg == null) return;
            if (streamRing != null && state == STATE_PLAYING && streamRing.isDrainedAndEof()) {
                Miniaudio.ma_sound_stop(soundSeg);
                state = STATE_STOPPED;
                return;
            }
            if (state != STATE_PLAYING) return;

            // Update source velocity for Miniaudio Doppler
            if (!relative && cfg.maSpatializationEnabled && cfg.maDopplerFactor > 0.001f && dtSeconds > 0.001f) {
                if (hasPrevPos) {
                    float vx = clamp((posX - prevPosX) / dtSeconds, -60.0f, 60.0f);
                    float vy = clamp((posY - prevPosY) / dtSeconds, -60.0f, 60.0f);
                    float vz = clamp((posZ - prevPosZ) / dtSeconds, -60.0f, 60.0f);
                    Miniaudio.ma_sound_set_velocity(soundSeg, vx, vy, vz);
                }
                prevPosX = posX;
                prevPosY = posY;
                prevPosZ = posZ;
                hasPrevPos = true;
            }

            if (!hasDspChain || lpfNodeSeg == null) {
                return;
            }

            long now = System.nanoTime();
            boolean traceNow = (now - lastOcclusionTraceNs) >= 50_000_000L; // 20 Hz per-voice occlusion probe
            if (traceNow) {
                lastOcclusionTraceNs = now;
                evaluateTargets(cfg, false);
            }

            // Exponential smoothing to prevent zipper noise / pops
            float alpha = Math.min(1.0f, Math.max(0.10f, dtSeconds * 12.0f));
            curLpfCutoffHz += (targetLpfCutoffHz - curLpfCutoffHz) * alpha;
            curDirectGain += (targetDirectGain - curDirectGain) * alpha;
            curEarlySend += (targetEarlySend - curEarlySend) * alpha;
            curReverbSend += (targetReverbSend - curReverbSend) * alpha;

            applyCurrentDspOutputsLocked();
        }
    }

    private void applyCurrentDspOutputsLocked() {
        if (splitterNodeSeg != null) {
            Miniaudio.ma_node_set_output_bus_volume(splitterNodeSeg, 0, curDirectGain);
            Miniaudio.ma_node_set_output_bus_volume(splitterNodeSeg, 1, curEarlySend);
            Miniaudio.ma_node_set_output_bus_volume(splitterNodeSeg, 2, curReverbSend);
        } else if (lpfNodeSeg != null) {
            Miniaudio.ma_node_set_output_bus_volume(lpfNodeSeg, 0, curDirectGain);
        }

        if (lpfNodeSeg != null && Math.abs(curLpfCutoffHz - appliedLpfCutoffHz) / Math.max(200.0f, appliedLpfCutoffHz) > 0.05f) {
            try (Arena tmp = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                int sr = engine.getSampleRate();
                double safeCutoff = Math.max(80.0, Math.min(curLpfCutoffHz, sr * 0.45));
                MemorySegment lpfCfg = Miniaudio.ma_lpf_config_init(
                        tmp, Miniaudio.ma_format_f32(), engine.getChannels(), sr, safeCutoff, 2);
                int rc = Miniaudio.ma_lpf_node_reinit(lpfCfg, lpfNodeSeg);
                if (rc == Miniaudio.MA_SUCCESS()) {
                    appliedLpfCutoffHz = curLpfCutoffHz;
                }
            }
        }
    }

    public void onConfigLiveUpdate(JZAudioConfig cfg) {
        synchronized (voiceLock) {
            if (!hasSound || soundSeg == null) return;
            applySpatialSettingsLocked(cfg);
            evaluateTargets(cfg, true);
        }
    }

    private void evaluateTargets(JZAudioConfig cfg, boolean forceArtTrace) {
        if (bypassAcousticDsp || relative || !attenuationEnabled) {
            targetLpfCutoffHz = 20000.0f;
            targetDirectGain = 1.0f;
            targetEarlySend = 0.0f;
            targetReverbSend = 0.0f;
            return;
        }

        if (cfg.embreeArtEnabled && EmbreeAcousticEngine.getInstance().isAvailable()) {
            EmbreeAcousticEngine art = EmbreeAcousticEngine.getInstance();
            EnvironmentMetrics env = art.getCurrentMetrics();
            OcclusionMetrics occ = art.solveSourceOcclusion(posX, posY, posZ);

            targetDirectGain = cfg.artOcclusionEnabled ? occ.directGain() : 1.0f;
            targetLpfCutoffHz = (cfg.artOcclusionEnabled || cfg.artAirAndFluidDamping)
                    ? occ.lowPassCutoffHz() : 20000.0f;
            targetEarlySend = cfg.artEarlyReflectionsEnabled
                    ? clamp(env.earlyReflectionWet() * cfg.artEarlyReflectionScale * (1.0f - occ.occlusionFraction() * 0.35f), 0.0f, 0.70f)
                    : 0.0f;
            targetReverbSend = cfg.artReverbEnabled
                    ? clamp(env.reverbWet() * cfg.artReverbWetScale * (1.0f - occ.occlusionFraction() * 0.25f), 0.0f, 0.85f)
                    : 0.0f;
        } else if (cfg.maBuiltInDspEnabled) {
            targetDirectGain = 1.0f;
            targetLpfCutoffHz = cfg.maManualLpfCutoffHz;
            targetEarlySend = cfg.maManualDelayWet;
            targetReverbSend = cfg.maManualReverbWet;
        } else {
            targetDirectGain = 1.0f;
            targetLpfCutoffHz = 20000.0f;
            targetEarlySend = 0.0f;
            targetReverbSend = 0.0f;
        }
    }

    public float getCurLpfCutoffHz() {
        return curLpfCutoffHz;
    }

    public float getCurReverbSend() {
        return curReverbSend;
    }

    public float getCurEarlySend() {
        return curEarlySend;
    }

    public float getCurDirectGain() {
        return curDirectGain;
    }

    public void destroy() {
        if (!destroyed.compareAndSet(false, true)) return;
        synchronized (voiceLock) {
            state = STATE_STOPPED;
            cleanupNativeLocked();
        }
    }

    private void cleanupNativeLocked() {
        boolean lockedEngine = engine.acquireNativeReadLock();
        try {
            if (hasSound && soundSeg != null) {
                try {
                    Miniaudio.ma_sound_stop(soundSeg);
                    Miniaudio.ma_sound_uninit(soundSeg);
                } catch (Throwable ignored) {
                }
            }
            if (hasDspChain) {
                if (splitterNodeSeg != null) {
                    try {
                        Miniaudio.ma_node_detach_all_output_buses(splitterNodeSeg);
                        Miniaudio.ma_splitter_node_uninit(splitterNodeSeg, MemorySegment.NULL);
                    } catch (Throwable ignored) {
                    }
                }
                if (lpfNodeSeg != null) {
                    try {
                        Miniaudio.ma_node_detach_all_output_buses(lpfNodeSeg);
                        Miniaudio.ma_lpf_node_uninit(lpfNodeSeg, MemorySegment.NULL);
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (hasAudioBuffer && audioBufferSeg != null) {
                try {
                    Miniaudio.ma_audio_buffer_uninit(audioBufferSeg);
                } catch (Throwable ignored) {
                }
            }
        } finally {
            if (lockedEngine) {
                engine.releaseNativeReadLock();
            }
        }

        hasSound = false;
        hasDspChain = false;
        hasAudioBuffer = false;
        soundSeg = null;
        lpfNodeSeg = null;
        splitterNodeSeg = null;
        audioBufferSeg = null;

        if (retainedStaticBuffer != null) {
            retainedStaticBuffer.release();
            retainedStaticBuffer = null;
        }
        if (streamRing != null) {
            streamRing.close();
            streamRing = null;
        }
        if (voiceArena != null) {
            try {
                voiceArena.close();
            } catch (Throwable ignored) {
            }
            voiceArena = null;
        }
    }
}
