package net.chiretallyn.jing_zero.internal.audio;

import net.chiretallyn.jing_zero.audio.*;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.jing_zero.NativeAPIEventHandler.NativeAPI;
import net.chiretallyn.jing_zero.audio.acoustic.AcousticCategory;
import net.chiretallyn.jing_zero.audio.acoustic.AcousticMaterialClassifier;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.AcousticScene;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.OcclusionMetrics;
import net.chiretallyn.jing_zero.audio.acoustic.MklAcousticDsp;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAcousticBusRack;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioBinauralHrtf;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioResourceManager;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioSoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioStreamRing;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioVoice;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import net.chiretallyn.tbb.TbbLoader;

import javax.sound.sampled.AudioFormat;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Hardware &amp; Functional Verification Suite for JingZero's 100% OpenAL-Free Audio Pipeline:
 * <ol>
 *   <li>Miniaudio 0.11.26 native boot, WASAPI device enumeration &amp; prefix normalization</li>
 *   <li>Multichannel 5.1 Surround (Logitech Z906 6-ch) &amp; Stereo (2-ch) VBAP panning + discrete {@code verblib} rack</li>
 *   <li>Static off-heap Panama {@code Arena} PCM buffer format conversion (U8, S16 BE/LE, F32) &amp; edge cases</li>
 *   <li>Lock-free {@code ma_pcm_rb} streaming ring buffer wrap-around, EOF drain &amp; voice state transitions</li>
 *   <li>Minecraft {@code SoundType} &amp; fluid acoustic classification</li>
 *   <li>Strictly CPU Intel Embree 4 Acoustic Ray Tracing: Stone vs Wool RT60, small vs large hall, glass/stone/double-wall/underwater occlusion</li>
 *   <li>Integrated Miniaudio DSP graph filtering verification + separated config persistence (ART vs Hazır Miniaudio)</li>
 *   <li>Config revert-to-defaults, corrupt property clamping &amp; zero extra Java-side TBB coupling</li>
 * </ol>
 */
public final class MiniaudioAndEmbreeArtVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero 100% Miniaudio + Embree 4 CPU ART Verification Suite");
        System.out.println("================================================================================");

        runTest("Native Boot (Embree 4 -> Auto TBB + Miniaudio 0.11.26) & Device Enumeration",
                MiniaudioAndEmbreeArtVerificationTest::testNativeBootAndDevices);
        runTest("PCM Buffer Conversions (U8 / S16-BE / S16-LE / F32 / Direct Slice) & Null Edge Cases",
                MiniaudioAndEmbreeArtVerificationTest::testSoundBufferFormatsAndRefCounts);
        runTest("5.1 Surround (Logitech Z906 6-ch) VBAP Spatial Panning & Discrete Verblib Rack",
                MiniaudioAndEmbreeArtVerificationTest::testMultichannel51Z906AndStereo);
        runTest("Streaming Ring Buffer (ma_pcm_rb) Wrap-Around, Pause/Unpause & EOF Drain",
                MiniaudioAndEmbreeArtVerificationTest::testStreamingRingBufferAndStates);
        runTest("Minecraft SoundType Acoustic Classification (Stone / Wool / Metal / Glass / Fluids)",
                MiniaudioAndEmbreeArtVerificationTest::testAcousticMaterialClassification);
        runTest("Embree 4 CPU ART Room Physics: Stone vs Wool RT60 & Small vs Large Hall",
                MiniaudioAndEmbreeArtVerificationTest::testEmbreeCpuRoomAcoustics);
        runTest("Embree 4 CPU ART Occlusion: Open Air vs Glass vs 1-Wall vs 2-Wall vs Underwater",
                MiniaudioAndEmbreeArtVerificationTest::testEmbreeCpuOcclusionPhysics);
        runTest("Miniaudio DSP LPF Cutoff Filtering & Config Mode Separation (ART vs Hazır MA)",
                MiniaudioAndEmbreeArtVerificationTest::testConfigSeparationAndDspFiltering);
        runTest("Dynamic Live LPF Reinit, DSP Bypass, 22kHz Stream Underrun Recovery",
                MiniaudioAndEmbreeArtVerificationTest::testDynamicLpfReinitAndStreamResampling);
        runTest("3D Greedy Section Meshing, 32m Touching Wall Chord & Ghost Device Fallback",
                MiniaudioAndEmbreeArtVerificationTest::testThickWallGreedyMeshAndDeviceFallback);
        runTest("Config Revert Defaults, Corrupt Clamp, ART Worker Edge Cases & Audio UI Contract",
                MiniaudioAndEmbreeArtVerificationTest::testConfigRevertDefaultsAndAudioUiContract);
        runTest("Peak ART Ceilings (10000 Blocks / 16 Bounces / 7 Rays), Edge Diffraction & 3-Band EQ Coloring",
                MiniaudioAndEmbreeArtVerificationTest::testPeakArtLimitsAndDiffraction);
        runTest("Binaural HRTF (Brown-Duda Head-Shadow Biquad, Woodworth ITD & Elevation Pinna Notch)",
                MiniaudioAndEmbreeArtVerificationTest::testBinauralHrtfPhysicsAndAudioGraph);
        runTest("Full Miniaudio DSP Rack (HPF, 3-Band EQ, Sound/Listener Cones, 5-Tap Delay, Groups & Limiter)",
                MiniaudioAndEmbreeArtVerificationTest::testFullMiniaudioDspConesGroupsAndLimiter);
        runTest("Native MiniaudioResourceManager, Async WAV ma_decoder & ma_ltrim_node",
                MiniaudioAndEmbreeArtVerificationTest::testResourceManagerDecoderAndLtrim);
        runTest("Intel oneMKL DFTI 1D FFT Convolution Reverb & VML ISO 9613-1 Air Absorption (0..10000m)",
                MiniaudioAndEmbreeArtVerificationTest::testMklDftiConvolutionAndVmlAirAbsorption);
        runTest("Live Binaural HRTF Woodworth ITD Sample-Lag Cross-Correlation & Mid-Playback Hot-Attach",
                MiniaudioAndEmbreeArtVerificationTest::testBinauralHrtfItdLagAndLiveHotAttach);
        runTest("Live ma_sound_group Category Isolation, ma_ltrim_node Silence Trim & Auto ResourceManager",
                MiniaudioAndEmbreeArtVerificationTest::testCategoryGroupsLtrimAndAutoResourceManager);
        runTest("Live Water/Lava BPF Resonance, Dynamic Speed-of-Sound, Open-Air 10km & Strict maxRange",
                MiniaudioAndEmbreeArtVerificationTest::testFluidImmersionAndRangeInvariants);
        runTest("MKL DFTI Partitioned Streaming Convolver, RIR Spectrum & Concurrent Topology Reload Stress",
                MiniaudioAndEmbreeArtVerificationTest::testMklPartitionedConvolverAndConcurrentReloadStress);
        runTest("Multi-Material Bounce Spectrum (Metal -> Stone -> Wood -> Wool RT60 & Spectral Shift)",
                MiniaudioAndEmbreeArtVerificationTest::testMultiMaterialBounceSpectrum);
        runTest("LFS (<65Hz) & HFS (>11.5kHz) Extreme Frequency Gating Toggles",
                MiniaudioAndEmbreeArtVerificationTest::testLfsAndHfsFrequencyGating);

        System.out.println("================================================================================");
        System.out.printf("  AUDIO & EMBREE ART RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");

        MiniaudioAudioEngine.getInstance().shutdown();
        if (failed > 0) {
            throw new RuntimeException("MiniaudioAndEmbreeArtVerificationTest FAILED with " + failed + " failures!");
        }
    }

    private static void runTest(String name, Runnable fn) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            fn.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED: " + t.getMessage());
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testNativeBootAndDevices() {
        // EmbreeLoader.load() automatically loads Embree's built-in TBB dependency via TbbLoader.ensureLoaded()
        EmbreeLoader.load();
        MiniaudioLoader.load();

        assertTrue(MiniaudioLoader.isLoaded(), "Miniaudio DLL must load via NativeLoader");
        assertTrue(EmbreeLoader.isLoaded(), "Embree 4 DLL must load via NativeLoader");
        assertTrue(TbbLoader.isLoaded(), "EmbreeLoader must satisfy Embree's TBB dependency automatically");
        assertTrue(EmbreeWorldAccelerator.isAvailable(), "EmbreeWorldAccelerator device must initialize cleanly");
        assertTrue("Miniaudio".equals(NativeAPI.MINIAUDIO.getDisplayName()), "NativeAPI.MINIAUDIO branding registered");

        List<String> devices = MiniaudioDeviceManager.getAvailableDeviceNames();
        assertTrue(devices != null, "Device enumeration list must never be null");
        assertTrue("Hoparlör".equals(MiniaudioDeviceManager.normalizeDeviceName("OpenAL Soft on Hoparlör")),
                "Legacy OpenAL prefix must strip cleanly");
        assertTrue("".equals(MiniaudioDeviceManager.normalizeDeviceName(null)),
                "Null device name normalizes safely to empty string");
    }

    private static void testSoundBufferFormatsAndRefCounts() {
        assertTrue(MiniaudioSoundBuffer.create(null, new AudioFormat(48000, 16, 1, true, false)) == null,
                "Null ByteBuffer returns null safely");
        assertTrue(MiniaudioSoundBuffer.create(ByteBuffer.allocate(0), new AudioFormat(48000, 16, 1, true, false)) == null,
                "Empty ByteBuffer returns null safely");

        // 8-bit unsigned check: 255 -> ~+32512, 0 -> -32768, 128 -> 0
        ByteBuffer u8 = ByteBuffer.wrap(new byte[]{(byte) 255, (byte) 0, (byte) 128});
        MiniaudioSoundBuffer bU8 = MiniaudioSoundBuffer.create(u8, new AudioFormat(44100, 8, 1, false, false));
        assertTrue(bU8 != null && bU8.getFrameCount() == 3, "U8 converted 3 frames");
        assertTrue(bU8.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 0) > 30000, "U8 peak 255 mapped positive");
        assertTrue(bU8.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 1) < -30000, "U8 min 0 mapped negative");
        assertTrue(Math.abs(bU8.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 2)) == 0, "U8 center 128 mapped 0");
        assertTrue(bU8.retain(), "Ref count retain works");
        bU8.release();
        assertTrue(!bU8.isDisposed(), "Still alive while extra ref retained");
        bU8.release();
        assertTrue(bU8.isDisposed(), "Freed cleanly after final release");

        // 16-bit Big Endian check: +20000 BE -> +20000 LE
        ByteBuffer s16be = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putShort((short) 20000).putShort((short) -15000).flip();
        MiniaudioSoundBuffer bBe = MiniaudioSoundBuffer.create(s16be, new AudioFormat(48000, 16, 1, true, true));
        assertTrue(bBe != null && bBe.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 0) == 20000, "S16-BE positive byte-swapped");
        assertTrue(bBe.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 1) == -15000, "S16-BE negative byte-swapped");
        bBe.release();

        // 32-bit Float Stereo check: +0.5f L / -0.5f R -> S16 +/-16384
        ByteBuffer f32 = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0.5f).putFloat(-0.5f).flip();
        AudioFormat f32Fmt = new AudioFormat(AudioFormat.Encoding.PCM_FLOAT, 48000f, 32, 2, 8, 48000f, false);
        MiniaudioSoundBuffer bF32 = MiniaudioSoundBuffer.create(f32, f32Fmt);
        assertTrue(bF32 != null && bF32.getFrameCount() == 1 && bF32.getChannels() == 2, "F32 stereo converted 1 frame");
        assertTrue(Math.abs(bF32.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 0) - 16384) <= 2, "F32 +0.5 mapped S16");
        assertTrue(Math.abs(bF32.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 1) + 16384) <= 2, "F32 -0.5 mapped S16");
        bF32.release();

        // Direct ByteBuffer with non-zero position check (S16-LE slice)
        ByteBuffer direct = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN);
        direct.putShort((short) 1111).putShort((short) 2222).putShort((short) -3333).putShort((short) 4444);
        direct.position(4); // Slice starts at -3333
        direct.limit(8);
        MiniaudioSoundBuffer bDir = MiniaudioSoundBuffer.create(direct, new AudioFormat(48000, 16, 1, true, false));
        assertTrue(bDir != null && bDir.getFrameCount() == 2, "Direct ByteBuffer slice converted 2 frames");
        assertTrue(bDir.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 0) == -3333, "Direct slice frame 0 matches");
        assertTrue(bDir.getPcmSegment().getAtIndex(ValueLayout.JAVA_SHORT, 1) == 4444, "Direct slice frame 1 matches");
        bDir.release();
    }

    private static void testMultichannel51Z906AndStereo() {
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevDsp = cfg.maBuiltInDspEnabled;
        boolean prevSpatial = cfg.maSpatializationEnabled;

        try {
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = true;
            cfg.maManualDelayWet = 0.0f;
            cfg.maManualReverbWet = 0.30f;
            cfg.maManualReverbRoomSize = 0.65f;
            cfg.maManualLpfCutoffHz = 20000.0f;
            cfg.maSpatializationEnabled = true;

            // 1. 5.1 Surround (6ch Logitech Z906 layout)
            assertTrue(eng.initializeOffline(6, 48000), "5.1 Surround offline mixer initialized");
            assertTrue(eng.getChannels() == 6, "Engine active channels == 6");
            MiniaudioAcousticBusRack rack = eng.getBusRack();
            assertTrue(rack != null && rack.getReverbNodeCount() == 3,
                    "5.1 discrete verblib rack uses 3 spatial buses (Front 2ch, Center 1ch, Rear 2ch; skipping LFE)");

            eng.setListenerPosition(0f, 0f, 0f);
            eng.setListenerOrientation(0f, 0f, -1f, 0f, 1f, 0f);

            MiniaudioSoundBuffer sine = createMonoSineBuffer(48000, 4800, 440.0);
            MiniaudioVoice voice = eng.acquireVoice(false);
            assertTrue(voice != null, "Acquired 5.1 static voice");
            voice.linearAttenuation(24.0f);
            voice.setPosition(-4.0f, 0.0f, 4.0f); // Behind Left -> BL (ch4)
            voice.attachStaticBuffer(sine);
            voice.play();
            eng.tick();

            float[] chEnergy = renderAndMeasureChannelEnergies(eng, 6, 4096);
            assertTrue(chEnergy[4] > chEnergy[1] * 2.0f,
                    "Rear-Left 5.1 VBAP source must produce significantly more BL(ch4) energy than FR(ch1) (BL="
                            + chEnergy[4] + ", FR=" + chEnergy[1] + ")");
            assertTrue(chEnergy[3] < chEnergy[4] * 0.0005f,
                    "80Hz 4th-order LFE crossover must attenuate 440Hz spatial signal by >33dB vs BL (LFE="
                            + chEnergy[3] + ", BL=" + chEnergy[4] + ")");

            // Drain past dry sound end (4800 frames) and verify pure reverb tail isolates surround speakers & keeps LFE silent
            renderAndMeasureChannelEnergies(eng, 6, 1500);
            float[] tailEnergy = renderAndMeasureChannelEnergies(eng, 6, 4096);
            assertTrue(tailEnergy[4] > tailEnergy[1] * 1.5f,
                    "5.1 Reverb tail must remain localized toward BL over FR (BL="
                            + tailEnergy[4] + ", FR=" + tailEnergy[1] + ")");
            assertTrue(tailEnergy[3] < 1e-6f,
                    "LFE subwoofer channel must remain strictly unpolluted by reverb tail (LFE=" + tailEnergy[3] + ")");

            eng.releaseVoice(voice);
            sine.release();

            // 2. Stereo 2.0 right panning check
            assertTrue(eng.initializeOffline(2, 48000), "Stereo 2.0 offline mixer initialized");
            assertTrue(eng.getChannels() == 2, "Engine active channels == 2");
            eng.setListenerPosition(0f, 0f, 0f);
            eng.setListenerOrientation(0f, 0f, -1f, 0f, 1f, 0f);

            MiniaudioSoundBuffer sine2 = createMonoSineBuffer(48000, 4800, 660.0);
            MiniaudioVoice vRight = eng.acquireVoice(false);
            vRight.linearAttenuation(24.0f);
            vRight.setPosition(6.0f, 0.0f, 0.0f); // Strictly Right
            vRight.attachStaticBuffer(sine2);
            vRight.play();
            eng.tick();

            float[] stEnergy = renderAndMeasureChannelEnergies(eng, 2, 2048);
            assertTrue(stEnergy[1] > stEnergy[0] * 2.5f,
                    "Right speaker energy must strongly exceed Left for +X source (L=" + stEnergy[0] + ", R=" + stEnergy[1] + ")");

            eng.releaseVoice(vRight);
            sine2.release();

            // 3. 7.1 Surround (8ch) topology verification
            assertTrue(eng.initializeOffline(8, 48000), "7.1 Surround offline mixer initialized");
            assertTrue(eng.getChannels() == 8 && eng.getBusRack() != null && eng.getBusRack().getReverbNodeCount() == 4,
                    "7.1 discrete verblib rack uses 4 spatial buses (Front 2ch, Center 1ch, Rear 2ch, Side 2ch)");

            // 4. Verify all OpenAL replacement mixins are registered in jing_zero.mixins.json
            try (var in = MiniaudioAndEmbreeArtVerificationTest.class.getResourceAsStream("/jing_zero.mixins.json")) {
                assertTrue(in != null, "jing_zero.mixins.json must exist on classpath");
                String mixinsJson = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                for (String reqMixin : List.of("LibraryMixin", "ChannelMixin", "ListenerMixin",
                        "SoundBufferMixin", "OpenAlUtilMixin", "SoundEngineMixin", "SoundOptionsScreenMixin")) {
                    assertTrue(mixinsJson.contains("\"" + reqMixin + "\""), "Required mixin registered: " + reqMixin);
                }
            } catch (java.io.IOException ioe) {
                throw new AssertionError("Failed reading jing_zero.mixins.json", ioe);
            }
        } finally {
            cfg.embreeArtEnabled = prevArt;
            cfg.maBuiltInDspEnabled = prevDsp;
            cfg.maSpatializationEnabled = prevSpatial;
            eng.shutdown();
        }
    }

    private static void testStreamingRingBufferAndStates() {
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        assertTrue(eng.initializeOffline(2, 44100), "Offline 44.1kHz stereo engine ready");
        try {
            AudioFormat fmt = new AudioFormat(44100, 16, 2, true, false);
            MiniaudioStreamRing ring = new MiniaudioStreamRing(fmt, 4); // 4s = 176400 frames

            // Write 3x 1.0s chunks + 0.5s chunk to stress buffer fills, then verify wraparound after read
            ByteBuffer oneSec = createStereoSinePcm(44100, 44100, 330.0);
            int w1 = ring.writeChunk(oneSec, fmt);
            int w2 = ring.writeChunk(oneSec.duplicate(), fmt);
            assertTrue(w1 == 44100 && w2 == 44100, "Wrote 88200 stereo frames into ma_pcm_rb");
            assertTrue(ring.availableReadFrames() == 88200, "Ring reports exact 88200 readable frames");

            MiniaudioVoice streamVoice = eng.acquireVoice(true);
            assertTrue(streamVoice != null && streamVoice.getState() == MiniaudioVoice.STATE_INITIAL,
                    "New streaming voice starts in INITIAL (4113) state");
            assertTrue(!streamVoice.stopped(), "INITIAL voice must NOT report stopped() prematurely");

            streamVoice.setRelative(true);
            streamVoice.disableAttenuation();
            streamVoice.attachStreamRing(ring);

            // Pause ignored before playing
            streamVoice.pause();
            assertTrue(streamVoice.getState() == MiniaudioVoice.STATE_INITIAL, "Pause while INITIAL stays INITIAL");

            streamVoice.play();
            assertTrue(streamVoice.playing() && !streamVoice.stopped(), "PLAYING state active");
            streamVoice.pause();
            assertTrue(streamVoice.getState() == MiniaudioVoice.STATE_PAUSED && !streamVoice.playing() && !streamVoice.stopped(),
                    "PAUSED state (4115) is neither playing nor stopped");
            streamVoice.unpause();
            assertTrue(streamVoice.playing(), "Unpause resumes PLAYING");

            // Drain 1.5s from engine, then write 2.5s chunk so circular write wraps past capacity end!
            renderAndMeasureChannelEnergies(eng, 2, 66150);
            ByteBuffer wrapChunk = createStereoSinePcm(44100, 110250, 520.0);
            int wWrap = ring.writeChunk(wrapChunk, fmt);
            assertTrue(wWrap == 110250, "Wrap-around writeChunk wrote all 110250 frames seamlessly");

            // Mark EOF, still playing until drained
            ring.markEof();
            assertTrue(!streamVoice.stopped(), "Voice remains active while ring buffer still draining toward EOF");

            // Drain remaining frames
            renderAndMeasureChannelEnergies(eng, 2, 160000);
            assertTrue(streamVoice.stopped(), "Voice transitions cleanly to STOPPED after EOF + full drain");

            eng.releaseVoice(streamVoice);
            assertTrue(eng.getStreamingVoiceCount() == 0, "Streaming voice pool count returned to 0");
        } finally {
            eng.shutdown();
        }
    }

    private static void testAcousticMaterialClassification() {
        AcousticCategory stone = AcousticMaterialClassifier.classifyBySoundKey("block.deepslate_bricks.step");
        AcousticCategory wool = AcousticMaterialClassifier.classifyBySoundKey("block.wool.step");
        AcousticCategory metal = AcousticMaterialClassifier.classifyBySoundKey("block.copper.step");
        AcousticCategory glass = AcousticMaterialClassifier.classifyBySoundKey("block.glass.step");
        AcousticCategory wood = AcousticMaterialClassifier.classifyBySoundKey("block.cherry_wood.step");
        AcousticCategory crystal = AcousticMaterialClassifier.classifyBySoundKey("block.amethyst_block.step");
        AcousticCategory water = AcousticMaterialClassifier.classifyBySoundKey("block.water.step");
        AcousticCategory fallback = AcousticMaterialClassifier.classifySoundType(null);

        assertTrue(stone == AcousticCategory.STONE, "Deepslate classifies as STONE");
        assertTrue(wool == AcousticCategory.WOOL_SOFT, "Wool classifies as WOOL_SOFT");
        assertTrue(metal == AcousticCategory.METAL, "Copper classifies as METAL");
        assertTrue(glass == AcousticCategory.GLASS, "Glass classifies as GLASS");
        assertTrue(wood == AcousticCategory.WOOD, "Cherry wood classifies as WOOD");
        assertTrue(crystal == AcousticCategory.CRYSTAL, "Amethyst classifies as CRYSTAL");
        assertTrue(water == AcousticCategory.LIQUID_WATER, "Water classifies as LIQUID_WATER");
        assertTrue(fallback == AcousticCategory.AIR, "Null SoundType returns AIR safely");

        assertTrue(wool.absHigh > stone.absHigh * 4.0f, "Wool absorbs >4x more high frequencies than Stone");
        assertTrue(glass.transmission > stone.transmission * 3.0f, "Glass transmits >3x more direct sound than Stone");
        assertTrue(metal.reflectivity >= stone.reflectivity, "Metal matches/exceeds Stone specular reflectivity");
    }

    private static void testEmbreeCpuRoomAcoustics() {
        // 1. Stone Room vs Identical Wool Room (10 x 6 x 10 interior)
        RoomMesh stoneRoom = buildBoxRoomMesh(-5, 0, -5, 5, 6, 5, (byte) AcousticCategory.STONE.ordinal());
        RoomMesh woolRoom = buildBoxRoomMesh(-5, 0, -5, 5, 6, 5, (byte) AcousticCategory.WOOL_SOFT.ordinal());
        RoomMesh largeHall = buildBoxRoomMesh(-14, 0, -14, 14, 14, 14, (byte) AcousticCategory.STONE.ordinal());

        try (AcousticScene sStone = new AcousticScene(0, 0, 0, stoneRoom.bounds, stoneRoom.mats, stoneRoom.count);
             AcousticScene sWool = new AcousticScene(0, 0, 0, woolRoom.bounds, woolRoom.mats, woolRoom.count);
             AcousticScene sLarge = new AcousticScene(0, 0, 0, largeHall.bounds, largeHall.mats, largeHall.count)) {

            EnvironmentMetrics envStone = EmbreeAcousticRayTracer.traceEnvironment(
                    sStone, 0.0, 2.0, 0.0, 64, 3, 48.0f, false, AcousticCategory.AIR);
            EnvironmentMetrics envWool = EmbreeAcousticRayTracer.traceEnvironment(
                    sWool, 0.0, 2.0, 0.0, 64, 3, 48.0f, false, AcousticCategory.AIR);
            EnvironmentMetrics envLarge = EmbreeAcousticRayTracer.traceEnvironment(
                    sLarge, 0.0, 2.0, 0.0, 64, 3, 48.0f, false, AcousticCategory.AIR);
            EnvironmentMetrics envOpen = EmbreeAcousticRayTracer.traceEnvironment(
                    null, 0.0, 70.0, 0.0, 32, 2, 40.0f, false, AcousticCategory.AIR);

            assertTrue(envStone.enclosureFactor() > 0.90f, "Stone box enclosure > 90%");
            assertTrue(envWool.enclosureFactor() > 0.90f, "Wool box enclosure > 90%");
            assertTrue(envStone.dominantSurface() == AcousticCategory.STONE, "Stone dominant material detected");
            assertTrue(envWool.dominantSurface() == AcousticCategory.WOOL_SOFT, "Wool dominant material detected");
            assertTrue(envStone.estimatedRt60Seconds() > envWool.estimatedRt60Seconds() * 3.5f,
                    String.format("Stone RT60 (%.2fs) must be >3.5x Wool RT60 (%.2fs)",
                            envStone.estimatedRt60Seconds(), envWool.estimatedRt60Seconds()));
            assertTrue(envStone.reverbWet() > envWool.reverbWet() * 2.0f,
                    "Stone wet reflection level strongly exceeds Wool");
            assertTrue(envWool.reverbDamping() > envStone.reverbDamping() * 1.5f,
                    "Wool HF damping exceeds Stone");

            assertTrue(envLarge.earlyDelayMs() > envStone.earlyDelayMs() * 1.5f,
                    String.format("Large hall early delay (%.1fms) exceeds small room (%.1fms)",
                            envLarge.earlyDelayMs(), envStone.earlyDelayMs()));
            assertTrue(envOpen.enclosureFactor() < 0.15f && envOpen.reverbWet() < 0.08f,
                    "Open air has minimal enclosure & reverb");
        }
    }

    private static void testEmbreeCpuOcclusionPhysics() {
        // Partition wall around x=0 covering y=[0..6], z=[-4..4]
        List<float[]> boxList = new ArrayList<>();
        // 1-block thick wall at x=[0,1]
        float[] singleWallBounds = {-0.5f, 0f, -4f, 0.5f, 6f, 4f};
        byte[] stoneMats = {(byte) AcousticCategory.STONE.ordinal()};
        byte[] glassMats = {(byte) AcousticCategory.GLASS.ordinal()};
        byte[] woolMats = {(byte) AcousticCategory.WOOL_SOFT.ordinal()};

        // 2-block thick wall: two adjacent slabs [-0.5..0.5] and [0.6..1.6]
        float[] doubleWallBounds = {
                -0.5f, 0f, -4f, 0.5f, 6f, 4f,
                0.6f, 0f, -4f, 1.6f, 6f, 4f
        };
        byte[] doubleStoneMats = {(byte) AcousticCategory.STONE.ordinal(), (byte) AcousticCategory.STONE.ordinal()};

        try (AcousticScene sStone1 = new AcousticScene(0, 0, 0, singleWallBounds, stoneMats, 1);
             AcousticScene sGlass1 = new AcousticScene(0, 0, 0, singleWallBounds, glassMats, 1);
             AcousticScene sWool1 = new AcousticScene(0, 0, 0, singleWallBounds, woolMats, 1);
             AcousticScene sStone2 = new AcousticScene(0, 0, 0, doubleWallBounds, doubleStoneMats, 2)) {

            OcclusionMetrics open = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sStone1, -3, 2, 0, -1, 2, 0, 1.0f, false, true, AcousticCategory.AIR);
            OcclusionMetrics zeroDist = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sStone1, -3, 2, 0, -3, 2, 0, 1.0f, false, true, AcousticCategory.AIR);
            OcclusionMetrics glass1 = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sGlass1, -3, 2, 0, 3, 2, 0, 1.0f, false, true, AcousticCategory.AIR);
            OcclusionMetrics stone1 = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sStone1, -3, 2, 0, 3, 2, 0, 1.0f, false, true, AcousticCategory.AIR);
            OcclusionMetrics wool1 = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sWool1, -3, 2, 0, 3, 2, 0, 1.0f, false, true, AcousticCategory.AIR);
            OcclusionMetrics stone2 = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sStone2, -3, 2, 0, 4, 2, 0, 1.0f, false, true, AcousticCategory.AIR);
            OcclusionMetrics underwater = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sStone1, -3, 2, 0, -1, 2, 0, 1.0f, false, true, AcousticCategory.LIQUID_WATER);

            assertTrue(open.directGain() > 0.99f && open.lowPassCutoffHz() > 19500.0f, "Unoccluded stays crisp 20kHz");
            assertTrue(zeroDist.directGain() > 0.99f, "Zero-distance sound is unoccluded");
            assertTrue(glass1.directGain() > stone1.directGain() * 2.0f && glass1.lowPassCutoffHz() > stone1.lowPassCutoffHz() * 1.5f,
                    "Glass window passes significantly clearer sound than solid stone wall");
            assertTrue(stone2.directGain() < stone1.directGain() && stone2.lowPassCutoffHz() < stone1.lowPassCutoffHz(),
                    "Double-thick stone wall attenuates & muffles deeper than single stone wall");
            assertTrue(wool1.lowPassCutoffHz() < glass1.lowPassCutoffHz(),
                    "Wool wall absorbs far more high frequencies than Glass");
            assertTrue(underwater.lowPassCutoffHz() <= 1200.0f,
                    "Underwater fluid immersion enforces water LPF cutoff <= 1200 Hz");
        }
    }

    private static void testConfigSeparationAndDspFiltering() {
        java.nio.file.Path cfgPath = java.nio.file.Path.of("config", "jing_zero_audio.properties");
        byte[] prevCfgBytes = null;
        boolean hadPrevCfg = java.nio.file.Files.isRegularFile(cfgPath);
        if (hadPrevCfg) {
            try {
                prevCfgBytes = java.nio.file.Files.readAllBytes(cfgPath);
            } catch (java.io.IOException ignored) {
            }
        }

        JZAudioConfig cfg = JZAudioConfig.getInstance();
        cfg.speakerLayout = 3; // 5.1 Z906
        cfg.embreeArtEnabled = false;
        cfg.maSpatializationEnabled = true;
        cfg.maBuiltInDspEnabled = true;
        cfg.maManualLpfCutoffHz = 500.0f; // Strong manual LPF without ART!
        cfg.save();

        cfg.load();
        assertTrue(cfg.speakerLayout == 3 && cfg.resolveTargetChannels() == 6, "5.1 Z906 speaker layout persisted");
        assertTrue(!cfg.embreeArtEnabled && cfg.maBuiltInDspEnabled && cfg.maSpatializationEnabled,
                "Embree ART and Hazır Miniaudio DSP toggles stay cleanly separated");

        // Verify ma_lpf_node physically attenuates a high-frequency 6 kHz tone when manual LPF=500Hz vs 20kHz
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        try {
            assertTrue(eng.initializeOffline(2, 48000), "2ch engine initialized for LPF spectral check");
            eng.setListenerPosition(0f, 0f, 0f);
            eng.setListenerOrientation(0f, 0f, -1f, 0f, 1f, 0f);

            MiniaudioSoundBuffer tone6k = createMonoSineBuffer(48000, 9600, 6000.0);

            // Bright 20 kHz pass
            cfg.maManualLpfCutoffHz = 20000.0f;
            MiniaudioVoice vBright = eng.acquireVoice(false);
            vBright.linearAttenuation(24.0f);
            vBright.setPosition(0f, 0f, -2f);
            vBright.attachStaticBuffer(tone6k);
            vBright.play();
            eng.tick();
            float brightEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vBright);

            // Dark 450 Hz LPF pass
            cfg.maManualLpfCutoffHz = 450.0f;
            MiniaudioVoice vMuffled = eng.acquireVoice(false);
            vMuffled.linearAttenuation(24.0f);
            vMuffled.setPosition(0f, 0f, -2f);
            vMuffled.attachStaticBuffer(tone6k);
            vMuffled.play();
            eng.tick();
            float muffledEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vMuffled);
            tone6k.release();

            assertTrue(brightEnergy > muffledEnergy * 8.0f,
                    String.format("6kHz sine attenuated sharply by ma_lpf_node 450Hz (bright=%.4f vs muffled=%.4f)",
                            brightEnergy, muffledEnergy));
        } finally {
            eng.shutdown();
            // Restore clean sensible defaults and preserve original config directory state
            cfg.speakerLayout = 0;
            cfg.embreeArtEnabled = true;
            cfg.maBuiltInDspEnabled = false;
            cfg.maManualLpfCutoffHz = 20000.0f;
            try {
                if (hadPrevCfg && prevCfgBytes != null) {
                    java.nio.file.Files.write(cfgPath, prevCfgBytes);
                    cfg.load();
                } else {
                    java.nio.file.Files.deleteIfExists(cfgPath);
                }
            } catch (java.io.IOException ignored) {
            }
        }
    }

    private static void testDynamicLpfReinitAndStreamResampling() {
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevDsp = cfg.maBuiltInDspEnabled;
        float prevCutoff = cfg.maManualLpfCutoffHz;

        try {
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = true;
            cfg.maManualDelayWet = 0.0f;
            cfg.maManualReverbWet = 0.0f;
            cfg.maManualLpfCutoffHz = 20000.0f;

            assertTrue(eng.initializeOffline(2, 48000), "48kHz stereo engine ready");
            eng.setListenerPosition(0f, 0f, 0f);
            eng.setListenerOrientation(0f, 0f, -1f, 0f, 1f, 0f);

            // 1. Live ma_lpf_node_reinit on the SAME playing voice
            MiniaudioSoundBuffer tone6k = createMonoSineBuffer(48000, 96000, 6000.0);
            MiniaudioVoice voice = eng.acquireVoice(false);
            assertTrue(voice != null, "Acquired static voice");
            voice.linearAttenuation(24.0f);
            voice.setPosition(0f, 0f, -2f);
            voice.attachStaticBuffer(tone6k);
            voice.play();
            eng.tick();
            float brightEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));

            // Dynamically lower cutoff to 450 Hz on the SAME playing voice via ma_lpf_node_reinit
            cfg.maManualLpfCutoffHz = 450.0f;
            voice.onConfigLiveUpdate(cfg);
            for (int t = 0; t < 25; t++) {
                try {
                    Thread.sleep(10);
                } catch (InterruptedException ignored) {
                }
                eng.tick();
            }
            // Discard transient filter settling buffer, then measure muffled steady-state energy
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float muffledEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            assertTrue(brightEnergy > muffledEnergy * 8.0f,
                    String.format("Live ma_lpf_node_reinit must attenuate 6kHz tone >8x (bright=%.4f, muffled=%.4f)",
                            brightEnergy, muffledEnergy));

            // Toggle DSP bypass on same voice -> must snap immediately without waiting for tick smoothing tail
            voice.setBypassAcousticDsp(true);
            assertTrue(voice.getCurLpfCutoffHz() >= 19999.0f
                            && Math.abs(voice.getCurDirectGain() - 1.0f) < 1e-4f
                            && voice.getCurEarlySend() == 0.0f
                            && voice.getCurReverbSend() == 0.0f,
                    String.format("setBypassAcousticDsp(true) must snap DSP targets/state immediately (cutoff=%.1f, gain=%.3f, early=%.3f, rev=%.3f)",
                            voice.getCurLpfCutoffHz(), voice.getCurDirectGain(), voice.getCurEarlySend(), voice.getCurReverbSend()));
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float restoredImmediateEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            assertTrue(restoredImmediateEnergy > muffledEnergy * 4.0f,
                    String.format("Live setBypassAcousticDsp(true) must immediately restore 6kHz energy (restored=%.4f, muffled=%.4f)",
                            restoredImmediateEnergy, muffledEnergy));

            eng.releaseVoice(voice);
            tone6k.release();

            // 2. 22050 Hz stream resampling & temporary underrun recovery on 48000 Hz engine
            AudioFormat fmt22k = new AudioFormat(22050, 16, 1, true, false);
            MiniaudioStreamRing ring = new MiniaudioStreamRing(fmt22k, 4);
            ByteBuffer halfSec = ByteBuffer.allocate(11025 * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < 11025; i++) {
                halfSec.putShort((short) Math.round(Math.sin(2.0 * Math.PI * 440.0 * i / 22050.0) * 16000.0));
            }
            halfSec.flip();
            assertTrue(ring.writeChunk(halfSec, fmt22k) == 11025, "Wrote 0.5s 22kHz chunk");

            MiniaudioVoice sv = eng.acquireVoice(true);
            sv.setRelative(true);
            sv.disableAttenuation();
            sv.attachStreamRing(ring);
            sv.play();

            float eInitial = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 12000));
            // Drain past 0.5s to induce temporary underrun without EOF
            renderAndMeasureChannelEnergies(eng, 2, 24000);
            assertTrue(!sv.stopped(), "Stream must remain alive during temporary underrun before EOF");

            halfSec.rewind();
            ring.writeChunk(halfSec, fmt22k);
            float eAfterUnderrun = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 12000));
            assertTrue(eInitial > 10.0f && eAfterUnderrun > 10.0f,
                    String.format("22kHz stream must resample & resume after underrun (eInitial=%.2f, eAfter=%.2f)",
                            eInitial, eAfterUnderrun));

            eng.releaseVoice(sv);
        } finally {
            cfg.embreeArtEnabled = prevArt;
            cfg.maBuiltInDspEnabled = prevDsp;
            cfg.maManualLpfCutoffHz = prevCutoff;
            eng.shutdown();
        }
    }

    private static void testThickWallGreedyMeshAndDeviceFallback() {
        // 1. 3D Greedy Meshing on solid 16x16x16 section with embedded 4x4x4 wool inlay
        byte[] grid = new byte[16 * 16 * 16];
        byte stoneVal = (byte) (AcousticCategory.STONE.ordinal() + 1);
        byte woolVal = (byte) (AcousticCategory.WOOL_SOFT.ordinal() + 1);
        java.util.Arrays.fill(grid, stoneVal);
        for (int ly = 6; ly < 10; ly++) {
            for (int lz = 6; lz < 10; lz++) {
                for (int lx = 6; lx < 10; lx++) {
                    grid[(ly << 8) | (lz << 4) | lx] = woolVal;
                }
            }
        }
        EmbreeAcousticEngine.SectionMesh mesh = EmbreeAcousticEngine.greedyMeshSolidGrid(grid, null, null, 0);
        assertTrue(mesh.boxCount() > 1 && mesh.boxCount() < 32,
                "Greedy mesh must collapse 4096 solid voxels + inlay into compact solid prisms (got " + mesh.boxCount() + ")");

        // Trace straight through the greedy-meshed solid stone wall (outside wool inlay at y=2) -> full 16m thickness!
        try (AcousticScene scGreedy = new AcousticScene(0, 0, 0, mesh.bounds(), mesh.mats(), mesh.boxCount())) {
            OcclusionMetrics m16 = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    scGreedy, -2, 2, 8, 18, 2, 8, 1.0f, false, true, AcousticCategory.AIR);
            assertTrue(m16.traversedBlocks() >= 15.5f && m16.traversedBlocks() <= 16.5f,
                    String.format("Greedy-meshed solid section must report ~16.0 traversed blocks (got %.2f)", m16.traversedBlocks()));
        }

        // 2. Cross-section touching slabs [0..16] and [16..32] -> must measure ~32.0 blocks, never drop at x=16 boundary
        float[] touchingBounds = {
                0f, 0f, -4f, 16f, 6f, 4f,
                16f, 0f, -4f, 32f, 6f, 4f
        };
        byte[] twoStone = {(byte) AcousticCategory.STONE.ordinal(), (byte) AcousticCategory.STONE.ordinal()};
        try (AcousticScene scTouching = new AcousticScene(0, 0, 0, touchingBounds, twoStone, 2)) {
            OcclusionMetrics m32 = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    scTouching, -2, 2, 0, 34, 2, 0, 1.0f, false, true, AcousticCategory.AIR);
            assertTrue(m32.traversedBlocks() >= 31.0f && m32.traversedBlocks() <= 33.0f,
                    String.format("Touching cross-section slabs must report ~32.0 blocks (got %.2f)", m32.traversedBlocks()));
        }

        // 3. Ghost / unplugged device fallback must NOT retain ghost name or trigger infinite disconnect loop
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        try {
            for (int i = 0; i < 3; i++) {
                boolean ok = eng.initialize("NonExistentGhostDevice_XYZ123");
                assertTrue(ok, "Engine must fall back gracefully on missing device");
                assertTrue(!"NonExistentGhostDevice_XYZ123".equals(eng.getActiveDeviceName()),
                        "Fallback active device must not stay set to missing device name (got '" + eng.getActiveDeviceName() + "')");
                assertTrue(!eng.isCurrentDeviceDisconnected(),
                        "Fallback device must not falsely report disconnected (would cause infinite reload loop)");
                eng.shutdown();
            }
        } finally {
            eng.shutdown();
        }
    }

    private static void testConfigRevertDefaultsAndAudioUiContract() {
        java.nio.file.Path cfgPath = java.nio.file.Path.of("config", "jing_zero_audio.properties");
        java.nio.file.Path xmlPath = java.nio.file.Path.of("config", "jing_zero.xml");
        byte[] prevCfgBytes = null;
        byte[] prevXmlBytes = null;
        boolean hadPrevCfg = java.nio.file.Files.isRegularFile(cfgPath);
        boolean hadPrevXml = java.nio.file.Files.isRegularFile(xmlPath);
        if (hadPrevCfg) {
            try {
                prevCfgBytes = java.nio.file.Files.readAllBytes(cfgPath);
            } catch (java.io.IOException ignored) {
            }
        }
        if (hadPrevXml) {
            try {
                prevXmlBytes = java.nio.file.Files.readAllBytes(xmlPath);
            } catch (java.io.IOException ignored) {
            }
        }

        JZAudioConfig cfg = JZAudioConfig.getInstance();
        try {
            // 1. Reverting via load() when config files do not exist must reset unsaved edits back to defaults
            java.nio.file.Files.deleteIfExists(cfgPath);
            java.nio.file.Files.deleteIfExists(xmlPath);
            net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig.overrideConfigPathForTest(xmlPath.toAbsolutePath().normalize());
            cfg.speakerLayout = 4;
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = true;
            cfg.maManualLpfCutoffHz = 600.0f;
            cfg.artMaxBounces = 3;
            cfg.load();
            assertTrue(cfg.speakerLayout == 0 && cfg.embreeArtEnabled && !cfg.maBuiltInDspEnabled
                            && Math.abs(cfg.maManualLpfCutoffHz - 20000.0f) < 1e-3f && cfg.artMaxBounces == 2,
                    "load() without file on disk must revert unsaved edits cleanly to defaults");

            // 2. Corrupt / NaN / out-of-range / legacy prefix properties must normalize & clamp safely
            java.nio.file.Files.createDirectories(cfgPath.getParent());
            java.nio.file.Files.writeString(cfgPath,
                    "deviceName=OpenAL Soft on Logitech Z906\n" +
                            "speakerLayout=99\n" +
                            "maManualLpfCutoffHz=NaN\n" +
                            "artMaxRange=-500\n" +
                            "artMaxBounces=99\n" +
                            "artRayCount=99\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig.overrideConfigPathForTest(xmlPath.toAbsolutePath().normalize());
            cfg.load();
            assertTrue("Logitech Z906".equals(cfg.deviceName),
                    "Legacy 'OpenAL Soft on ' prefix must normalize on load() (got '" + cfg.deviceName + "')");
            assertTrue(cfg.speakerLayout == 4, "Out-of-range speakerLayout clamps to max 4");
            assertTrue(Math.abs(cfg.maManualLpfCutoffHz - 20000.0f) < 1e-3f, "NaN cutoff falls back safely to default");
            assertTrue(Math.abs(cfg.artMaxRange - 16.0f) < 1e-3f, "Negative artMaxRange clamps to min 16");
            assertTrue(cfg.artMaxBounces == JZAudioConfig.MAX_ART_BOUNCES && cfg.artMaxBounces == 16,
                    "Out-of-range artMaxBounces clamps to peak max 16 (got " + cfg.artMaxBounces + ")");
            assertTrue(cfg.artRayCount == JZAudioConfig.MAX_ART_RAYS && cfg.artRayCount == 7,
                    "Out-of-range artRayCount clamps to peak max 7 (got " + cfg.artRayCount + ")");

            // Verify upper range clamp at 10000 blocks and lower ray clamp at 1
            java.nio.file.Files.writeString(cfgPath,
                    "artMaxRange=25000\n" +
                            "artRayCount=-5\n" +
                            "artMaxBounces=0\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.deleteIfExists(xmlPath);
            net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig.overrideConfigPathForTest(xmlPath.toAbsolutePath().normalize());
            cfg.load();
            assertTrue(Math.abs(cfg.artMaxRange - 10000.0f) < 1e-3f,
                    "Out-of-range artMaxRange clamps to peak max 10000 (got " + cfg.artMaxRange + ")");
            assertTrue(cfg.artRayCount == 1, "Negative artRayCount clamps to min 1 (got " + cfg.artRayCount + ")");
            assertTrue(cfg.artMaxBounces == 1, "Zero artMaxBounces clamps to min 1 (got " + cfg.artMaxBounces + ")");

            // 3. EmbreeAcousticEngine edge cases: null level / disabled ART / disabled occlusion without TbbExecutor coupling
            EmbreeAcousticEngine art = EmbreeAcousticEngine.getInstance();
            cfg.embreeArtEnabled = false;
            art.onConfigChanged(cfg);
            art.updateListener(null, 0.0, 64.0, 0.0);
            OcclusionMetrics occOff = art.solveSourceOcclusion(5.0, 64.0, 0.0);
            assertTrue(occOff.directGain() == 1.0f && occOff.lowPassCutoffHz() >= 19999.0f,
                    "Disabled Embree ART returns CLEAR occlusion immediately");

            cfg.embreeArtEnabled = true;
            cfg.artOcclusionEnabled = false;
            cfg.artAirAndFluidDamping = true;
            art.onConfigChanged(cfg);
            OcclusionMetrics occNoGeom = art.solveSourceOcclusion(18.0, 64.0, 0.0);
            assertTrue(occNoGeom.directGain() == 1.0f && occNoGeom.traversedBlocks() == 0.0f && occNoGeom.lowPassCutoffHz() < 20000.0f,
                    "With artOcclusionEnabled=false, solveSourceOcclusion skips wall trace while preserving air/fluid damping");

            art.clearWorldState();
            assertTrue(art.getCachedSectionCount() == 0, "clearWorldState empties acoustic section cache");

            // 4. Scrollable CyberDropdownWidget clamping & selection on small viewports (e.g. 240p GUI scale)
            List<String> manyDevices = new ArrayList<>();
            for (int d = 0; d < 18; d++) {
                manyDevices.add("Output Device #" + d);
            }
            int[] chosenIdx = {-1};
            CyberDropdownWidget drop = new CyberDropdownWidget(
                    160, 120, 260, 20, "Ses Çıkış Aygıtı", manyDevices, 0,
                    idx -> chosenIdx[0] = idx, "desc", d -> {
            });
            drop.setOpen(true);
            // Default screen height when screen==null is 360; max visible rows is <= 10 and fits within [6..screenH-6]
            drop.mouseScrolled(340.0, 150.0, -1.0);
            int scrolledOffset = drop.getPopupScrollOffset();
            assertTrue(scrolledOffset == 1, "Scrolling down open long dropdown advances scroll offset to 1 (got " + scrolledOffset + ")");
            // Click first visible popup row (below = 120 + 20 + 2 = 142, row 0 -> 142..160)
            assertTrue(drop.mouseClicked(340.0, 148.0, 0), "Clicking visible row inside open dropdown succeeds");
            assertTrue(chosenIdx[0] == 1 && !drop.isOpen(),
                    "Clicking row 0 after 1-row scroll selects index 1 and closes popup (got " + chosenIdx[0] + ")");

            // 5. Verify audio/ART classes carry no TbbExecutor / TbbArena coupling & JZAudioSettingsScreen uses JZVideoPalette + directionalAudio + live hover fix
            java.nio.file.Path screenSrc = java.nio.file.Path.of("src", "main", "java", "net", "chiretallyn", "jing_zero", "ui", "audio", "JZAudioSettingsScreen.java");
            java.nio.file.Path engineSrc = java.nio.file.Path.of("src", "main", "java", "net", "chiretallyn", "jing_zero", "audio", "acoustic", "EmbreeAcousticEngine.java");
            if (java.nio.file.Files.isRegularFile(screenSrc) && java.nio.file.Files.isRegularFile(engineSrc)) {
                String screenText = java.nio.file.Files.readString(screenSrc);
                String engineText = java.nio.file.Files.readString(engineSrc);
                assertTrue(screenText.contains("JZVideoPalette") && screenText.contains("options.directionalAudio()")
                                && screenText.contains("options.showSubtitles()") && screenText.contains("SoundSource.values()")
                                && screenText.contains("JZRichTooltipRenderer.updateHoverFromWidgets")
                                && screenText.contains("captureVanillaSoundSnapshot")
                                && screenText.contains("JZLocale.tr"),
                        "JZAudioSettingsScreen must use JZVideoPalette, vanilla SoundSource/subtitles/directionalAudio, snapshot revert & hover fix");
                assertTrue(!engineText.contains("TbbExecutor") && !engineText.contains("TbbTaskArena"),
                        "EmbreeAcousticEngine must not carry extra TbbExecutor/TbbTaskArena coupling");
            }
        } catch (java.io.IOException ioe) {
            throw new AssertionError("IO error in config/UI contract test", ioe);
        } finally {
            cfg.resetToDefaults();
            try {
                if (hadPrevXml && prevXmlBytes != null) {
                    java.nio.file.Files.write(xmlPath, prevXmlBytes);
                } else {
                    java.nio.file.Files.deleteIfExists(xmlPath);
                }
                net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig.overrideConfigPathForTest(null);
                if (hadPrevCfg && prevCfgBytes != null) {
                    java.nio.file.Files.write(cfgPath, prevCfgBytes);
                    cfg.load();
                } else {
                    java.nio.file.Files.deleteIfExists(cfgPath);
                    if (hadPrevXml) {
                        cfg.load();
                    }
                }
            } catch (java.io.IOException ignored) {
            }
        }
    }

    // -------------------------------------------------------------------------
    // NEW PEAK ENGINE VERIFICATION TESTS
    // -------------------------------------------------------------------------

    private static void testPeakArtLimitsAndDiffraction() {
        // 1. Reflective Metal chamber traced at exact peak ceilings: 7 rays x 16 bounces x 10,000 blocks
        RoomMesh metalRoom = buildBoxRoomMesh(-6, 0, -6, 6, 8, 6, (byte) AcousticCategory.METAL.ordinal());
        RoomMesh woolRoom = buildBoxRoomMesh(-6, 0, -6, 6, 8, 6, (byte) AcousticCategory.WOOL_SOFT.ordinal());

        // 2. Massive canyon box [-5500..+5500]^3 (max corner diagonal = 9526 blocks < 10000 ceiling)
        //    so ALL 7 diagonal Fibonacci rays hit walls at 6000..9526 blocks!
        RoomMesh canyon10k = buildBoxRoomMesh(-5500, -5500, -5500, 5500, 5500, 5500, (byte) AcousticCategory.STONE.ordinal());

        try (AcousticScene sMetal = new AcousticScene(0, 0, 0, metalRoom.bounds, metalRoom.mats, metalRoom.count);
             AcousticScene sWool = new AcousticScene(0, 0, 0, woolRoom.bounds, woolRoom.mats, woolRoom.count);
             AcousticScene sCanyon = new AcousticScene(0, 0, 0, canyon10k.bounds, canyon10k.mats, canyon10k.count)) {

            EnvironmentMetrics mMetal = EmbreeAcousticRayTracer.traceEnvironment(
                    sMetal, 0.0, 2.0, 0.0,
                    JZAudioConfig.MAX_ART_RAYS, JZAudioConfig.MAX_ART_BOUNCES, JZAudioConfig.MAX_ART_RANGE,
                    false, AcousticCategory.AIR);
            EnvironmentMetrics mWool = EmbreeAcousticRayTracer.traceEnvironment(
                    sWool, 0.0, 2.0, 0.0,
                    JZAudioConfig.MAX_ART_RAYS, JZAudioConfig.MAX_ART_BOUNCES, JZAudioConfig.MAX_ART_RANGE,
                    false, AcousticCategory.AIR);
            EnvironmentMetrics mCanyon = EmbreeAcousticRayTracer.traceEnvironment(
                    sCanyon, 0.0, 0.0, 0.0,
                    JZAudioConfig.MAX_ART_RAYS, 1, JZAudioConfig.MAX_ART_RANGE,
                    false, AcousticCategory.AIR);

            assertTrue(mMetal.maxBounceReached() == 16,
                    "Reflective Metal room must reach full 16 bounces (got " + mMetal.maxBounceReached() + ")");
            assertTrue(mMetal.totalRaySegments() == 7 * 16,
                    "7 rays x 16 bounces in closed Metal room must execute 112 segments (got " + mMetal.totalRaySegments() + ")");
            assertTrue(mMetal.dominantSurface() == AcousticCategory.METAL && mMetal.materialPeakGainDb() > 2.0f,
                    "Metal chamber must report metallic peak coloring (peak=" + mMetal.materialPeakGainDb() + " dB)");
            assertTrue(mWool.materialPeakGainDb() < -1.0f && mMetal.estimatedRt60Seconds() > mWool.estimatedRt60Seconds() * 3.0f,
                    "7-ray/16-bounce trace must preserve Metal >> Wool RT60 and negative Wool peak coloring");
            assertTrue(mCanyon.enclosureFactor() > 0.99f && mCanyon.meanFreePathBlocks() > 5500.0f
                            && mCanyon.earlyDelayMs() >= 400.0f,
                    String.format("10,000-block canyon must hit all 7 walls at >5500 blocks & trigger long echo (enc=%.2f, mfp=%.1f, delay=%.1fms)",
                            mCanyon.enclosureFactor(), mCanyon.meanFreePathBlocks(), mCanyon.earlyDelayMs()));
        }

        // 3. 7-Ray Hexagonal Fresnel Edge Diffraction: narrow 1-block-deep pillar blocks center ray while outer rays pass clear!
        float[] pillarBounds = {-0.5f, 0.0f, -0.12f, 0.5f, 6.0f, 0.12f};
        float[] fullWallBounds = {-0.5f, 0.0f, -5.0f, 0.5f, 6.0f, 5.0f};
        byte[] stoneMat = {(byte) AcousticCategory.STONE.ordinal()};
        try (AcousticScene sPillar = new AcousticScene(0, 0, 0, pillarBounds, stoneMat, 1);
             AcousticScene sWall = new AcousticScene(0, 0, 0, fullWallBounds, stoneMat, 1)) {
            OcclusionMetrics diff = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sPillar, -4, 2, 0, 4, 2, 0, 1.0f, false, true, AcousticCategory.AIR, 7);
            OcclusionMetrics full = EmbreeAcousticRayTracer.traceDirectOcclusion(
                    sWall, -4, 2, 0, 4, 2, 0, 1.0f, false, true, AcousticCategory.AIR, 7);
            assertTrue(diff.diffractionFactor() > 0.25f,
                    "Narrow pillar must trigger hexagonal Fresnel diffraction around edges (got " + diff.diffractionFactor() + ")");
            assertTrue(diff.directGain() > full.directGain() * 1.5f && diff.lowPassCutoffHz() > full.lowPassCutoffHz() * 1.8f,
                    String.format("Diffracted pillar path must pass louder & brighter than sealed wall (diff=%.3f/%.0fHz vs wall=%.3f/%.0fHz)",
                            diff.directGain(), diff.lowPassCutoffHz(), full.directGain(), full.lowPassCutoffHz()));
        }
    }

    private static void testBinauralHrtfPhysicsAndAudioGraph() {
        // 1. Mathematical verification of Woodworth ITD, Brown-Duda Head-Shadow, and Elevation Pinna Notch
        MiniaudioBinauralHrtf.HrtfCues rightCues = MiniaudioBinauralHrtf.computeCues(
                0, 0, 0, 0, 0, -1, 0, 1, 0, 5, 0, 0, 48000);
        MiniaudioBinauralHrtf.HrtfCues leftCues = MiniaudioBinauralHrtf.computeCues(
                0, 0, 0, 0, 0, -1, 0, 1, 0, -5, 0, 0, 48000);
        MiniaudioBinauralHrtf.HrtfCues aboveCues = MiniaudioBinauralHrtf.computeCues(
                0, 0, 0, 0, 0, -1, 0, 1, 0, 0, 5, -1, 48000);
        MiniaudioBinauralHrtf.HrtfCues belowCues = MiniaudioBinauralHrtf.computeCues(
                0, 0, 0, 0, 0, -1, 0, 1, 0, 0, -5, -1, 48000);

        assertTrue(rightCues.itdSeconds() > 0.00055f && rightCues.itdSeconds() < 0.00075f,
                "90-deg Right source Woodworth ITD must be ~0.66ms (got " + rightCues.itdSeconds() + "s)");
        assertTrue(Math.abs(rightCues.itdSeconds() + leftCues.itdSeconds()) < 1e-6f,
                "Left and Right ITDs must be exact antisymmetric mirrors");
        assertTrue(aboveCues.pinnaNotchFreqHz() > belowCues.pinnaNotchFreqHz() + 3000.0,
                "Overhead pinna notch must shift sharply higher than below (above="
                        + aboveCues.pinnaNotchFreqHz() + "Hz vs below=" + belowCues.pinnaNotchFreqHz() + "Hz)");

        // 2. Live Stereo 2.0 Miniaudio HRTF node subgraph frequency-dependent head shadow test!
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevHrtf = cfg.maHrtfEnabled;
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevDsp = cfg.maBuiltInDspEnabled;
        try {
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = false;
            cfg.maSpatializationEnabled = true;
            cfg.maHrtfEnabled = true;

            assertTrue(eng.initializeOffline(2, 48000), "Stereo 2.0 offline engine ready for HRTF");
            eng.setListenerPosition(0f, 0f, 0f);
            eng.setListenerOrientation(0f, 0f, -1f, 0f, 1f, 0f);

            // Place 5 kHz HF tone vs 250 Hz LF tone at 45 deg Front-Right (both ears receive VBAP, HRTF adds HF shadow on Left ear)
            MiniaudioSoundBuffer toneHf = createMonoSineBuffer(48000, 6000, 5000.0);
            MiniaudioSoundBuffer toneLf = createMonoSineBuffer(48000, 6000, 250.0);

            MiniaudioVoice vHf = eng.acquireVoice(false);
            vHf.linearAttenuation(24.0f);
            vHf.setPosition(3.0f, 0.0f, -2.0f);
            vHf.attachStaticBuffer(toneHf);
            assertTrue(vHf.isHrtfActive(), "Stereo voice with maHrtfEnabled=true must instantiate native HRTF subgraph");
            vHf.play();
            eng.tick();
            float[] eHf = renderAndMeasureChannelEnergies(eng, 2, 3072);
            eng.releaseVoice(vHf);

            MiniaudioVoice vLf = eng.acquireVoice(false);
            vLf.linearAttenuation(24.0f);
            vLf.setPosition(3.0f, 0.0f, -2.0f);
            vLf.attachStaticBuffer(toneLf);
            vLf.play();
            eng.tick();
            float[] eLf = renderAndMeasureChannelEnergies(eng, 2, 3072);
            eng.releaseVoice(vLf);

            toneHf.release();
            toneLf.release();

            float ratioHf = eHf[1] / Math.max(1e-6f, eHf[0]);
            float ratioLf = eLf[1] / Math.max(1e-6f, eLf[0]);
            assertTrue(ratioHf > ratioLf * 2.0f,
                    String.format("Brown-Duda HRTF must shadow 5kHz HF far stronger on contralateral Left ear than 250Hz LF (R/L HF=%.2f vs LF=%.2f)",
                            ratioHf, ratioLf));
        } finally {
            cfg.maHrtfEnabled = prevHrtf;
            cfg.embreeArtEnabled = prevArt;
            cfg.maBuiltInDspEnabled = prevDsp;
            eng.shutdown();
        }
    }

    private static void testFullMiniaudioDspConesGroupsAndLimiter() {
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevDsp = cfg.maBuiltInDspEnabled;
        boolean prevEq = cfg.maMaterialEqEnabled;
        boolean prevLim = cfg.maMasterLimiterEnabled;
        boolean prevCone = cfg.maSoundConesEnabled;
        float prevHpf = cfg.maManualHpfCutoffHz;
        float prevLoEq = cfg.maEqLowGainDb;
        float prevListenerOuter = cfg.maListenerConeOuterGain;

        try {
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = true;
            cfg.maMaterialEqEnabled = true;
            cfg.maMasterLimiterEnabled = true;
            cfg.maSoundConesEnabled = true;
            cfg.maListenerConeOuterGain = 0.30f;
            cfg.maManualDelayWet = 0.0f;
            cfg.maManualReverbWet = 0.0f;
            cfg.maManualLpfCutoffHz = 20000.0f;
            cfg.maManualHpfCutoffHz = 20.0f;
            cfg.maEqLowGainDb = 0.0f;
            cfg.maEqMidGainDb = 0.0f;
            cfg.maEqHighGainDb = 0.0f;

            assertTrue(eng.initializeOffline(2, 48000), "2ch engine initialized for full DSP rack check");
            assertTrue(eng.getBusRack() != null && eng.getBusRack().getDelayTapCount() == 5,
                    "Acoustic bus rack must expose 5-tap early reflection & canyon echo bank");
            assertTrue(eng.getActiveCategoryGroupCount() == MiniaudioAudioEngine.CategoryBus.values().length,
                    "All 10 native ma_sound_group category buses must initialize cleanly");
            eng.setCategoryBusVolume(MiniaudioAudioEngine.CategoryBus.BLOCKS, 0.85f);

            eng.setListenerPosition(0f, 0f, 0f);
            eng.setListenerOrientation(0f, 0f, -1f, 0f, 1f, 0f);

            // 1. Master HPF (ma_hpf_node) must attenuate 100 Hz bass sharply when raised to 650 Hz
            MiniaudioSoundBuffer bass100 = createMonoSineBuffer(48000, 12000, 100.0);
            MiniaudioVoice vBass = eng.acquireVoice(false);
            vBass.linearAttenuation(24.0f);
            vBass.setPosition(0f, 0f, -2f);
            vBass.attachStaticBuffer(bass100);
            vBass.play();
            eng.tick();
            renderAndMeasureChannelEnergies(eng, 2, 512);
            float bassFlat = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));

            cfg.maManualHpfCutoffHz = 650.0f;
            eng.tick();
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float bassCut = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            assertTrue(bassFlat > bassCut * 8.0f,
                    String.format("ma_hpf_node at 650Hz must attenuate 100Hz bass >8x (flat=%.4f vs cut=%.4f)", bassFlat, bassCut));
            eng.releaseVoice(vBass);

            // 2. Master Low Shelf EQ (ma_loshelf_node) +10dB vs -10dB on 100 Hz bass
            cfg.maManualHpfCutoffHz = 20.0f;
            cfg.maEqLowGainDb = 10.0f;
            eng.tick();
            MiniaudioVoice vEqBoost = eng.acquireVoice(false);
            vEqBoost.linearAttenuation(24.0f);
            vEqBoost.setPosition(0f, 0f, -2f);
            vEqBoost.attachStaticBuffer(bass100);
            vEqBoost.play();
            eng.tick();
            renderAndMeasureChannelEnergies(eng, 2, 512);
            float eBoost = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));

            cfg.maEqLowGainDb = -10.0f;
            eng.tick();
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float eDip = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            assertTrue(eBoost > eDip * 4.0f,
                    String.format("ma_loshelf_node +10dB vs -10dB must shift 100Hz energy >4x (boost=%.4f vs dip=%.4f)", eBoost, eDip));
            eng.releaseVoice(vEqBoost);
            bass100.release();
            cfg.maEqLowGainDb = 0.0f;
            eng.tick();

            // 3. Directional Sound Cone (ma_sound_set_cone) + Listener Cone (ma_engine_listener_set_cone)
            MiniaudioSoundBuffer tone1k = createMonoSineBuffer(48000, 8000, 1000.0);

            MiniaudioVoice vFacingUs = eng.acquireVoice(false);
            vFacingUs.linearAttenuation(24.0f);
            vFacingUs.setPosition(0f, 0f, -3f);
            vFacingUs.setDirectionalCone(0f, 0f, 1f, 50f, 110f, 0.12f); // Pointing straight at listener (+Z)
            vFacingUs.attachStaticBuffer(tone1k);
            vFacingUs.play();
            eng.tick();
            float eFrontCone = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vFacingUs);

            MiniaudioVoice vFacingAway = eng.acquireVoice(false);
            vFacingAway.linearAttenuation(24.0f);
            vFacingAway.setPosition(0f, 0f, -3f);
            vFacingAway.setDirectionalCone(0f, 0f, -1f, 50f, 110f, 0.12f); // Pointing away from listener (-Z)
            vFacingAway.attachStaticBuffer(tone1k);
            vFacingAway.play();
            eng.tick();
            float eBackCone = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vFacingAway);

            assertTrue(eFrontCone > eBackCone * 10.0f,
                    String.format("Directional ma_sound_set_cone facing toward listener must exceed facing away >10x (toward=%.4f vs away=%.4f)",
                            eFrontCone, eBackCone));

            // Listener cone check: source in front (-Z) vs directly behind (+Z)
            MiniaudioVoice vAhead = eng.acquireVoice(false);
            vAhead.linearAttenuation(24.0f);
            vAhead.setPosition(0f, 0f, -3f);
            vAhead.attachStaticBuffer(tone1k);
            vAhead.play();
            eng.tick();
            float eAhead = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vAhead);

            MiniaudioVoice vBehind = eng.acquireVoice(false);
            vBehind.linearAttenuation(24.0f);
            vBehind.setPosition(0f, 0f, 3f);
            vBehind.attachStaticBuffer(tone1k);
            vBehind.play();
            eng.tick();
            float eBehind = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vBehind);
            assertTrue(eAhead > eBehind * 2.0f,
                    String.format("Listener pinna cone must attenuate rear source cleanly (ahead=%.4f vs behind=%.4f)", eAhead, eBehind));

            // 4. Master True-Peak Soft-Knee Limiter (onProcess): 4 hot full-scale voices must stay <= 0.995f
            MiniaudioSoundBuffer hotSine = createMonoSineBuffer(48000, 6000, 440.0);
            List<MiniaudioVoice> hotVoices = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                MiniaudioVoice hv = eng.acquireVoice(false);
                hv.setRelative(true);
                hv.disableAttenuation();
                hv.setVolume(2.0f);
                hv.attachStaticBuffer(hotSine);
                hv.play();
                hotVoices.add(hv);
            }
            float maxAbsSample = 0.0f;
            try (Arena a = TbbArena.ofConfined()) {
                MemorySegment pcm = a.allocate(2048L * 2L * Float.BYTES, 16L);
                long read = eng.readOfflineFrames(pcm, 2048);
                for (long s = 0; s < read * 2L; s++) {
                    float val = pcm.getAtIndex(ValueLayout.JAVA_FLOAT, s);
                    assertTrue(!Float.isNaN(val) && !Float.isInfinite(val), "Limiter output must never contain NaN/Inf");
                    maxAbsSample = Math.max(maxAbsSample, Math.abs(val));
                }
            }
            for (MiniaudioVoice hv : hotVoices) eng.releaseVoice(hv);
            hotSine.release();
            tone1k.release();

            assertTrue(maxAbsSample > 0.85f && maxAbsSample <= 0.995f,
                    "Master soft-knee limiter must bound 4x hot overload cleanly <= 0.995 (got peak=" + maxAbsSample + ")");
            assertTrue(eng.getLimiterEngagedSamples() > 0L, "Master soft-knee limiter engagement counter must increment");
        } finally {
            cfg.embreeArtEnabled = prevArt;
            cfg.maBuiltInDspEnabled = prevDsp;
            cfg.maMaterialEqEnabled = prevEq;
            cfg.maMasterLimiterEnabled = prevLim;
            cfg.maSoundConesEnabled = prevCone;
            cfg.maManualHpfCutoffHz = prevHpf;
            cfg.maEqLowGainDb = prevLoEq;
            cfg.maListenerConeOuterGain = prevListenerOuter;
            eng.shutdown();
        }
    }

    private static void testResourceManagerDecoderAndLtrim() {
        // 1. Build a valid in-memory 44-byte RIFF/WAVE file (16-bit mono 48kHz, 1200 frames sine) and decode asynchronously via ma_decoder!
        int sr = 48000;
        int frames = 1200;
        int dataBytes = frames * 2;
        ByteBuffer wav = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put(new byte[]{'R', 'I', 'F', 'F'});
        wav.putInt(36 + dataBytes);
        wav.put(new byte[]{'W', 'A', 'V', 'E'});
        wav.put(new byte[]{'f', 'm', 't', ' '});
        wav.putInt(16); // PCM chunk size
        wav.putShort((short) 1); // PCM format
        wav.putShort((short) 1); // mono
        wav.putInt(sr);
        wav.putInt(sr * 2); // byte rate
        wav.putShort((short) 2); // block align
        wav.putShort((short) 16); // bits per sample
        wav.put(new byte[]{'d', 'a', 't', 'a'});
        wav.putInt(dataBytes);
        for (int i = 0; i < frames; i++) {
            wav.putShort((short) Math.round(Math.sin(2.0 * Math.PI * 880.0 * i / sr) * 18000.0));
        }

        MiniaudioSoundBuffer decoded = MiniaudioResourceManager.decodeMemoryAsync(wav.array(), 1, sr).join();
        assertTrue(decoded != null && decoded.getFrameCount() == frames && decoded.getSampleRate() == sr,
                "Native ma_decoder_init_memory must decode in-memory WAV cleanly (frames="
                        + (decoded != null ? decoded.getFrameCount() : -1) + ")");

        // 2. Register into engine's native ma_resource_manager and verify ma_ltrim_node init/uninit
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        try {
            assertTrue(eng.initializeOffline(2, 48000), "Offline engine initialized with ma_resource_manager");
            MiniaudioResourceManager rm = eng.getResourceManager();
            assertTrue(rm != null && rm.isReady(), "Native ma_resource_manager must be attached and ready");
            assertTrue(rm.registerDecodedBuffer("jing_zero:test_wav_880hz", decoded),
                    "ma_resource_manager_register_decoded_data must register off-heap PCM buffer");
            assertTrue(rm.getRegisteredCount() >= 1, "Resource manager tracks registered key");
            rm.unregisterBuffer("jing_zero:test_wav_880hz");
            assertTrue(rm.getRegisteredCount() == 0, "Resource manager unregisters key cleanly");

            try (Arena tmp = TbbArena.ofConfined()) {
                MemorySegment ltrim = MiniaudioResourceManager.createLeadingSilenceTrimmer(
                        tmp, eng.getNodeGraphPtr(), 2, 0.005f);
                assertTrue(ltrim != null, "ma_ltrim_node must initialize cleanly on engine node graph");
                Miniaudio.ma_ltrim_node_uninit(ltrim, MemorySegment.NULL);
            }
        } finally {
            decoded.release();
            eng.shutdown();
        }
    }

    private static void testMklDftiConvolutionAndVmlAirAbsorption() {
        assertTrue(MklAcousticDsp.isMklVmlAvailable(), "Intel oneMKL VML must be loaded and available");
        assertTrue(MklAcousticDsp.isMklDftiAvailable(), "Intel oneMKL DFTI 1D FFT must initialize natively");

        // 1. VML batch ISO 9613-1 atmospheric attenuation from 0m to 10,000m
        float[] dists = {0.0f, 50.0f, 500.0f, 5000.0f, 10000.0f};
        float[] low = new float[dists.length];
        float[] mid = new float[dists.length];
        float[] high = new float[dists.length];
        MklAcousticDsp.computeAirAbsorptionBatch(dists, low, mid, high, dists.length);

        assertTrue(Math.abs(low[0] - 1.0f) < 1e-5f && Math.abs(high[0] - 1.0f) < 1e-5f,
                "0m air transmission must equal 1.0");
        for (int i = 1; i < dists.length; i++) {
            assertTrue(low[i] < low[i - 1] && mid[i] < mid[i - 1] && high[i] < high[i - 1],
                    "Air transmission must strictly decay monotonically up to 10,000m");
            assertTrue(high[i] < mid[i] && mid[i] < low[i],
                    "High frequencies must attenuate faster than Mid and Low in air");
        }
        assertTrue(MklAcousticDsp.computeAirCutoffHz(10000.0f) < 900.0f
                        && MklAcousticDsp.computeAirCutoffHz(100.0f) > MklAcousticDsp.computeAirCutoffHz(1000.0f),
                "ISO 9613-1 atmospheric cutoff must roll off progressively to 10,000 blocks");

        // 2. Native MKL DFTI Overlap-Add FFT Convolution vs Exact Time-Domain Direct Convolution
        float[] sig = new float[192];
        for (int i = 0; i < sig.length; i++) {
            sig[i] = (float) (Math.sin(0.17 * i) * 0.6 + Math.cos(0.43 * i) * 0.4);
        }
        float[] ir = MklAcousticDsp.synthesizeRoomImpulseResponse(
                new float[]{0.002f, 0.005f, 0.011f},
                new float[]{0.8f, 0.5f, 0.3f},
                new float[]{0.7f, 0.4f, 0.2f},
                new float[]{0.5f, 0.2f, 0.1f},
                3, 0.65f, 0.45f, 8000, 96);
        assertTrue(Math.abs(ir[0] - 1.0f) < 1e-5f, "Synthesized RIR must start with unity direct impulse");

        float[] fftConv = MklAcousticDsp.convolve(sig, ir);
        int expectedLen = sig.length + ir.length - 1;
        assertTrue(fftConv.length == expectedLen, "FFT convolution length must equal len(x)+len(h)-1");

        float maxErr = 0.0f;
        for (int n = 0; n < expectedLen; n++) {
            double ref = 0.0;
            int kMin = Math.max(0, n - ir.length + 1);
            int kMax = Math.min(sig.length - 1, n);
            for (int k = kMin; k <= kMax; k++) {
                ref += sig[k] * ir[n - k];
            }
            float err = (float) Math.abs(fftConv[n] - ref);
            if (err > maxErr) maxErr = err;
        }
        assertTrue(maxErr < 1e-4f,
                "Intel oneMKL DFTI FFT convolution must match direct time-domain convolution within 1e-4 (maxErr=" + maxErr + ")");
    }

    private static void testBinauralHrtfItdLagAndLiveHotAttach() {
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevHrtf = cfg.maHrtfEnabled;
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevDsp = cfg.maBuiltInDspEnabled;
        boolean prevLim = cfg.maMasterLimiterEnabled;
        try {
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = false;
            cfg.maSpatializationEnabled = true;
            cfg.maMasterLimiterEnabled = false;
            cfg.maHrtfEnabled = true;

            assertTrue(eng.initializeOffline(2, 48000), "Stereo 2.0 offline engine ready for ITD lag proof");
            eng.setListenerPosition(0f, 0f, 0f);
            eng.setListenerOrientation(0f, 0f, -1f, 0f, 1f, 0f);

            // Broadband pulse burst at 45 deg Front-Right -> both ears get signal, Left ear delayed by Woodworth ITD!
            int frames = 4096;
            ByteBuffer pulse = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < frames; i++) {
                double env = (i >= 200 && i < 260) ? Math.sin(Math.PI * (i - 200) / 60.0) : 0.0;
                short s = (short) Math.round(env * Math.sin(2.0 * Math.PI * 1000.0 * i / 48000.0) * 24000.0);
                pulse.putShort(s);
            }
            pulse.flip();
            MiniaudioSoundBuffer pulseBuf = MiniaudioSoundBuffer.create(pulse, new AudioFormat(48000, 16, 1, true, false));

            MiniaudioVoice v = eng.acquireVoice(false);
            v.linearAttenuation(24.0f);
            v.setPosition(3.5f, 0.0f, -3.5f); // 45 deg Front-Right -> expected ITD ~0.38ms (~18 samples at 48kHz)
            v.attachStaticBuffer(pulseBuf);
            assertTrue(v.isHrtfActive(), "HRTF chain active on stereo voice");
            v.play();
            eng.tick();

            int captureFrames = 1024;
            float[] left = new float[captureFrames];
            float[] right = new float[captureFrames];
            try (Arena a = TbbArena.ofConfined()) {
                int chunk = 256;
                MemorySegment pcm = a.allocate((long) chunk * 2L * Float.BYTES, 16L);
                int offset = 0;
                while (offset < captureFrames) {
                    long read = eng.readOfflineFrames(pcm, Math.min(chunk, captureFrames - offset));
                    if (read <= 0) break;
                    for (int f = 0; f < (int) read; f++) {
                        left[offset + f] = pcm.getAtIndex(ValueLayout.JAVA_FLOAT, (long) f * 2L);
                        right[offset + f] = pcm.getAtIndex(ValueLayout.JAVA_FLOAT, (long) f * 2L + 1L);
                    }
                    offset += (int) read;
                }
            }
            // Cross-correlate Left(t + lag) with Right(t) for lag in [0..60] to measure exact Left-ear delay in samples!
            int bestLag = 0;
            double bestCorr = -Double.MAX_VALUE;
            for (int lag = 0; lag <= 60; lag++) {
                double sum = 0.0;
                for (int i = 0; i < captureFrames - lag; i++) {
                    sum += (double) left[i + lag] * right[i];
                }
                if (sum > bestCorr) {
                    bestCorr = sum;
                    bestLag = lag;
                }
            }
            assertTrue(bestLag >= 12 && bestLag <= 28,
                    "45-deg Right source must produce genuine Woodworth ITD Left-ear lag of ~18 samples at 48kHz (measured lag="
                            + bestLag + " samples, bestCorr=" + bestCorr
                            + ", leftPeakIdx=" + argMaxAbs(left) + ", rightPeakIdx=" + argMaxAbs(right)
                            + ", leftMax=" + maxAbs(left) + ", rightMax=" + maxAbs(right) + ")");
            eng.releaseVoice(v);

            // Verify live mid-playback HRTF hot-attach when toggling maHrtfEnabled false -> true!
            cfg.maHrtfEnabled = false;
            MiniaudioVoice vHot = eng.acquireVoice(false);
            vHot.linearAttenuation(24.0f);
            vHot.setPosition(3.0f, 0.0f, -2.0f);
            vHot.attachStaticBuffer(pulseBuf);
            assertTrue(!vHot.isHrtfActive(), "Voice starts without HRTF when maHrtfEnabled=false");
            vHot.play();

            cfg.maHrtfEnabled = true;
            eng.onConfigChanged(cfg);
            assertTrue(vHot.isHrtfActive(), "Toggling maHrtfEnabled false -> true must hot-attach HRTF chain live");
            renderAndMeasureChannelEnergies(eng, 2, 512);
            eng.releaseVoice(vHot);
            pulseBuf.release();
        } finally {
            cfg.maHrtfEnabled = prevHrtf;
            cfg.embreeArtEnabled = prevArt;
            cfg.maBuiltInDspEnabled = prevDsp;
            cfg.maMasterLimiterEnabled = prevLim;
            eng.shutdown();
        }
    }

    private static void testCategoryGroupsLtrimAndAutoResourceManager() {
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevDsp = cfg.maBuiltInDspEnabled;
        try {
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = false;

            assertTrue(eng.initializeOffline(2, 48000), "Offline engine initialized for category group & ltrim checks");
            MiniaudioResourceManager rm = eng.getResourceManager();
            assertTrue(rm != null && rm.isReady(), "ResourceManager ready");
            int baseReg = rm.getRegisteredCount();

            // 1. Auto-registration into MiniaudioResourceManager on MiniaudioSoundBuffer.create() and unregister on release()
            MiniaudioSoundBuffer tone = createMonoSineBuffer(48000, 9600, 500.0);
            assertTrue(rm.getRegisteredCount() == baseReg + 1,
                    "MiniaudioSoundBuffer.create() must auto-register PCM into native ma_resource_manager");

            // 2. Live ma_sound_group CategoryBus isolation: muting BLOCKS silences BLOCKS voice while PLAYERS stays loud!
            MiniaudioVoice vBlocks = eng.acquireVoice(false);
            vBlocks.setRelative(true);
            vBlocks.disableAttenuation();
            vBlocks.setCategoryBus(MiniaudioAudioEngine.CategoryBus.BLOCKS);
            vBlocks.attachStaticBuffer(tone);
            vBlocks.play();
            eng.setCategoryBusVolume(MiniaudioAudioEngine.CategoryBus.BLOCKS, 0.0f);
            float mutedBlocksE = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vBlocks);

            MiniaudioVoice vPlayers = eng.acquireVoice(false);
            vPlayers.setRelative(true);
            vPlayers.disableAttenuation();
            vPlayers.setCategoryBus(MiniaudioAudioEngine.CategoryBus.PLAYERS);
            vPlayers.attachStaticBuffer(tone);
            vPlayers.play();
            float activePlayersE = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 2048));
            eng.releaseVoice(vPlayers);
            eng.setCategoryBusVolume(MiniaudioAudioEngine.CategoryBus.BLOCKS, 1.0f);

            assertTrue(mutedBlocksE < 1e-4f && activePlayersE > 10.0f,
                    String.format("Live ma_sound_group routing must isolate muted BLOCKS (%.6f) from active PLAYERS (%.2f)",
                            mutedBlocksE, activePlayersE));

            tone.release();
            assertTrue(rm.getRegisteredCount() == baseReg,
                    "MiniaudioSoundBuffer.release() must auto-unregister PCM key from ma_resource_manager");

            // Drain master 20Hz HPF transient ringdown from previous voices before checking ma_ltrim_node
            renderAndMeasureChannelEnergies(eng, 2, 4096);

            // 3. Native ma_ltrim_node leading-silence trimming verification (1200 zero frames + 2000 active frames)
            int leadZeros = 1200;
            int totalFrames = leadZeros + 2400;
            ByteBuffer padded = ByteBuffer.allocate(totalFrames * 2).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < leadZeros; i++) padded.putShort((short) 0);
            for (int i = 0; i < 2400; i++) {
                padded.putShort((short) Math.round(Math.sin(2.0 * Math.PI * 600.0 * i / 48000.0) * 20000.0));
            }
            padded.flip();
            MiniaudioSoundBuffer paddedBuf = MiniaudioSoundBuffer.create(padded, new AudioFormat(48000, 16, 1, true, false));

            MiniaudioVoice vUntrimmed = eng.acquireVoice(false);
            vUntrimmed.setRelative(true);
            vUntrimmed.disableAttenuation();
            vUntrimmed.attachStaticBuffer(paddedBuf);
            vUntrimmed.play();
            float untrimmedHeadE = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 512));
            eng.releaseVoice(vUntrimmed);

            MiniaudioVoice vTrimmed = eng.acquireVoice(false);
            vTrimmed.setRelative(true);
            vTrimmed.disableAttenuation();
            vTrimmed.setTrimLeadingSilence(true, 0.01f);
            vTrimmed.attachStaticBuffer(paddedBuf);
            vTrimmed.play();
            float trimmedHeadE = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 512));
            eng.releaseVoice(vTrimmed);
            paddedBuf.release();

            assertTrue(untrimmedHeadE < 1e-5f && trimmedHeadE > 1.0f,
                    String.format("ma_ltrim_node must strip 1200 leading silent frames (untrimmed=%.6f vs trimmed=%.3f)",
                            untrimmedHeadE, trimmedHeadE));
        } finally {
            cfg.embreeArtEnabled = prevArt;
            cfg.maBuiltInDspEnabled = prevDsp;
            eng.shutdown();
        }
    }

    private static void testFluidImmersionAndRangeInvariants() {
        // 1. Live Underwater (420 Hz BPF + 1482 m/s) & Under-Lava (210 Hz BPF + 2200 m/s) transitions
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        EmbreeAcousticEngine art = EmbreeAcousticEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevFluid = cfg.artAirAndFluidDamping;
        try {
            cfg.embreeArtEnabled = true;
            cfg.artAirAndFluidDamping = true;
            art.clearWorldState();

            assertTrue(eng.initializeOffline(2, 48000), "Offline engine initialized for fluid resonance test");
            MiniaudioAcousticBusRack rack = eng.getBusRack();
            assertTrue(rack != null, "Bus rack present");

            art.setListenerFluidState(AcousticCategory.LIQUID_WATER);
            eng.tick();
            assertTrue(Math.abs(eng.getAppliedSpeedOfSound() - 1482.0f) < 1.0f,
                    "Underwater must set dynamic speed of sound to 1482 m/s (got " + eng.getAppliedSpeedOfSound() + ")");
            assertTrue(Math.abs(rack.getAppliedFluidBpfFreqHz() - 420.0f) < 1.0f && rack.getAppliedFluidGain() > 0.20f,
                    "Underwater must engage 420 Hz ma_bpf_node cavity resonance");

            art.setListenerFluidState(AcousticCategory.LIQUID_LAVA);
            eng.tick();
            assertTrue(Math.abs(eng.getAppliedSpeedOfSound() - 2200.0f) < 1.0f,
                    "Under-lava must set dynamic speed of sound to 2200 m/s (got " + eng.getAppliedSpeedOfSound() + ")");
            assertTrue(Math.abs(rack.getAppliedFluidBpfFreqHz() - 210.0f) < 1.0f && rack.getAppliedFluidGain() > 0.30f,
                    "Under-lava must engage 210 Hz ma_bpf_node cavity resonance");

            cfg.artAirAndFluidDamping = false;
            eng.tick();
            assertTrue(Math.abs(eng.getAppliedSpeedOfSound() - 343.0f) < 1.0f && rack.getAppliedFluidGain() == 0.0f,
                    "Disabling artAirAndFluidDamping must restore 343 m/s and mute fluid BPF bus");

            // 2. Open-air outdoor floor-only world at maxRange=10000 must NOT collapse meanFreePath due to sky-miss decay!
            float[] floorOnly = {-500f, -1f, -500f, 500f, 0f, 500f};
            byte[] stoneMat = {(byte) AcousticCategory.STONE.ordinal()};
            try (AcousticScene sOutdoor = new AcousticScene(0, 0, 0, floorOnly, stoneMat, 1)) {
                EnvironmentMetrics m10k = EmbreeAcousticRayTracer.traceEnvironment(
                        sOutdoor, 0.0, 2.0, 0.0, 7, 4, 10000.0f, false, AcousticCategory.AIR);
                assertTrue(m10k.meanFreePathBlocks() > 22.0f,
                        "Open outdoor scene at artMaxRange=10000 must keep high open-air meanFreePath > 22m (got "
                                + m10k.meanFreePathBlocks() + "m)");
            }

            // 3. Strict maxRange budget invariant: 20m room traced with maxRange=16m and maxBounces=16 must NOT extend rays past 16m!
            RoomMesh room20m = buildBoxRoomMesh(-10, 0, -10, 10, 20, 10, (byte) AcousticCategory.METAL.ordinal());
            try (AcousticScene s20 = new AcousticScene(0, 0, 0, room20m.bounds, room20m.mats, room20m.count)) {
                EnvironmentMetrics mLimited = EmbreeAcousticRayTracer.traceEnvironment(
                        s20, 0.0, 10.0, 0.0, 7, 16, 16.0f, false, AcousticCategory.AIR);
                assertTrue(mLimited.maxBounceReached() <= 2,
                        "20m room with maxRange=16m must terminate rays once cumulative path >= 16m (got bounces="
                                + mLimited.maxBounceReached() + ")");
            }
        } finally {
            art.setListenerFluidState(AcousticCategory.AIR);
            cfg.embreeArtEnabled = prevArt;
            cfg.artAirAndFluidDamping = prevFluid;
            eng.shutdown();
        }
    }

    private static void testMklPartitionedConvolverAndConcurrentReloadStress() {
        // 1. Streaming Intel oneMKL DFTI Partitioned Overlap-Add Convolver parity + RIR Spectral Summary
        float[] ir = MklAcousticDsp.synthesizeRoomImpulseResponse(
                new float[]{0.002f, 0.007f, 0.015f, 0.025f},
                new float[]{0.9f, 0.6f, 0.4f, 0.25f},
                new float[]{0.8f, 0.5f, 0.3f, 0.15f},
                new float[]{0.6f, 0.3f, 0.15f, 0.05f},
                4, 0.85f, 0.40f, 8000, 160);
        MklAcousticDsp.RirSpectralSummary spec = MklAcousticDsp.analyzeRirSpectrum(ir, 8000);
        assertTrue(spec.nativeMklUsed() && !Float.isNaN(spec.clarityC80Db()) && spec.modalPeakFreqHz() >= 140.0f,
                "Live RIR spectral analyzer must execute natively via Intel oneMKL DFTI");

        float[] sig = new float[256];
        for (int i = 0; i < sig.length; i++) {
            sig[i] = (float) (Math.sin(0.21 * i) * 0.5 + Math.cos(0.53 * i) * 0.35);
        }
        float[] refConv = MklAcousticDsp.convolve(sig, ir);
        float[] streamOut = new float[refConv.length + 64];
        try (MklAcousticDsp.MklPartitionedConvolver conv = new MklAcousticDsp.MklPartitionedConvolver(64)) {
            assertTrue(conv.isNativeMkl(), "MklPartitionedConvolver must use native Intel oneMKL DFTI");
            conv.loadImpulseResponse(ir);
            float[] zeros = new float[64];
            for (int off = 0; off < refConv.length; off += 64) {
                if (off < sig.length) {
                    conv.processBlock(sig, off, Math.min(64, sig.length - off), streamOut, off);
                } else {
                    conv.processBlock(zeros, 0, 64, streamOut, off);
                }
            }
        }
        float maxDiff = 0.0f;
        for (int i = 0; i < refConv.length; i++) {
            maxDiff = Math.max(maxDiff, Math.abs(streamOut[i] - refConv[i]));
        }
        assertTrue(maxDiff < 1e-4f,
                "MklPartitionedConvolver streaming block output must match full linear convolution within 1e-4 (maxDiff=" + maxDiff + ")");

        // 2. Concurrent Topology Reload (5.1 <-> Stereo <-> 7.1) vs Voice Thread Stress (proves zero AB-BA deadlock & zero onProcess channel race!)
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        MiniaudioSoundBuffer tone = createMonoSineBuffer(48000, 4800, 440.0);
        java.util.concurrent.atomic.AtomicBoolean stopFlag = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<Throwable> workerErr = new java.util.concurrent.atomic.AtomicReference<>();

        Thread voiceHammer = new Thread(() -> {
            try {
                while (!stopFlag.get()) {
                    MiniaudioVoice v = eng.acquireVoice(false);
                    if (v != null) {
                        v.setCategoryBus(MiniaudioAudioEngine.CategoryBus.HOSTILE);
                        v.setPosition(2f, 0f, -2f);
                        v.setDirectionalCone(0f, 0f, 1f, 80f, 180f, 0.5f);
                        v.attachStaticBuffer(tone);
                        v.play();
                        v.setVolume(0.75f);
                        eng.tick();
                        eng.releaseVoice(v);
                    }
                    Thread.yield();
                }
            } catch (Throwable t) {
                workerErr.compareAndSet(null, t);
            }
        }, "AudioDeadlockStressWorker");

        try {
            assertTrue(eng.initializeOffline(6, 48000), "Initial 5.1 mixer ready");
            voiceHammer.start();
            int[] layouts = {2, 6, 8, 2, 4, 6, 2};
            for (int ch : layouts) {
                assertTrue(eng.initializeOffline(ch, 48000), "Hot topology reload to " + ch + "ch succeeded");
                renderAndMeasureChannelEnergies(eng, ch, 256);
            }
            stopFlag.set(true);
            voiceHammer.join(5000L);
            assertTrue(!voiceHammer.isAlive(), "Concurrent voice/reload stress thread must exit cleanly without deadlock!");
            assertTrue(workerErr.get() == null,
                    "Concurrent voice/reload stress must produce zero exceptions: " + workerErr.get());
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted during concurrent reload stress", ie);
        } finally {
            stopFlag.set(true);
            eng.shutdown();
            tone.release();
        }
    }

    // -------------------------------------------------------------------------
    // HELPERS
    // -------------------------------------------------------------------------

    private static RoomMesh buildBoxRoomMesh(float x0, float y0, float z0, float x1, float y1, float z1, byte matOrd) {
        return buildMixedRoom(x0, y0, z0, x1, y1, z1, matOrd, matOrd, matOrd, matOrd);
    }

    private static RoomMesh buildMixedRoom(
            float x0, float y0, float z0, float x1, float y1, float z1,
            byte floorMat, byte ceilingMat, byte ewMat, byte nsMat) {
        float t = 1.0f;
        // 6 slabs enclosing interior [x0..x1, y0..y1, z0..z1]
        float[] b = {
                x0 - t, y0 - t, z0 - t, x1 + t, y0, z1 + t, // Floor
                x0 - t, y1, z0 - t, x1 + t, y1 + t, z1 + t, // Ceiling
                x0 - t, y0, z0 - t, x0, y1, z1 + t, // West wall
                x1, y0, z0 - t, x1 + t, y1, z1 + t, // East wall
                x0, y0, z0 - t, x1, y1, z0,     // North wall
                x0, y0, z1, x1, y1, z1 + t  // South wall
        };
        byte[] m = {floorMat, ceilingMat, ewMat, ewMat, nsMat, nsMat};
        return new RoomMesh(b, m, 6);
    }

    private static void testMultiMaterialBounceSpectrum() {
        byte metal = (byte) AcousticCategory.METAL.ordinal();
        byte stone = (byte) AcousticCategory.STONE.ordinal();
        byte wood = (byte) AcousticCategory.WOOD.ordinal();
        byte wool = (byte) AcousticCategory.WOOL_SOFT.ordinal();

        RoomMesh metalBox = buildBoxRoomMesh(-6, 0, -6, 6, 5, 6, metal);
        RoomMesh metalStoneBox = buildMixedRoom(-6, 0, -6, 6, 5, 6, stone, metal, metal, stone);
        RoomMesh metalWoodBox = buildMixedRoom(-6, 0, -6, 6, 5, 6, wood, metal, wood, stone);
        RoomMesh stoneWoolBox = buildMixedRoom(-6, 0, -6, 6, 5, 6, wool, stone, wool, stone);

        try (AcousticScene sMetal = new AcousticScene(0, 0, 0, metalBox.bounds, metalBox.mats, metalBox.count);
             AcousticScene sMetalStone = new AcousticScene(0, 0, 0, metalStoneBox.bounds, metalStoneBox.mats, metalStoneBox.count);
             AcousticScene sMetalWood = new AcousticScene(0, 0, 0, metalWoodBox.bounds, metalWoodBox.mats, metalWoodBox.count);
             AcousticScene sStoneWool = new AcousticScene(0, 0, 0, stoneWoolBox.bounds, stoneWoolBox.mats, stoneWoolBox.count)) {

            EnvironmentMetrics mMetal = EmbreeAcousticRayTracer.traceEnvironment(
                    sMetal, 0, 1.6, 0, 7, 10, 64.0f, false, AcousticCategory.AIR);
            EnvironmentMetrics mMetalStone = EmbreeAcousticRayTracer.traceEnvironment(
                    sMetalStone, 0, 1.6, 0, 7, 10, 64.0f, false, AcousticCategory.AIR);
            EnvironmentMetrics mMetalWood = EmbreeAcousticRayTracer.traceEnvironment(
                    sMetalWood, 0, 1.6, 0, 7, 10, 64.0f, false, AcousticCategory.AIR);
            EnvironmentMetrics mStoneWool = EmbreeAcousticRayTracer.traceEnvironment(
                    sStoneWool, 0, 1.6, 0, 7, 10, 64.0f, false, AcousticCategory.AIR);

            assertTrue(mMetal.estimatedRt60Seconds() > mMetalStone.estimatedRt60Seconds()
                            && mMetalStone.estimatedRt60Seconds() > mMetalWood.estimatedRt60Seconds()
                            && mMetalWood.estimatedRt60Seconds() > mStoneWool.estimatedRt60Seconds(),
                    String.format("Multi-bounce RT60 must decay cleanly across Metal(%.2fs) > Metal+Stone(%.2fs) > Metal+Wood(%.2fs) > Stone+Wool(%.2fs)",
                            mMetal.estimatedRt60Seconds(), mMetalStone.estimatedRt60Seconds(),
                            mMetalWood.estimatedRt60Seconds(), mStoneWool.estimatedRt60Seconds()));
            assertTrue(mMetal.materialEqHighDb() > mStoneWool.materialEqHighDb() + 0.8f,
                    String.format("Metal multi-bounce must retain brighter HF shelf than Stone+Wool (metal=%.2fdB vs wool=%.2fdB)",
                            mMetal.materialEqHighDb(), mStoneWool.materialEqHighDb()));
            assertTrue(mStoneWool.reverbDamping() > mMetal.reverbDamping(),
                    String.format("Stone+Wool multi-bounce must yield higher HF damping than Metal (wool=%.2f vs metal=%.2f)",
                            mStoneWool.reverbDamping(), mMetal.reverbDamping()));
        }
    }

    private static void testLfsAndHfsFrequencyGating() {
        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        boolean prevArt = cfg.embreeArtEnabled;
        boolean prevDsp = cfg.maBuiltInDspEnabled;
        boolean prevLfs = cfg.maLfsEnabled;
        boolean prevHfs = cfg.maHfsEnabled;
        try {
            cfg.embreeArtEnabled = false;
            cfg.maBuiltInDspEnabled = false;
            cfg.maLfsEnabled = true;
            cfg.maHfsEnabled = true;

            assertTrue(eng.initializeOffline(2, 48000), "Offline 48kHz engine initialized for LFS/HFS gating");
            assertTrue(eng.getBusRack() != null, "Acoustic bus rack ready");

            // 1. LFS (Low-Frequency Sound < 65 Hz): 35 Hz sub-bass tone
            MiniaudioSoundBuffer sub35 = createMonoSineBuffer(48000, 12000, 35.0);
            MiniaudioVoice vSub = eng.acquireVoice(false);
            vSub.setRelative(true);
            vSub.disableAttenuation();
            vSub.attachStaticBuffer(sub35);
            vSub.play();
            eng.tick();
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float lfsOnEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 4096));

            cfg.maLfsEnabled = false;
            eng.onConfigChanged(cfg);
            assertTrue(eng.getBusRack().getAppliedMasterHpfHz() >= 64.0f,
                    "Disabling LFS must raise master HPF to >= 65 Hz (got " + eng.getBusRack().getAppliedMasterHpfHz() + ")");
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float lfsOffEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 4096));
            eng.releaseVoice(vSub);
            sub35.release();

            assertTrue(lfsOnEnergy > lfsOffEnergy * 4.0f,
                    String.format("LFS toggle OFF must strongly attenuate 35Hz sub-bass (on=%.4f vs off=%.4f)", lfsOnEnergy, lfsOffEnergy));

            // 2. HFS (High-Frequency Sound > 11.5 kHz): 16 kHz ultrasonic-edge tone
            cfg.maLfsEnabled = true;
            cfg.maHfsEnabled = true;
            eng.onConfigChanged(cfg);

            MiniaudioSoundBuffer hi16k = createMonoSineBuffer(48000, 12000, 16000.0);
            MiniaudioVoice vHi = eng.acquireVoice(false);
            vHi.setRelative(true);
            vHi.disableAttenuation();
            vHi.attachStaticBuffer(hi16k);
            vHi.play();
            eng.tick();
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float hfsOnEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 4096));

            cfg.maHfsEnabled = false;
            eng.onConfigChanged(cfg);
            assertTrue(eng.getBusRack().getAppliedHfsCutoffHz() <= 12000.0f,
                    "Disabling HFS must lower master LPF to <= 11.5 kHz (got " + eng.getBusRack().getAppliedHfsCutoffHz() + ")");
            renderAndMeasureChannelEnergies(eng, 2, 1024);
            float hfsOffEnergy = totalEnergy(renderAndMeasureChannelEnergies(eng, 2, 4096));
            eng.releaseVoice(vHi);
            hi16k.release();

            assertTrue(hfsOnEnergy > hfsOffEnergy * 3.0f,
                    String.format("HFS toggle OFF must strongly attenuate 16kHz highs (on=%.4f vs off=%.4f)", hfsOnEnergy, hfsOffEnergy));
        } finally {
            cfg.embreeArtEnabled = prevArt;
            cfg.maBuiltInDspEnabled = prevDsp;
            cfg.maLfsEnabled = prevLfs;
            cfg.maHfsEnabled = prevHfs;
            eng.shutdown();
        }
    }

    private static MiniaudioSoundBuffer createMonoSineBuffer(int sr, int frames, double freqHz) {
        ByteBuffer bb = ByteBuffer.allocate(frames * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            short s = (short) Math.round(Math.sin(2.0 * Math.PI * freqHz * i / sr) * 20000.0);
            bb.putShort(s);
        }
        bb.flip();
        return MiniaudioSoundBuffer.create(bb, new AudioFormat(sr, 16, 1, true, false));
    }

    private static ByteBuffer createStereoSinePcm(int sr, int frames, double freqHz) {
        ByteBuffer bb = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < frames; i++) {
            short s = (short) Math.round(Math.sin(2.0 * Math.PI * freqHz * i / sr) * 16000.0);
            bb.putShort(s);
            bb.putShort(s);
        }
        bb.flip();
        return bb;
    }

    private static float[] renderAndMeasureChannelEnergies(MiniaudioAudioEngine eng, int ch, int totalFrames) {
        float[] energies = new float[ch];
        int chunk = Math.min(2048, totalFrames);
        try (Arena a = TbbArena.ofConfined()) {
            MemorySegment buf = a.allocate((long) chunk * ch * 4L, 16L);
            int remaining = totalFrames;
            while (remaining > 0) {
                int step = Math.min(chunk, remaining);
                long read = eng.readOfflineFrames(buf, step);
                if (read <= 0) break;
                for (int f = 0; f < (int) read; f++) {
                    for (int c = 0; c < ch; c++) {
                        float sample = buf.getAtIndex(ValueLayout.JAVA_FLOAT, (long) f * ch + c);
                        energies[c] += sample * sample;
                    }
                }
                remaining -= (int) read;
            }
        }
        return energies;
    }

    private static float totalEnergy(float[] chEnergies) {
        float sum = 0f;
        for (float v : chEnergies) sum += v;
        return sum;
    }

    private static int argMaxAbs(float[] arr) {
        int idx = 0;
        float best = -1f;
        for (int i = 0; i < arr.length; i++) {
            float a = Math.abs(arr[i]);
            if (a > best) {
                best = a;
                idx = i;
            }
        }
        return idx;
    }

    private static float maxAbs(float[] arr) {
        float best = 0f;
        for (float v : arr) best = Math.max(best, Math.abs(v));
        return best;
    }

    private record RoomMesh(float[] bounds, byte[] mats, int count) {
    }
}
