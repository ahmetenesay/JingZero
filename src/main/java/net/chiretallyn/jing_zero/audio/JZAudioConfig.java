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
 * Persistent Live Configuration for JingZero 100% Miniaudio Engine + Embree 4 CPU Acoustic Ray Tracing.
 * <p>
 * Cleanly separates two independent subsystems in both config and UI:
 * <ol>
 *   <li><b>Miniaudio Native Output, Multichannel Spatialization &amp; Built-in DSP ("Hazır Miniaudio"):</b>
 *       Playback device, speaker channel topology (Auto / Stereo 2.0 / Quad 4.0 / 5.1 Logitech Z906 / 7.1),
 *       native multichannel VBAP spatializer, attenuation law, Doppler, and optional manual/static
 *       {@code ma_lpf_node} / {@code ma_delay_node} / {@code ma_reverb_node} ({@code verblib}) DSP processing
 *       even when Embree CPU ART is turned off.</li>
 *   <li><b>Embree 4 CPU Acoustic Ray Tracing (ART):</b>
 *       Strictly CPU-based Intel Embree 4 ray tracing (using Embree's own built-in native TBB dependency)
 *       classified directly by Minecraft's {@code SoundType} block material &amp; {@code FluidState} categories,
 *       dynamically driving per-voice occlusion filtering, multi-bounce early reflections, and Sabine/Eyring room reverb.</li>
 * </ol>
 */
public final class JZAudioConfig {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-AudioConfig");
    private static final Path CONFIG_PATH = Path.of("config", "jing_zero_audio.properties");
    private static final JZAudioConfig INSTANCE = new JZAudioConfig();
    // -------------------------------------------------------------------------
    // Category 0: Output Device & Multichannel Speaker Topology (Zero OpenAL)
    // -------------------------------------------------------------------------
    public String deviceName = "";            // "" = System Default WASAPI/Playback device
    public int speakerLayout = 0;             // 0=Auto(Device Native), 1=Stereo(2.0), 2=Quad(4.0), 3=Surround 5.1 (Z906), 4=Surround 7.1
    public int sampleRateIndex = 0;           // 0=Auto, 1=44100 Hz, 2=48000 Hz, 3=96000 Hz
    public int monoExpansionMode = 1;         // 0=Duplicate, 1=Average (Default), 2=StereoOnly
    // -------------------------------------------------------------------------
    // Category 1: Miniaudio Native Spatialization & Built-in DSP (Hazır MA)
    // Works 100% independently of Embree CPU ART.
    // -------------------------------------------------------------------------
    public boolean maSpatializationEnabled = true; // Native Miniaudio multichannel VBAP speaker panning
    public int maAttenuationModel = 2;             // 0=None, 1=Inverse, 2=Linear (MC default), 3=Exponential
    public float maRolloff = 1.0f;                 // 0.25 .. 2.50
    public float maDopplerFactor = 0.35f;          // 0.00 .. 2.00
    public boolean maBuiltInDspEnabled = false;    // Static/Manual Miniaudio DSP when Embree ART is OFF
    public float maManualLpfCutoffHz = 20000.0f;   // 400 .. 20000 Hz (Active when ART OFF + Built-in DSP ON)
    public float maManualDelayWet = 0.0f;          // 0.00 .. 0.60
    public float maManualDelayTimeMs = 28.0f;      // 16 .. 75 ms
    public float maManualReverbWet = 0.18f;        // 0.00 .. 0.80
    public float maManualReverbRoomSize = 0.45f;   // 0.05 .. 1.00
    public float maManualReverbDamping = 0.40f;    // 0.00 .. 1.00
    // -------------------------------------------------------------------------
    // Category 2: Embree 4 CPU Acoustic Ray Tracing (ART — Strictly CPU)
    // -------------------------------------------------------------------------
    public boolean embreeArtEnabled = true;        // Master toggle for CPU Embree 4 ART
    public int artRayQuality = 1;                  // 0=Fast(16 rays), 1=Balanced(32 rays), 2=High(64 rays)
    public int artMaxBounces = 2;                  // 1 .. 3 bounces
    public float artMaxRange = 40.0f;              // 16 .. 64 blocks BVH radius
    public int artMaterialMode = 0;                // 0=Minecraft SoundType + Fluid Classification, 1=Uniform Geometry Only
    public boolean artOcclusionEnabled = true;     // Per-source occlusion gain + ma_lpf_node cutoff
    public float artOcclusionStrength = 1.0f;      // 0.20 .. 2.00
    public boolean artEarlyReflectionsEnabled = true; // Multi-tap ma_delay_node driven by primary hits
    public float artEarlyReflectionScale = 1.0f;   // 0.00 .. 1.50
    public boolean artReverbEnabled = true;        // Multichannel verblib rack driven by Sabine/Eyring RT60
    public float artReverbWetScale = 1.0f;         // 0.00 .. 1.50
    public boolean artAirAndFluidDamping = true;   // Underwater / Lava / Distance air HF roll-off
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

    public int resolveRayCount() {
        return switch (artRayQuality) {
            case 0 -> 16;
            case 2 -> 64;
            default -> 32;
        };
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

        maSpatializationEnabled = true;
        maAttenuationModel = 2;
        maRolloff = 1.0f;
        maDopplerFactor = 0.35f;
        maBuiltInDspEnabled = false;
        maManualLpfCutoffHz = 20000.0f;
        maManualDelayWet = 0.0f;
        maManualDelayTimeMs = 28.0f;
        maManualReverbWet = 0.18f;
        maManualReverbRoomSize = 0.45f;
        maManualReverbDamping = 0.40f;

        embreeArtEnabled = true;
        artRayQuality = 1;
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

            maSpatializationEnabled = parseBool(p.getProperty("maSpatializationEnabled"), maSpatializationEnabled);
            maAttenuationModel = clampInt(p.getProperty("maAttenuationModel"), 0, 3, maAttenuationModel);
            maRolloff = clampFloat(p.getProperty("maRolloff"), 0.25f, 2.50f, maRolloff);
            maDopplerFactor = clampFloat(p.getProperty("maDopplerFactor"), 0.0f, 2.0f, maDopplerFactor);
            maBuiltInDspEnabled = parseBool(p.getProperty("maBuiltInDspEnabled"), maBuiltInDspEnabled);
            maManualLpfCutoffHz = clampFloat(p.getProperty("maManualLpfCutoffHz"), 400.0f, 20000.0f, maManualLpfCutoffHz);
            maManualDelayWet = clampFloat(p.getProperty("maManualDelayWet"), 0.0f, 0.60f, maManualDelayWet);
            maManualDelayTimeMs = clampFloat(p.getProperty("maManualDelayTimeMs"), 16.0f, 75.0f, maManualDelayTimeMs);
            maManualReverbWet = clampFloat(p.getProperty("maManualReverbWet"), 0.0f, 0.80f, maManualReverbWet);
            maManualReverbRoomSize = clampFloat(p.getProperty("maManualReverbRoomSize"), 0.05f, 1.0f, maManualReverbRoomSize);
            maManualReverbDamping = clampFloat(p.getProperty("maManualReverbDamping"), 0.0f, 1.0f, maManualReverbDamping);

            embreeArtEnabled = parseBool(p.getProperty("embreeArtEnabled"), embreeArtEnabled);
            artRayQuality = clampInt(p.getProperty("artRayQuality"), 0, 2, artRayQuality);
            artMaxBounces = clampInt(p.getProperty("artMaxBounces"), 1, 3, artMaxBounces);
            artMaxRange = clampFloat(p.getProperty("artMaxRange"), 16.0f, 64.0f, artMaxRange);
            artMaterialMode = clampInt(p.getProperty("artMaterialMode"), 0, 1, artMaterialMode);
            artOcclusionEnabled = parseBool(p.getProperty("artOcclusionEnabled"), artOcclusionEnabled);
            artOcclusionStrength = clampFloat(p.getProperty("artOcclusionStrength"), 0.20f, 2.00f, artOcclusionStrength);
            artEarlyReflectionsEnabled = parseBool(p.getProperty("artEarlyReflectionsEnabled"), artEarlyReflectionsEnabled);
            artEarlyReflectionScale = clampFloat(p.getProperty("artEarlyReflectionScale"), 0.0f, 1.50f, artEarlyReflectionScale);
            artReverbEnabled = parseBool(p.getProperty("artReverbEnabled"), artReverbEnabled);
            artReverbWetScale = clampFloat(p.getProperty("artReverbWetScale"), 0.0f, 1.50f, artReverbWetScale);
            artAirAndFluidDamping = parseBool(p.getProperty("artAirAndFluidDamping"), artAirAndFluidDamping);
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

        p.setProperty("maSpatializationEnabled", Boolean.toString(maSpatializationEnabled));
        p.setProperty("maAttenuationModel", Integer.toString(maAttenuationModel));
        p.setProperty("maRolloff", Float.toString(maRolloff));
        p.setProperty("maDopplerFactor", Float.toString(maDopplerFactor));
        p.setProperty("maBuiltInDspEnabled", Boolean.toString(maBuiltInDspEnabled));
        p.setProperty("maManualLpfCutoffHz", Float.toString(maManualLpfCutoffHz));
        p.setProperty("maManualDelayWet", Float.toString(maManualDelayWet));
        p.setProperty("maManualDelayTimeMs", Float.toString(maManualDelayTimeMs));
        p.setProperty("maManualReverbWet", Float.toString(maManualReverbWet));
        p.setProperty("maManualReverbRoomSize", Float.toString(maManualReverbRoomSize));
        p.setProperty("maManualReverbDamping", Float.toString(maManualReverbDamping));

        p.setProperty("embreeArtEnabled", Boolean.toString(embreeArtEnabled));
        p.setProperty("artRayQuality", Integer.toString(artRayQuality));
        p.setProperty("artMaxBounces", Integer.toString(artMaxBounces));
        p.setProperty("artMaxRange", Float.toString(artMaxRange));
        p.setProperty("artMaterialMode", Integer.toString(artMaterialMode));
        p.setProperty("artOcclusionEnabled", Boolean.toString(artOcclusionEnabled));
        p.setProperty("artOcclusionStrength", Float.toString(artOcclusionStrength));
        p.setProperty("artEarlyReflectionsEnabled", Boolean.toString(artEarlyReflectionsEnabled));
        p.setProperty("artEarlyReflectionScale", Float.toString(artEarlyReflectionScale));
        p.setProperty("artReverbEnabled", Boolean.toString(artReverbEnabled));
        p.setProperty("artReverbWetScale", Float.toString(artReverbWetScale));
        p.setProperty("artAirAndFluidDamping", Boolean.toString(artAirAndFluidDamping));

        try {
            if (CONFIG_PATH.getParent() != null) {
                Files.createDirectories(CONFIG_PATH.getParent());
            }
            try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
                p.store(out, "JingZero Audio Settings (Miniaudio Multichannel + Embree 4 CPU ART)");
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
