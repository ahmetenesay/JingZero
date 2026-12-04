package net.chiretallyn.jing_zero.audio;

import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Persistent Live Configuration for JingZero 100% Miniaudio Engine + Embree 4 CPU Acoustic Ray Tracing
 * + Intel oneMKL DFTI/VML Acoustic Acceleration.
 * <p>
 * Peak ART ceiling limits:
 * <ul>
 *   <li>Ray Distance ({@code artMaxRange}): {@code 16 .. 10000} blocks</li>
 *   <li>Reflection Bounces ({@code artMaxBounces}): {@code 1 .. 16} bounces</li>
 *   <li>Primary / Fresnel Ray Count ({@code artRayCount}): {@code 1 .. 7} rays</li>
 * </ul>
 */
public final class JZAudioConfig {

    public static final float MIN_ART_RANGE = 16.0f;
    public static final float MAX_ART_RANGE = 10000.0f;
    public static final int MIN_ART_BOUNCES = 1;
    public static final int MAX_ART_BOUNCES = 16;
    public static final int MIN_ART_RAYS = 1;
    public static final int MAX_ART_RAYS = 7;

    private static final Logger LOGGER = LogManager.getLogger("JingZero-AudioConfig");
    private static final Path CONFIG_PATH = Path.of("config", "jing_zero_audio.properties");
    private static final JZAudioConfig INSTANCE = new JZAudioConfig();

    // -------------------------------------------------------------------------
    // Category 0: Output Device, Multichannel Topology & Low-Latency Profile (Zero OpenAL)
    // -------------------------------------------------------------------------
    public String deviceName = "";            // "" = System Default WASAPI/Playback device
    public int speakerLayout = 0;             // 0=Auto(Device Native), 1=Stereo(2.0), 2=Quad(4.0), 3=Surround 5.1 (Z906), 4=Surround 7.1
    public int sampleRateIndex = 0;           // 0=Auto, 1=44100 Hz, 2=48000 Hz, 3=96000 Hz
    public int monoExpansionMode = 1;         // 0=Duplicate, 1=Average (Default), 2=StereoOnly
    public int maLatencyProfile = 1;          // 0=Auto(OS), 1=Balanced(512f), 2=LowLatency(256f), 3=UltraLow(128f)
    public boolean maWasapiExclusive = false; // WASAPI Exclusive Mode (auto-fallback to shared if busy)
    public boolean maResourceManagerAsync = true; // Native Miniaudio ma_resource_manager background job threads

    // -------------------------------------------------------------------------
    // Category 1: Miniaudio Full Native Spatialization, HRTF, Cones & DSP Rack
    // Works 100% independently of Embree CPU ART.
    // -------------------------------------------------------------------------
    public boolean maSpatializationEnabled = true; // Native Miniaudio multichannel VBAP speaker panning
    public boolean maHrtfEnabled = false;          // Binaural HRTF (Woodworth ITD + Brown-Duda Head-Shadow + Pinna Notch, Stereo 2.0)
    public boolean maSoundConesEnabled = true;     // Directional sound cones (ma_sound_set_cone) + listener cone
    public float maListenerConeOuterGain = 0.68f;  // 0.25 .. 1.00 rear-head attenuation
    public int maAttenuationModel = 2;             // 0=None, 1=Inverse, 2=Linear (MC default), 3=Exponential
    public float maRolloff = 1.0f;                 // 0.25 .. 2.50
    public float maDopplerFactor = 0.35f;          // 0.00 .. 2.00
    public boolean maMaterialEqEnabled = true;     // Native 3-band EQ (loshelf/peak/hishelf) + HPF + Fluid BPF + Notch
    public float maEqLowGainDb = 0.0f;             // -12.0 .. +12.0 dB master bass offset
    public float maEqMidGainDb = 0.0f;             // -12.0 .. +12.0 dB master mid offset
    public float maEqHighGainDb = 0.0f;            // -12.0 .. +12.0 dB master treble offset
    public boolean maLfsEnabled = true;            // LFS: Play extreme low-frequency sub-bass (< 65 Hz & LFE)
    public boolean maHfsEnabled = true;            // HFS: Play extreme high-frequency air/brilliance (> 11.5 kHz)
    public boolean maMasterLimiterEnabled = true;  // Zero-clipping true-peak soft-knee master limiter + dBFS meter
    public boolean maBuiltInDspEnabled = false;    // Static/Manual Miniaudio DSP when Embree ART is OFF
    public float maManualLpfCutoffHz = 20000.0f;   // 400 .. 20000 Hz (Active when ART OFF + Built-in DSP ON)
    public float maManualHpfCutoffHz = 20.0f;      // 20 .. 800 Hz (Active when ART OFF + Built-in DSP ON)
    public float maManualDelayWet = 0.0f;          // 0.00 .. 0.60
    public float maManualDelayTimeMs = 28.0f;      // 16 .. 420 ms
    public float maManualReverbWet = 0.18f;        // 0.00 .. 0.80
    public float maManualReverbRoomSize = 0.45f;   // 0.05 .. 1.00
    public float maManualReverbDamping = 0.40f;    // 0.00 .. 1.00

    // -------------------------------------------------------------------------
    // Category 2: Embree 4 CPU Acoustic Ray Tracing (ART — Strictly CPU) + MKL DFTI/VML
    // Peak ceilings: Range = 10000 blocks, Bounces = 16, Rays = 7
    // -------------------------------------------------------------------------
    public boolean embreeArtEnabled = true;        // Master toggle for CPU Embree 4 ART
    public int artRayCount = MAX_ART_RAYS;         // 1 .. 7 rays (peak = 7, fits single 8-wide AVX2 packet)
    public int artRayQuality = 2;                  // Legacy compatibility mirror (0..2)
    public int artMaxBounces = 2;                  // 1 .. 16 bounces (peak = 16)
    public float artMaxRange = 40.0f;              // 16 .. 10000 blocks acoustic trace distance (peak = 10000)
    public int artMaterialMode = 0;                // 0=Minecraft SoundType + Fluid Classification, 1=Uniform Geometry Only
    public boolean artOcclusionEnabled = true;     // 7-ray hexagonal Fresnel occlusion + diffraction + ma_lpf_node cutoff
    public float artOcclusionStrength = 1.0f;      // 0.20 .. 2.00
    public boolean artEarlyReflectionsEnabled = true; // 5-tap ma_delay_node (16/38/75/180/420 ms) driven by ART
    public float artEarlyReflectionScale = 1.0f;   // 0.00 .. 1.50
    public boolean artReverbEnabled = true;        // Multichannel verblib rack driven by 3-band Eyring/Sabine RT60
    public float artReverbWetScale = 1.0f;         // 0.00 .. 1.50
    public boolean artAirAndFluidDamping = true;   // Underwater / Lava BPF resonance + ISO 9613-1 air HF absorption
    public boolean maMklConvolutionEnabled = true; // Intel oneMKL DFTI FFT RIR + VML batch attenuation acceleration

    private volatile boolean topologyDirty = false;

    private JZAudioConfig() {
        load();
    }

    public static JZAudioConfig getInstance() {
        return INSTANCE;
    }

    private static int clampInt(String val, int min, int max, int def) {
        if (val == null || val.isBlank()) return def;
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(val.trim())));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static float clampFloat(String val, float min, float max, float def) {
        if (val == null || val.isBlank()) return def;
        try {
            float parsed = Float.parseFloat(val.trim());
            if (Float.isNaN(parsed) || Float.isInfinite(parsed)) return def;
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean parseBool(String val, boolean def) {
        if (val == null || val.isBlank()) return def;
        return Boolean.parseBoolean(val.trim());
    }

    public int resolveTargetChannels() {
        return switch (speakerLayout) {
            case 1 -> 2;
            case 2 -> 4;
            case 3 -> 6; // 5.1 Surround (FL, FR, FC, LFE, BL, BR — e.g. Logitech Z906)
            case 4 -> 8; // 7.1 Surround
            default -> 0; // Device native
        };
    }

    public int resolveTargetSampleRate() {
        return switch (sampleRateIndex) {
            case 1 -> 44100;
            case 2 -> 48000;
            case 3 -> 96000;
            default -> 0;
        };
    }

    public int resolvePeriodSizeInFrames() {
        return switch (maLatencyProfile) {
            case 1 -> 512;
            case 2 -> 256;
            case 3 -> 128;
            default -> 0; // OS default
        };
    }

    /**
     * Resolves configured CPU ART ray budget clamped strictly to {@code [1 .. 7]}.
     */
    public int resolveRayCount() {
        return Math.max(MIN_ART_RAYS, Math.min(MAX_ART_RAYS, artRayCount));
    }

    public int resolveMaxBounces() {
        return Math.max(MIN_ART_BOUNCES, Math.min(MAX_ART_BOUNCES, artMaxBounces));
    }

    public float resolveMaxRange() {
        if (Float.isNaN(artMaxRange) || Float.isInfinite(artMaxRange)) return 40.0f;
        return Math.max(MIN_ART_RANGE, Math.min(MAX_ART_RANGE, artMaxRange));
    }

    public void markTopologyDirty() {
        this.topologyDirty = true;
    }

    public boolean consumeTopologyDirty() {
        boolean d = this.topologyDirty;
        this.topologyDirty = false;
        return d;
    }

    public synchronized void resetToDefaults() {
        deviceName = "";
        speakerLayout = 0;
        sampleRateIndex = 0;
        monoExpansionMode = 1;
        maLatencyProfile = 1;
        maWasapiExclusive = false;
        maResourceManagerAsync = true;

        maSpatializationEnabled = true;
        maHrtfEnabled = false;
        maSoundConesEnabled = true;
        maListenerConeOuterGain = 0.68f;
        maAttenuationModel = 2;
        maRolloff = 1.0f;
        maDopplerFactor = 0.35f;
        maMaterialEqEnabled = true;
        maEqLowGainDb = 0.0f;
        maEqMidGainDb = 0.0f;
        maEqHighGainDb = 0.0f;
        maLfsEnabled = true;
        maHfsEnabled = true;
        maMasterLimiterEnabled = true;
        maBuiltInDspEnabled = false;
        maManualLpfCutoffHz = 20000.0f;
        maManualHpfCutoffHz = 20.0f;
        maManualDelayWet = 0.0f;
        maManualDelayTimeMs = 28.0f;
        maManualReverbWet = 0.18f;
        maManualReverbRoomSize = 0.45f;
        maManualReverbDamping = 0.40f;

        embreeArtEnabled = true;
        artRayCount = MAX_ART_RAYS;
        artRayQuality = 2;
        artMaxBounces = 2;
        artMaxRange = 40.0f;
        artMaterialMode = 0;
        artOcclusionEnabled = true;
        artOcclusionStrength = 1.0f;
        artEarlyReflectionsEnabled = true;
        artEarlyReflectionScale = 1.0f;
        artReverbEnabled = true;
        artReverbWetScale = 1.0f;
        artAirAndFluidDamping = true;
        maMklConvolutionEnabled = true;
    }

    public synchronized void load() {
        resetToDefaults();
        if (!Files.isRegularFile(CONFIG_PATH)) {
            return;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(CONFIG_PATH)) {
            p.load(in);

            deviceName = net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager
                    .normalizeDeviceName(p.getProperty("deviceName", deviceName));
            speakerLayout = clampInt(p.getProperty("speakerLayout"), 0, 4, speakerLayout);
            sampleRateIndex = clampInt(p.getProperty("sampleRateIndex"), 0, 3, sampleRateIndex);
            monoExpansionMode = clampInt(p.getProperty("monoExpansionMode"), 0, 2, monoExpansionMode);
            maLatencyProfile = clampInt(p.getProperty("maLatencyProfile"), 0, 3, maLatencyProfile);
            maWasapiExclusive = parseBool(p.getProperty("maWasapiExclusive"), maWasapiExclusive);
            maResourceManagerAsync = parseBool(p.getProperty("maResourceManagerAsync"), maResourceManagerAsync);

            maSpatializationEnabled = parseBool(p.getProperty("maSpatializationEnabled"), maSpatializationEnabled);
            maHrtfEnabled = parseBool(p.getProperty("maHrtfEnabled"), maHrtfEnabled);
            maSoundConesEnabled = parseBool(p.getProperty("maSoundConesEnabled"), maSoundConesEnabled);
            maListenerConeOuterGain = clampFloat(p.getProperty("maListenerConeOuterGain"), 0.25f, 1.0f, maListenerConeOuterGain);
            maAttenuationModel = clampInt(p.getProperty("maAttenuationModel"), 0, 3, maAttenuationModel);
            maRolloff = clampFloat(p.getProperty("maRolloff"), 0.25f, 2.50f, maRolloff);
            maDopplerFactor = clampFloat(p.getProperty("maDopplerFactor"), 0.0f, 2.0f, maDopplerFactor);
            maMaterialEqEnabled = parseBool(p.getProperty("maMaterialEqEnabled"), maMaterialEqEnabled);
            maEqLowGainDb = clampFloat(p.getProperty("maEqLowGainDb"), -12.0f, 12.0f, maEqLowGainDb);
            maEqMidGainDb = clampFloat(p.getProperty("maEqMidGainDb"), -12.0f, 12.0f, maEqMidGainDb);
            maEqHighGainDb = clampFloat(p.getProperty("maEqHighGainDb"), -12.0f, 12.0f, maEqHighGainDb);
            maLfsEnabled = parseBool(p.getProperty("maLfsEnabled"), maLfsEnabled);
            maHfsEnabled = parseBool(p.getProperty("maHfsEnabled"), maHfsEnabled);
            maMasterLimiterEnabled = parseBool(p.getProperty("maMasterLimiterEnabled"), maMasterLimiterEnabled);
            maBuiltInDspEnabled = parseBool(p.getProperty("maBuiltInDspEnabled"), maBuiltInDspEnabled);
            maManualLpfCutoffHz = clampFloat(p.getProperty("maManualLpfCutoffHz"), 400.0f, 20000.0f, maManualLpfCutoffHz);
            maManualHpfCutoffHz = clampFloat(p.getProperty("maManualHpfCutoffHz"), 20.0f, 800.0f, maManualHpfCutoffHz);
            maManualDelayWet = clampFloat(p.getProperty("maManualDelayWet"), 0.0f, 0.60f, maManualDelayWet);
            maManualDelayTimeMs = clampFloat(p.getProperty("maManualDelayTimeMs"), 16.0f, 420.0f, maManualDelayTimeMs);
            maManualReverbWet = clampFloat(p.getProperty("maManualReverbWet"), 0.0f, 0.80f, maManualReverbWet);
            maManualReverbRoomSize = clampFloat(p.getProperty("maManualReverbRoomSize"), 0.05f, 1.0f, maManualReverbRoomSize);
            maManualReverbDamping = clampFloat(p.getProperty("maManualReverbDamping"), 0.0f, 1.0f, maManualReverbDamping);

            embreeArtEnabled = parseBool(p.getProperty("embreeArtEnabled"), embreeArtEnabled);
            artRayQuality = clampInt(p.getProperty("artRayQuality"), 0, 2, artRayQuality);
            if (p.containsKey("artRayCount")) {
                artRayCount = clampInt(p.getProperty("artRayCount"), MIN_ART_RAYS, MAX_ART_RAYS, artRayCount);
            } else if (p.containsKey("artRayQuality")) {
                artRayCount = switch (artRayQuality) {
                    case 0 -> 3;
                    case 1 -> 5;
                    default -> MAX_ART_RAYS;
                };
            }
            artMaxBounces = clampInt(p.getProperty("artMaxBounces"), MIN_ART_BOUNCES, MAX_ART_BOUNCES, artMaxBounces);
            artMaxRange = clampFloat(p.getProperty("artMaxRange"), MIN_ART_RANGE, MAX_ART_RANGE, artMaxRange);
            artMaterialMode = clampInt(p.getProperty("artMaterialMode"), 0, 1, artMaterialMode);
            artOcclusionEnabled = parseBool(p.getProperty("artOcclusionEnabled"), artOcclusionEnabled);
            artOcclusionStrength = clampFloat(p.getProperty("artOcclusionStrength"), 0.20f, 2.00f, artOcclusionStrength);
            artEarlyReflectionsEnabled = parseBool(p.getProperty("artEarlyReflectionsEnabled"), artEarlyReflectionsEnabled);
            artEarlyReflectionScale = clampFloat(p.getProperty("artEarlyReflectionScale"), 0.0f, 1.50f, artEarlyReflectionScale);
            artReverbEnabled = parseBool(p.getProperty("artReverbEnabled"), artReverbEnabled);
            artReverbWetScale = clampFloat(p.getProperty("artReverbWetScale"), 0.0f, 1.50f, artReverbWetScale);
            artAirAndFluidDamping = parseBool(p.getProperty("artAirAndFluidDamping"), artAirAndFluidDamping);
            maMklConvolutionEnabled = parseBool(p.getProperty("maMklConvolutionEnabled"), maMklConvolutionEnabled);
        } catch (Throwable t) {
            LOGGER.warn("[JZAudioConfig] Failed reading {}: {}", CONFIG_PATH, t.getMessage());
        }
    }

    public synchronized void save() {
        applyToEngine();
        Properties p = new Properties();

        p.setProperty("deviceName", deviceName != null ? deviceName : "");
        p.setProperty("speakerLayout", Integer.toString(speakerLayout));
        p.setProperty("sampleRateIndex", Integer.toString(sampleRateIndex));
        p.setProperty("monoExpansionMode", Integer.toString(monoExpansionMode));
        p.setProperty("maLatencyProfile", Integer.toString(maLatencyProfile));
        p.setProperty("maWasapiExclusive", Boolean.toString(maWasapiExclusive));
        p.setProperty("maResourceManagerAsync", Boolean.toString(maResourceManagerAsync));

        p.setProperty("maSpatializationEnabled", Boolean.toString(maSpatializationEnabled));
        p.setProperty("maHrtfEnabled", Boolean.toString(maHrtfEnabled));
        p.setProperty("maSoundConesEnabled", Boolean.toString(maSoundConesEnabled));
        p.setProperty("maListenerConeOuterGain", Float.toString(maListenerConeOuterGain));
        p.setProperty("maAttenuationModel", Integer.toString(maAttenuationModel));
        p.setProperty("maRolloff", Float.toString(maRolloff));
        p.setProperty("maDopplerFactor", Float.toString(maDopplerFactor));
        p.setProperty("maMaterialEqEnabled", Boolean.toString(maMaterialEqEnabled));
        p.setProperty("maEqLowGainDb", Float.toString(maEqLowGainDb));
        p.setProperty("maEqMidGainDb", Float.toString(maEqMidGainDb));
        p.setProperty("maEqHighGainDb", Float.toString(maEqHighGainDb));
        p.setProperty("maLfsEnabled", Boolean.toString(maLfsEnabled));
        p.setProperty("maHfsEnabled", Boolean.toString(maHfsEnabled));
        p.setProperty("maMasterLimiterEnabled", Boolean.toString(maMasterLimiterEnabled));
        p.setProperty("maBuiltInDspEnabled", Boolean.toString(maBuiltInDspEnabled));
        p.setProperty("maManualLpfCutoffHz", Float.toString(maManualLpfCutoffHz));
        p.setProperty("maManualHpfCutoffHz", Float.toString(maManualHpfCutoffHz));
        p.setProperty("maManualDelayWet", Float.toString(maManualDelayWet));
        p.setProperty("maManualDelayTimeMs", Float.toString(maManualDelayTimeMs));
        p.setProperty("maManualReverbWet", Float.toString(maManualReverbWet));
        p.setProperty("maManualReverbRoomSize", Float.toString(maManualReverbRoomSize));
        p.setProperty("maManualReverbDamping", Float.toString(maManualReverbDamping));

        p.setProperty("embreeArtEnabled", Boolean.toString(embreeArtEnabled));
        p.setProperty("artRayCount", Integer.toString(resolveRayCount()));
        p.setProperty("artRayQuality", Integer.toString(artRayQuality));
        p.setProperty("artMaxBounces", Integer.toString(resolveMaxBounces()));
        p.setProperty("artMaxRange", Float.toString(resolveMaxRange()));
        p.setProperty("artMaterialMode", Integer.toString(artMaterialMode));
        p.setProperty("artOcclusionEnabled", Boolean.toString(artOcclusionEnabled));
        p.setProperty("artOcclusionStrength", Float.toString(artOcclusionStrength));
        p.setProperty("artEarlyReflectionsEnabled", Boolean.toString(artEarlyReflectionsEnabled));
        p.setProperty("artEarlyReflectionScale", Float.toString(artEarlyReflectionScale));
        p.setProperty("artReverbEnabled", Boolean.toString(artReverbEnabled));
        p.setProperty("artReverbWetScale", Float.toString(artReverbWetScale));
        p.setProperty("artAirAndFluidDamping", Boolean.toString(artAirAndFluidDamping));
        p.setProperty("maMklConvolutionEnabled", Boolean.toString(maMklConvolutionEnabled));

        try {
            if (CONFIG_PATH.getParent() != null) {
                Files.createDirectories(CONFIG_PATH.getParent());
            }
            try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
                p.store(out, "JingZero Audio Settings (Full Miniaudio + Embree 4 CPU ART + Intel oneMKL)");
            }
        } catch (Throwable t) {
            LOGGER.warn("[JZAudioConfig] Failed saving {}: {}", CONFIG_PATH, t.getMessage());
        }
    }

    public void applyToEngine() {
        try {
            EmbreeAcousticEngine.getInstance().onConfigChanged(this);
        } catch (Throwable ignored) {
        }
        try {
            MiniaudioAudioEngine.getInstance().onConfigChanged(this);
        } catch (Throwable ignored) {
        }
    }
}
