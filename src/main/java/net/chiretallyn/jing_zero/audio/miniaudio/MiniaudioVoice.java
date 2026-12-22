package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.OcclusionMetrics;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine.CategoryBus;
import net.chiretallyn.jing_zero.memory.TbbArena;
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
 * Strict concurrency invariant: {@code MiniaudioAudioEngine.nativeLock} is ALWAYS acquired BEFORE
 * {@code voiceLock} everywhere, eliminating all AB-BA deadlocks during hot audio reloads and
 * guaranteeing zero unlocked native {@code ma_sound}/{@code ma_node} access.
 * <p>
 * Signal graph per 3D spatialized voice:
 * <pre>
 *   [ma_audio_buffer | ma_pcm_rb]
 *              │
 *         [ma_sound]  (multichannel VBAP 2.0/4.0/5.1 Z906/7.1, pitch, distance attenuation, Doppler, directional cone)
 *              │  (pInitialAttachment)
 *     [Optional ma_ltrim_node] (leading-silence trimmer for tight percussive attacks)
 *              │
 *       [ma_lpf_node] (Embree 4 7-ray Fresnel occlusion + diffraction + ISO 9613-1 air/fluid cutoff OR manual DSP LPF)
 *              │
 *  [Optional MiniaudioBinauralHrtf] (Stereo 2.0: Brown-Duda head-shadow biquads + pinna notch + Woodworth fractional ITD)
 *              │
 *     [ma_splitter_node (4 buses)]
 *       ├─ Bus 0 ──► ma_sound_group(CategoryBus) -> MASTER group -> dryOutputTarget (Master HPF/3-Band EQ/LFE -> endpoint)
 *       ├─ Bus 1 ──► earlyInputSplitter       (5-tap 16/38/75/180/420 ms ma_delay_node -> material color peak)
 *       ├─ Bus 2 ──► reverbInputNode          (HPF -> Notch -> LoShelf -> Peak -> HiShelf -> Multichannel verblib)
 *       └─ Bus 3 ──► fluidResonanceBpfNode    (Underwater 420 Hz / Under-Lava 210 Hz ma_bpf_node cavity resonance)
 * </pre>
 */
public final class MiniaudioVoice {

    private volatile AcousticProfile acousticProfile = AcousticProfile.NORMAL;

    public static final int STATE_INITIAL = 4113; // AL_INITIAL
    public static final int STATE_PLAYING = 4114; // AL_PLAYING
    public static final int STATE_PAUSED = 4115; // AL_PAUSED
    public static final int STATE_STOPPED = 4116; // AL_STOPPED
    private static final Logger LOGGER = LogManager.getLogger("JingZero-MiniaudioVoice");

    private final MiniaudioAudioEngine engine;
    private final boolean streaming;
    private final AtomicBoolean destroyed = new AtomicBoolean(false);
    private final Object voiceLock = new Object();

    private volatile int state = STATE_INITIAL;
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

    public AcousticProfile getAcousticProfile() {
        return acousticProfile;
    }
    private volatile CategoryBus categoryBus = CategoryBus.MASTER;
    private volatile boolean trimLeadingSilence = false;
    private volatile float trimThreshold = 0.002f;

    // Directional emission cone state (ma_sound_set_cone / ma_sound_set_direction)
    private volatile boolean hasDirectionalCone = false;
    private volatile float dirX = 0.0f;
    private volatile float dirY = 0.0f;
    private volatile float dirZ = -1.0f;
    private volatile float coneInnerRad = (float) (Math.PI * 2.0);
    private volatile float coneOuterRad = (float) (Math.PI * 2.0);
    private volatile float coneOuterGain = 1.0f;
    private volatile float directionalAttenFactor = 1.0f;

    private Arena voiceArena;
    private MemorySegment soundSeg;
    private MemorySegment audioBufferSeg;
    private MemorySegment ltrimNodeSeg;
    private MemorySegment lpfNodeSeg;
    private MemorySegment splitterNodeSeg;
    private MiniaudioBinauralHrtf.HrtfVoiceChain hrtfChain;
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
    private float curFluidSend = 0.0f;
    private float targetFluidSend = 0.0f;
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

    public boolean isHrtfActive() {
        synchronized (voiceLock) {
            return hrtfChain != null;
        }
    }

    public CategoryBus getCategoryBus() {
        return categoryBus;
    }

    /**
     * Routes this voice's dry output cleanly through the specified native {@code ma_sound_group} category bus.
     */
    public void setCategoryBus(@Nullable CategoryBus bus) {
        CategoryBus target = (bus != null) ? bus : CategoryBus.MASTER;
        this.categoryBus = target;
        if (destroyed.get()) return;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (!hasSound || soundSeg == null) return;
                MemorySegment dryTarget = engine.getDryTargetForCategory(target);
                if (dryTarget == null || dryTarget.equals(MemorySegment.NULL)) return;
                if (hasDspChain && splitterNodeSeg != null) {
                    Miniaudio.ma_node_attach_output_bus(splitterNodeSeg, 0, dryTarget, 0);
                } else if (hasDspChain && lpfNodeSeg != null) {
                    Miniaudio.ma_node_attach_output_bus(lpfNodeSeg, 0, dryTarget, 0);
                } else if (ltrimNodeSeg != null) {
                    Miniaudio.ma_node_attach_output_bus(ltrimNodeSeg, 0, dryTarget, 0);
                } else {
                    Miniaudio.ma_node_attach_output_bus(soundSeg, 0, dryTarget, 0);
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    /**
     * Enables native {@code ma_ltrim_node} leading-silence trimming before the voice buffer is attached.
     */
    public void setTrimLeadingSilence(boolean enabled, float threshold) {
        this.trimLeadingSilence = enabled;
        this.trimThreshold = clamp(threshold, 0.0f, 0.25f);
    }

    /**
     * Specializes acoustic DSP behavior for atmospheric weather beds (suppressing comb-filter delay echoes
     * and Doppler pitch wobble on continuous rain while keeping shelter LPF occlusion &amp; thunder sub-bass).
     */
    public void setAcousticProfile(@Nullable AcousticProfile profile) {
        AcousticProfile next = (profile != null) ? profile : AcousticProfile.NORMAL;
        this.acousticProfile = next;
        boolean locked = engine.acquireNativeReadLock();
        try {
            synchronized (voiceLock) {
                if (locked && hasSound && soundSeg != null) {
                    applySpatialSettingsLocked(JZAudioConfig.getInstance());
                    evaluateTargets(JZAudioConfig.getInstance(), true);
                }
            }
        } finally {
            if (locked) {
                engine.releaseNativeReadLock();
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
            Miniaudio.ma_sound_set_min_distance(soundSeg, (acousticProfile == AcousticProfile.WEATHER_THUNDER) ? 24.0f : 1.0f);
            float effectiveMaxDist = (acousticProfile == AcousticProfile.WEATHER_THUNDER)
                    ? Math.max(maxDistance, 420.0f)
                    : Math.max(1.5f, maxDistance);
            Miniaudio.ma_sound_set_max_distance(soundSeg, effectiveMaxDist);
            Miniaudio.ma_sound_set_rolloff(soundSeg, (acousticProfile == AcousticProfile.WEATHER_THUNDER)
                    ? Math.min(cfg.maRolloff, 0.72f)
                    : cfg.maRolloff);
            float effDoppler = (acousticProfile == AcousticProfile.WEATHER_CONTINUOUS) ? 0.0f : cfg.maDopplerFactor;
            Miniaudio.ma_sound_set_doppler_factor(soundSeg, effDoppler);
        }
    }

    public void setBypassAcousticDsp(boolean bypass) {
        this.bypassAcousticDsp = bypass;
        boolean locked = engine.acquireNativeReadLock();
        try {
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
                    curFluidSend = 0.0f;
                    targetFluidSend = 0.0f;
                }
                if (locked && hasSound && soundSeg != null) {
                    evaluateTargets(JZAudioConfig.getInstance(), true);
                    if (bypass && hasDspChain && lpfNodeSeg != null) {
                        applyCurrentDspOutputsLocked();
                        if (hrtfChain != null) {
                            hrtfChain.resetBypass();
                        }
                    }
                }
            }
        } finally {
            if (locked) {
                engine.releaseNativeReadLock();
            }
        }
    }

    /**
     * Configures a 3D directional emission cone ({@code ma_sound_set_direction} + {@code ma_sound_set_cone})
     * for entities, players, mobs, or directional blocks.
     */
    public void setDirectionalCone(
            float dx, float dy, float dz,
            float innerAngleDegrees, float outerAngleDegrees, float outerGain) {
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-5f) return;
        this.dirX = dx / len;
        this.dirY = dy / len;
        this.dirZ = dz / len;
        this.coneInnerRad = (float) Math.toRadians(clamp(innerAngleDegrees, 5.0f, 360.0f));
        this.coneOuterRad = (float) Math.toRadians(clamp(outerAngleDegrees, innerAngleDegrees, 360.0f));
        this.coneOuterGain = clamp(outerGain, 0.0f, 1.0f);
        this.hasDirectionalCone = true;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    applyConeSettingsLocked(JZAudioConfig.getInstance());
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public void setDirectionalAttenuationFactor(float factor) {
        this.directionalAttenFactor = clamp(factor, 0.0f, 1.0f);
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_set_directional_attenuation_factor(soundSeg, this.directionalAttenFactor);
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    /**
     * Smooth native Miniaudio volume ramp ({@code ma_sound_set_fade_in_milliseconds}).
     */
    public void fadeVolume(float fromVolume, float toVolume, long durationMs) {
        if (destroyed.get()) return;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_set_fade_in_milliseconds(
                            soundSeg,
                            clamp(fromVolume, 0.0f, 4.0f),
                            clamp(toVolume, 0.0f, 4.0f),
                            Math.max(0L, durationMs)
                    );
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    /**
     * Schedules a click-free fade-out and automatic stop via {@code ma_sound_set_stop_time_with_fade_in_milliseconds}.
     */
    public void fadeOutAndStop(long fadeLengthMs) {
        if (destroyed.get()) return;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    long fade = Math.max(1L, fadeLengthMs);
                    long nowMs = Miniaudio.ma_engine_get_time_in_milliseconds(engine.getEnginePtr());
                    Miniaudio.ma_sound_set_stop_time_with_fade_in_milliseconds(soundSeg, nowMs + fade, fade);
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public int getState() {
        if (destroyed.get()) {
            return STATE_STOPPED;
        }
        boolean locked = engine.acquireNativeReadLock();
        try {
            synchronized (voiceLock) {
                if (locked && state == STATE_PLAYING && hasSound && soundSeg != null) {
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
        } finally {
            if (locked) {
                engine.releaseNativeReadLock();
            }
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
        boolean locked = engine.acquireNativeReadLock();
        try {
            synchronized (voiceLock) {
                if (destroyed.get()) return;
                state = STATE_PLAYING;
                if (locked && hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_start(soundSeg);
                }
            }
        } finally {
            if (locked) {
                engine.releaseNativeReadLock();
            }
        }
    }

    public void pause() {
        if (destroyed.get()) return;
        boolean locked = engine.acquireNativeReadLock();
        try {
            synchronized (voiceLock) {
                if (state == STATE_PLAYING) {
                    state = STATE_PAUSED;
                    if (locked && hasSound && soundSeg != null) {
                        Miniaudio.ma_sound_stop(soundSeg);
                    }
                }
            }
        } finally {
            if (locked) {
                engine.releaseNativeReadLock();
            }
        }
    }

    public void unpause() {
        if (destroyed.get()) return;
        boolean locked = engine.acquireNativeReadLock();
        try {
            synchronized (voiceLock) {
                if (state == STATE_PAUSED) {
                    state = STATE_PLAYING;
                    if (locked && hasSound && soundSeg != null) {
                        Miniaudio.ma_sound_start(soundSeg);
                    }
                }
            }
        } finally {
            if (locked) {
                engine.releaseNativeReadLock();
            }
        }
    }

    public void stop() {
        boolean locked = engine.acquireNativeReadLock();
        try {
            synchronized (voiceLock) {
                state = STATE_STOPPED;
                if (locked && hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_stop(soundSeg);
                }
            }
        } finally {
            if (locked) {
                engine.releaseNativeReadLock();
            }
        }
    }

    public void setVolume(float vol) {
        float clamped = Float.isNaN(vol) ? 1.0f : Math.max(0.0f, Math.min(12.0f, vol));
        this.volume = clamped;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_set_volume(soundSeg, clamped);
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public void applyAcousticOverride(float gainMultiplier, float maxDistOverride, float rolloffOverride) {
        if (gainMultiplier > 0.0f && Math.abs(gainMultiplier - 1.0f) > 0.001f) {
            setVolume(this.volume * gainMultiplier);
        }
        if (maxDistOverride > 0.0f) {
            linearAttenuation(maxDistOverride);
        }
        if (rolloffOverride > 0.0f) {
            if (!engine.acquireNativeReadLock()) return;
            try {
                synchronized (voiceLock) {
                    if (hasSound && soundSeg != null) {
                        Miniaudio.ma_sound_set_rolloff(soundSeg, rolloffOverride);
                    }
                }
            } finally {
                engine.releaseNativeReadLock();
            }
        }
    }

    public void setPitch(float pitchVal) {
        float clamped = Float.isNaN(pitchVal) ? 1.0f : Math.max(0.10f, Math.min(4.0f, pitchVal));
        this.pitch = clamped;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_set_pitch(soundSeg, clamped);
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public void setLooping(boolean looping) {
        this.looping = looping;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_set_looping(soundSeg, looping ? 1 : 0);
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public void setRelative(boolean rel) {
        this.relative = rel;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    applySpatialSettingsLocked(JZAudioConfig.getInstance());
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public void disableAttenuation() {
        this.attenuationEnabled = false;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    applySpatialSettingsLocked(JZAudioConfig.getInstance());
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public void linearAttenuation(float maxDist) {
        this.attenuationEnabled = true;
        this.maxDistance = Float.isNaN(maxDist) ? 16.0f : Math.max(1.0f, maxDist);
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    applySpatialSettingsLocked(JZAudioConfig.getInstance());
                }
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public void setPosition(float x, float y, float z) {
        this.posX = x;
        this.posY = y;
        this.posZ = z;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (hasSound && soundSeg != null) {
                    Miniaudio.ma_sound_set_position(soundSeg, x, y, z);
                }
            }
        } finally {
            engine.releaseNativeReadLock();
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
     * {@code ma_audio_buffer} cursor and full Miniaudio DSP + optional Binaural HRTF chain.
     */
    public void attachStaticBuffer(MiniaudioSoundBuffer buffer) {
        if (destroyed.get() || buffer == null || buffer.isDisposed()) return;
        if (!buffer.retain()) return;

        if (!engine.acquireNativeReadLock()) {
            buffer.release();
            return;
        }
        try {
            synchronized (voiceLock) {
                if (destroyed.get() || !engine.isEngineReady()) {
                    buffer.release();
                    return;
                }
                cleanupNativeUnderEngineLock(true);
                this.retainedStaticBuffer = buffer;

                Arena a = TbbArena.ofShared();
                this.voiceArena = a;

                MemorySegment ab = a.allocate(ma_audio_buffer.layout());
                MemorySegment abCfg = Miniaudio.ma_audio_buffer_config_init(
                        a, buffer.getMaFormat(), buffer.getChannels(),
                        buffer.getFrameCount(), buffer.getPcmSegment(), MemorySegment.NULL);
                ma_audio_buffer_config.sampleRate(abCfg, buffer.getSampleRate());
                int abRc = Miniaudio.ma_audio_buffer_init(abCfg, ab);
                if (abRc != Miniaudio.MA_SUCCESS()) {
                    LOGGER.warn("[MiniaudioVoice] ma_audio_buffer_init failed: {}", abRc);
                    cleanupNativeUnderEngineLock(true);
                    return;
                }
                this.audioBufferSeg = ab;
                this.hasAudioBuffer = true;

                initSoundAndDspLocked(a, ab);
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    /**
     * Attaches a streaming {@link MiniaudioStreamRing} ({@code ma_pcm_rb}) to this voice.
     */
    public void attachStreamRing(MiniaudioStreamRing ring) {
        if (destroyed.get() || ring == null) return;
        if (!engine.acquireNativeReadLock()) {
            ring.close();
            return;
        }
        try {
            synchronized (voiceLock) {
                if (destroyed.get() || !engine.isEngineReady()) {
                    ring.close();
                    return;
                }
                cleanupNativeUnderEngineLock(true);
                this.streamRing = ring;

                Arena a = TbbArena.ofShared();
                this.voiceArena = a;
                initSoundAndDspLocked(a, ring.getDataSourceSegment());
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    private void initSoundAndDspLocked(Arena a, MemorySegment dataSourceSeg) {
        MemorySegment pEngine = engine.getEnginePtr();
        MemorySegment nodeGraph = engine.getNodeGraphPtr();
        MiniaudioAcousticBusRack busRack = engine.getBusRack();
        int outCh = engine.getChannels();
        int outSr = engine.getSampleRate();
        JZAudioConfig cfg = JZAudioConfig.getInstance();

        boolean useDsp = !bypassAcousticDsp && !relative && attenuationEnabled
                && !nodeGraph.equals(MemorySegment.NULL);

        evaluateTargets(cfg, true);
        curLpfCutoffHz = targetLpfCutoffHz;
        curDirectGain = targetDirectGain;
        curEarlySend = targetEarlySend;
        curReverbSend = targetReverbSend;
        curFluidSend = targetFluidSend;

        MemorySegment dryTarget = engine.getDryTargetForCategory(categoryBus);
        MemorySegment attachTarget = dryTarget;
        if (useDsp) {
            try (Arena tmp = TbbArena.ofConfined()) {
                double safeCutoff = Math.max(80.0, Math.min(curLpfCutoffHz, outSr * 0.45));
                MemorySegment lpfCfg = Miniaudio.ma_lpf_node_config_init(tmp, outCh, outSr, safeCutoff, 2);
                MemorySegment lpf = a.allocate(ma_lpf_node.layout());
                int lpfRc = Miniaudio.ma_lpf_node_init(nodeGraph, lpfCfg, MemorySegment.NULL, lpf);

                if (busRack != null) {
                    MemorySegment splCfg = Miniaudio.ma_splitter_node_config_init(tmp, outCh);
                    ma_splitter_node_config.outputBusCount(splCfg, 4);
                    MemorySegment spl = a.allocate(ma_splitter_node.layout());
                    int splRc = Miniaudio.ma_splitter_node_init(nodeGraph, splCfg, MemorySegment.NULL, spl);

                    if (lpfRc == Miniaudio.MA_SUCCESS() && splRc == Miniaudio.MA_SUCCESS()) {
                        // Optional Stereo Binaural HRTF subgraph (Brown-Duda + Pinna Notch + Woodworth ITD)
                        MemorySegment lpfDownstream = spl;
                        if (outCh == 2 && cfg.maHrtfEnabled && cfg.maSpatializationEnabled) {
                            try {
                                MiniaudioBinauralHrtf.HrtfVoiceChain hrtf =
                                        new MiniaudioBinauralHrtf.HrtfVoiceChain(nodeGraph, spl, outSr);
                                hrtf.updateFromPose(
                                        engine.getListenerPosX(), engine.getListenerPosY(), engine.getListenerPosZ(),
                                        engine.getListenerDirX(), engine.getListenerDirY(), engine.getListenerDirZ(),
                                        engine.getListenerUpX(), engine.getListenerUpY(), engine.getListenerUpZ(),
                                        posX, posY, posZ, true);
                                this.hrtfChain = hrtf;
                                lpfDownstream = hrtf.getInputNode();
                            } catch (Throwable t) {
                                LOGGER.debug("[MiniaudioVoice] Binaural HRTF chain init skipped: {}", t.getMessage());
                            }
                        }

                        Miniaudio.ma_node_attach_output_bus(lpf, 0, lpfDownstream, 0);
                        Miniaudio.ma_node_attach_output_bus(spl, 0, dryTarget, 0);
                        Miniaudio.ma_node_attach_output_bus(spl, 1, busRack.getEarlyInputNode(), 0);
                        Miniaudio.ma_node_attach_output_bus(spl, 2, busRack.getReverbInputNode(), 0);
                        Miniaudio.ma_node_attach_output_bus(spl, 3, busRack.getFluidResonanceInputNode(), 0);

                        Miniaudio.ma_node_set_output_bus_volume(spl, 0, curDirectGain);
                        Miniaudio.ma_node_set_output_bus_volume(spl, 1, curEarlySend);
                        Miniaudio.ma_node_set_output_bus_volume(spl, 2, curReverbSend);
                        Miniaudio.ma_node_set_output_bus_volume(spl, 3, curFluidSend);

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

        // Optional leading-silence trimmer node (ma_ltrim_node) prepended directly downstream of ma_sound
        if (trimLeadingSilence && !nodeGraph.equals(MemorySegment.NULL)) {
            MemorySegment ltrim = MiniaudioResourceManager.createLeadingSilenceTrimmer(
                    a, nodeGraph, outCh, trimThreshold);
            if (ltrim != null) {
                if (Miniaudio.ma_node_attach_output_bus(ltrim, 0, attachTarget, 0) == Miniaudio.MA_SUCCESS()) {
                    this.ltrimNodeSeg = ltrim;
                    attachTarget = ltrim;
                } else {
                    Miniaudio.ma_ltrim_node_uninit(ltrim, MemorySegment.NULL);
                }
            }
        }

        try (Arena tmp = TbbArena.ofConfined()) {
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
                cleanupNativeUnderEngineLock(true);
                return;
            }
            this.soundSeg = snd;
            this.hasSound = true;

            Miniaudio.ma_sound_set_volume(snd, volume);
            Miniaudio.ma_sound_set_pitch(snd, pitch);
            Miniaudio.ma_sound_set_looping(snd, looping ? 1 : 0);
            Miniaudio.ma_sound_set_position(snd, posX, posY, posZ);
            Miniaudio.ma_sound_set_pan_mode(snd, Miniaudio.ma_pan_mode_balance());
            Miniaudio.ma_sound_set_min_gain(snd, 0.0f);
            Miniaudio.ma_sound_set_max_gain(snd, 1.0f);
            this.prevPosX = posX;
            this.prevPosY = posY;
            this.prevPosZ = posZ;
            this.hasPrevPos = true;

            applySpatialSettingsLocked(cfg);
            applyConeSettingsLocked(cfg);

            if (state == STATE_PLAYING) {
                Miniaudio.ma_sound_start(snd);
            }
        }
    }

    private void applyConeSettingsLocked(JZAudioConfig cfg) {
        if (!hasSound || soundSeg == null) return;
        if (!relative && cfg.maSpatializationEnabled && cfg.maSoundConesEnabled && hasDirectionalCone) {
            Miniaudio.ma_sound_set_direction(soundSeg, dirX, dirY, dirZ);
            Miniaudio.ma_sound_set_cone(soundSeg, coneInnerRad, coneOuterRad, coneOuterGain);
            Miniaudio.ma_sound_set_directional_attenuation_factor(soundSeg, directionalAttenFactor);
        } else {
            float twoPi = (float) (Math.PI * 2.0);
            Miniaudio.ma_sound_set_cone(soundSeg, twoPi, twoPi, 1.0f);
            // Keep directionalAttenuationFactor = 1.0 so multichannel 5.1/7.1 VBAP panning stays 100% active!
            Miniaudio.ma_sound_set_directional_attenuation_factor(soundSeg, 1.0f);
        }
    }

    private void evaluateTargets(JZAudioConfig cfg, boolean forceArtTrace) {
        float openAirCeilHz = cfg.maHfsEnabled
                ? Math.min(40000.0f, Math.max(20000.0f, engine.getSampleRate() * 0.45f))
                : 12000.0f;
        if (bypassAcousticDsp || relative || !attenuationEnabled) {
            targetLpfCutoffHz = openAirCeilHz;
            targetDirectGain = 1.0f;
            targetEarlySend = 0.0f;
            targetReverbSend = 0.0f;
            targetFluidSend = 0.0f;
            return;
        }

        if (cfg.embreeArtEnabled && EmbreeAcousticEngine.getInstance().isAvailable()) {
            EmbreeAcousticEngine art = EmbreeAcousticEngine.getInstance();
            EnvironmentMetrics env = art.getCurrentMetrics();
            OcclusionMetrics occ = art.solveSourceOcclusion(posX, posY, posZ);

            // Preserve full 96 kHz ultrasonic brilliance when open-air path is completely clear & HFS is enabled
            float rawCutoff = occ.lowPassCutoffHz();
            if (cfg.maHfsEnabled && occ.occlusionFraction() <= 0.01f && rawCutoff >= 19500.0f) {
                rawCutoff = openAirCeilHz;
            }

            if (acousticProfile == AcousticProfile.WEATHER_CONTINUOUS) {
                // Continuous Rain / Snow Wind / Sandstorm:
                //   - ZERO early-delay comb taps (eliminates artificial tube/bathroom echo!)
                //   - ZERO open-air reverb (pure direct atmospheric texture outdoors)
                //   - Smooth Embree canopy/roof LPF muffling + soft portal room bloom when sheltered indoors
                float diffBoost = occ.diffractionFactor();
                targetDirectGain = cfg.artOcclusionEnabled
                        ? clamp(occ.directGain() * 0.72f + 0.28f + diffBoost * 0.12f, 0.26f, 1.0f)
                        : 1.0f;
                targetLpfCutoffHz = (cfg.artOcclusionEnabled || cfg.artAirAndFluidDamping)
                        ? clamp(rawCutoff, 380.0f, openAirCeilHz) : openAirCeilHz;
                targetEarlySend = 0.0f;
                boolean sheltered = env.enclosureFactor() >= 0.30f || occ.occlusionFraction() >= 0.18f;
                targetReverbSend = (cfg.artReverbEnabled && sheltered)
                        ? clamp(env.reverbWet() * cfg.artReverbWetScale * 0.26f, 0.0f, 0.18f)
                        : 0.0f;
            } else if (acousticProfile == AcousticProfile.WEATHER_THUNDER) {
                // Distant & Overhead Thunder:
                //   - Distance-based atmospheric dispersion LPF: <22m razor-sharp crack (20-40 kHz),
                //     2-4s distant bolts (680-1350m) roll down into 320-550 Hz deep sub-bass rumble!
                //   - Studio 96 kHz thunder already carries natural sky tail: suppress open-air artificial reverb/slap-back.
                //   - Seismic low-frequency floor preserves sub-bass rumble indoors even behind stone walls/roofs.
                float ldx = posX - engine.getListenerPosX();
                float ldy = posY - engine.getListenerPosY();
                float ldz = posZ - engine.getListenerPosZ();
                float dist = (float) Math.sqrt(ldx * ldx + ldy * ldy + ldz * ldz);
                float thunderAirCutoff = (dist <= 22.0f)
                        ? openAirCeilHz
                        : clamp(320.0f + (openAirCeilHz - 320.0f) * (float) Math.exp(-0.0052 * (dist - 22.0f)),
                        320.0f, openAirCeilHz);
                float diffBoost = occ.diffractionFactor();
                targetDirectGain = cfg.artOcclusionEnabled
                        ? clamp(Math.max(0.28f, occ.directGain() + diffBoost * 0.10f), 0.28f, 1.0f)
                        : 1.0f;
                targetLpfCutoffHz = (cfg.artOcclusionEnabled || cfg.artAirAndFluidDamping)
                        ? Math.min(thunderAirCutoff, clamp(rawCutoff, 320.0f, openAirCeilHz))
                        : thunderAirCutoff;
                float canyonScale = (env.enclosureFactor() > 0.28f && env.meanFreePathBlocks() > 20.0f)
                        ? 0.45f
                        : (env.enclosureFactor() > 0.45f ? 0.30f : 0.08f);
                targetEarlySend = cfg.artEarlyReflectionsEnabled
                        ? clamp(env.earlyReflectionWet() * cfg.artEarlyReflectionScale * canyonScale, 0.0f, 0.22f)
                        : 0.0f;
                float thunderRevScale = (env.enclosureFactor() >= 0.32f) ? 0.35f : 0.10f;
                targetReverbSend = cfg.artReverbEnabled
                        ? clamp(env.reverbWet() * cfg.artReverbWetScale * thunderRevScale, 0.0f, 0.24f)
                        : 0.0f;
            } else {
                // Standard World Point Source: 7-ray hexagonal Fresnel occlusion & diffraction + room ART
                float diffBoost = occ.diffractionFactor();
                targetDirectGain = cfg.artOcclusionEnabled
                        ? clamp(occ.directGain() + diffBoost * 0.08f, 0.08f, 1.0f)
                        : 1.0f;
                targetLpfCutoffHz = (cfg.artOcclusionEnabled || cfg.artAirAndFluidDamping)
                        ? rawCutoff : openAirCeilHz;
                targetEarlySend = cfg.artEarlyReflectionsEnabled
                        ? clamp((env.earlyReflectionWet() + diffBoost * 0.06f) * cfg.artEarlyReflectionScale
                        * (1.0f - occ.occlusionFraction() * 0.35f), 0.0f, 0.70f)
                        : 0.0f;
                targetReverbSend = cfg.artReverbEnabled
                        ? clamp(env.reverbWet() * cfg.artReverbWetScale * (1.0f - occ.occlusionFraction() * 0.25f), 0.0f, 0.85f)
                        : 0.0f;
            }
            targetFluidSend = (cfg.artAirAndFluidDamping && (env.listenerUnderwater() || env.listenerUnderLava()))
                    ? (env.listenerUnderLava() ? 0.55f : 0.42f)
                    : 0.0f;
        } else if (cfg.maBuiltInDspEnabled) {
            targetDirectGain = 1.0f;
            targetLpfCutoffHz = Math.min(cfg.maManualLpfCutoffHz, openAirCeilHz);
            targetEarlySend = (acousticProfile == AcousticProfile.WEATHER_CONTINUOUS) ? 0.0f : cfg.maManualDelayWet;
            targetReverbSend = (acousticProfile != AcousticProfile.NORMAL) ? cfg.maManualReverbWet * 0.25f : cfg.maManualReverbWet;
            targetFluidSend = 0.0f;
        } else {
            targetDirectGain = 1.0f;
            targetLpfCutoffHz = openAirCeilHz;
            targetEarlySend = 0.0f;
            targetReverbSend = 0.0f;
            targetFluidSend = 0.0f;
        }
    }

    /**
     * Evaluates live Miniaudio spatial, HRTF, cone, velocity Doppler &amp; Embree CPU ART occlusion smoothly.
     */
    public void tickUpdate(JZAudioConfig cfg, float dtSeconds) {
        if (destroyed.get()) return;
        if (!engine.acquireNativeReadLock()) return;
        try {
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

                if (hrtfChain != null) {
                    if (cfg.maHrtfEnabled && !bypassAcousticDsp && !relative && cfg.maSpatializationEnabled) {
                        hrtfChain.updateFromPose(
                                engine.getListenerPosX(), engine.getListenerPosY(), engine.getListenerPosZ(),
                                engine.getListenerDirX(), engine.getListenerDirY(), engine.getListenerDirZ(),
                                engine.getListenerUpX(), engine.getListenerUpY(), engine.getListenerUpZ(),
                                posX, posY, posZ, false);
                    } else {
                        hrtfChain.resetBypass();
                    }
                }

                long now = System.nanoTime();
                boolean traceNow = (now - lastOcclusionTraceNs) >= 50_000_000L; // 20 Hz per-voice occlusion probe
                if (traceNow) {
                    lastOcclusionTraceNs = now;
                    evaluateTargets(cfg, false);
                }

                float alpha = Math.min(1.0f, Math.max(0.10f, dtSeconds * 12.0f));
                curLpfCutoffHz += (targetLpfCutoffHz - curLpfCutoffHz) * alpha;
                curDirectGain += (targetDirectGain - curDirectGain) * alpha;
                curEarlySend += (targetEarlySend - curEarlySend) * alpha;
                curReverbSend += (targetReverbSend - curReverbSend) * alpha;
                curFluidSend += (targetFluidSend - curFluidSend) * alpha;

                applyCurrentDspOutputsLocked();
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    private void applyCurrentDspOutputsLocked() {
        if (splitterNodeSeg != null) {
            Miniaudio.ma_node_set_output_bus_volume(splitterNodeSeg, 0, curDirectGain);
            Miniaudio.ma_node_set_output_bus_volume(splitterNodeSeg, 1, curEarlySend);
            Miniaudio.ma_node_set_output_bus_volume(splitterNodeSeg, 2, curReverbSend);
            Miniaudio.ma_node_set_output_bus_volume(splitterNodeSeg, 3, curFluidSend);
        } else if (lpfNodeSeg != null) {
            Miniaudio.ma_node_set_output_bus_volume(lpfNodeSeg, 0, curDirectGain);
        }

        if (lpfNodeSeg != null && Math.abs(curLpfCutoffHz - appliedLpfCutoffHz) / Math.max(200.0f, appliedLpfCutoffHz) > 0.05f) {
            try (Arena tmp = TbbArena.ofConfined()) {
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
        if (destroyed.get()) return;
        if (!engine.acquireNativeReadLock()) return;
        try {
            synchronized (voiceLock) {
                if (!hasSound || soundSeg == null) return;
                applySpatialSettingsLocked(cfg);
                applyConeSettingsLocked(cfg);

                // Hot-enable Stereo Binaural HRTF mid-playback if toggled false -> true
                if (hrtfChain == null && engine.getChannels() == 2 && cfg.maHrtfEnabled
                        && cfg.maSpatializationEnabled && !bypassAcousticDsp && !relative
                        && hasDspChain && lpfNodeSeg != null && splitterNodeSeg != null) {
                    try {
                        MiniaudioBinauralHrtf.HrtfVoiceChain hrtf =
                                new MiniaudioBinauralHrtf.HrtfVoiceChain(engine.getNodeGraphPtr(), splitterNodeSeg, engine.getSampleRate());
                        hrtf.updateFromPose(
                                engine.getListenerPosX(), engine.getListenerPosY(), engine.getListenerPosZ(),
                                engine.getListenerDirX(), engine.getListenerDirY(), engine.getListenerDirZ(),
                                engine.getListenerUpX(), engine.getListenerUpY(), engine.getListenerUpZ(),
                                posX, posY, posZ, true);
                        Miniaudio.ma_node_attach_output_bus(lpfNodeSeg, 0, hrtf.getInputNode(), 0);
                        this.hrtfChain = hrtf;
                    } catch (Throwable t) {
                        LOGGER.debug("[MiniaudioVoice] Live HRTF hot-attach skipped: {}", t.getMessage());
                    }
                } else if (hrtfChain != null && (!cfg.maHrtfEnabled || !cfg.maSpatializationEnabled || bypassAcousticDsp || relative)) {
                    hrtfChain.resetBypass();
                }

                evaluateTargets(cfg, true);
            }
        } finally {
            engine.releaseNativeReadLock();
        }
    }

    public enum AcousticProfile {
        NORMAL,
        WEATHER_CONTINUOUS,
        WEATHER_THUNDER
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

    public float getCurFluidSend() {
        return curFluidSend;
    }

    public void destroy() {
        if (!destroyed.compareAndSet(false, true)) return;
        boolean lockedEngine = engine.acquireNativeReadLock();
        try {
            synchronized (voiceLock) {
                state = STATE_STOPPED;
                cleanupNativeUnderEngineLock(lockedEngine);
            }
        } finally {
            if (lockedEngine) {
                engine.releaseNativeReadLock();
            }
        }
    }

    /**
     * Package-private teardown invoked strictly from {@code MiniaudioAudioEngine.shutdownLocked()}
     * while holding {@code nativeLock.writeLock()}, preserving strict {@code nativeLock -> voiceLock} order.
     */
    void destroyUnderEngineWriteLock() {
        if (!destroyed.compareAndSet(false, true)) return;
        synchronized (voiceLock) {
            state = STATE_STOPPED;
            cleanupNativeUnderEngineLock(true);
        }
    }

    private void cleanupNativeUnderEngineLock(boolean engineAliveAndLocked) {
        if (engineAliveAndLocked) {
            if (hasSound && soundSeg != null) {
                try {
                    Miniaudio.ma_sound_stop(soundSeg);
                    Miniaudio.ma_sound_uninit(soundSeg);
                } catch (Throwable ignored) {
                }
            }
            if (ltrimNodeSeg != null) {
                try {
                    Miniaudio.ma_node_detach_all_output_buses(ltrimNodeSeg);
                    Miniaudio.ma_ltrim_node_uninit(ltrimNodeSeg, MemorySegment.NULL);
                } catch (Throwable ignored) {
                }
            }
            if (hrtfChain != null) {
                try {
                    hrtfChain.close();
                } catch (Throwable ignored) {
                }
                hrtfChain = null;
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
        } else if (hrtfChain != null) {
            hrtfChain = null;
        }

        hasSound = false;
        hasDspChain = false;
        hasAudioBuffer = false;
        soundSeg = null;
        ltrimNodeSeg = null;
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
