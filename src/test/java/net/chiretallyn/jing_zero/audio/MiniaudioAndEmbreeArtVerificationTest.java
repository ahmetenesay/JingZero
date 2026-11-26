package net.chiretallyn.jing_zero.audio;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.NativeAPIEventHandler.NativeAPI;
import net.chiretallyn.jing_zero.audio.acoustic.AcousticCategory;
import net.chiretallyn.jing_zero.audio.acoustic.AcousticMaterialClassifier;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.AcousticScene;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.OcclusionMetrics;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAcousticBusRack;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioSoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioStreamRing;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioVoice;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;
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

    public static void main(String[] args) {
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
        byte[] prevCfgBytes = null;
        boolean hadPrevCfg = java.nio.file.Files.isRegularFile(cfgPath);
        if (hadPrevCfg) {
            try {
                prevCfgBytes = java.nio.file.Files.readAllBytes(cfgPath);
            } catch (java.io.IOException ignored) {
            }
        }

        JZAudioConfig cfg = JZAudioConfig.getInstance();
        try {
            // 1. Reverting via load() when config file does not exist must reset unsaved edits back to defaults
            java.nio.file.Files.deleteIfExists(cfgPath);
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
                            "artMaxBounces=99\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            cfg.load();
            assertTrue("Logitech Z906".equals(cfg.deviceName),
                    "Legacy 'OpenAL Soft on ' prefix must normalize on load() (got '" + cfg.deviceName + "')");
            assertTrue(cfg.speakerLayout == 4, "Out-of-range speakerLayout clamps to max 4");
            assertTrue(Math.abs(cfg.maManualLpfCutoffHz - 20000.0f) < 1e-3f, "NaN cutoff falls back safely to default");
            assertTrue(Math.abs(cfg.artMaxRange - 16.0f) < 1e-3f, "Negative artMaxRange clamps to min 16");
            assertTrue(cfg.artMaxBounces == 3, "Out-of-range artMaxBounces clamps to max 3");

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
                                && screenText.contains("updateCurrentDescriptionForFrame")
                                && screenText.contains("captureVanillaSoundSnapshot")
                                && screenText.contains("Hazırlanıyor"),
                        "JZAudioSettingsScreen must use JZVideoPalette, vanilla SoundSource/subtitles/directionalAudio, snapshot revert & hover fix");
                assertTrue(!engineText.contains("TbbExecutor") && !engineText.contains("TbbTaskArena"),
                        "EmbreeAcousticEngine must not carry extra TbbExecutor/TbbTaskArena coupling");
            }
        } catch (java.io.IOException ioe) {
            throw new AssertionError("IO error in config/UI contract test", ioe);
        } finally {
            cfg.resetToDefaults();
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

    // -------------------------------------------------------------------------
    // HELPERS
    // -------------------------------------------------------------------------

    private static RoomMesh buildBoxRoomMesh(float x0, float y0, float z0, float x1, float y1, float z1, byte matOrd) {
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
        byte[] m = {matOrd, matOrd, matOrd, matOrd, matOrd, matOrd};
        return new RoomMesh(b, m, 6);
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
        try (Arena a = Arena.ofConfined()) {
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

    private record RoomMesh(float[] bounds, byte[] mats, int count) {
    }
}
