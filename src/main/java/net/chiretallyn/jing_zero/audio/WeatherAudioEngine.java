package net.chiretallyn.jing_zero.audio;

import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine.CategoryBus;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioResourceManager;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioSoundBuffer;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioVoice;
import net.chiretallyn.jing_zero.physics.WeatherSystem;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.levelgen.Heightmap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import javax.sound.sampled.AudioFormat;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>WeatherAudioEngine</h1>
 * High-Resolution 96 kHz / 32-bit Float Spatial Weather Audio Engine powered by Miniaudio &amp; Embree 4 ART.
 * <p>
 * Features:
 * <ul>
 *   <li><b>Automatic Asset Discovery:</b> Scans {@code assets/jing_zero/sounds/ambient/weather/} (both active
 *       Minecraft {@link ResourceManager} packs and local dev resources) for {@code .wav/.flac/.mp3/.ogg} files,
 *       classifying thunderclaps, light drizzle, heavy downpour, and wind/blizzard tracks automatically.</li>
 *   <li><b>Lossless Hi-Res 96 kHz Pipeline:</b> Decodes into 32-bit float {@link MiniaudioSoundBuffer}s on the
 *       background audio thread with zero 16-bit down-quantization or 20 kHz truncation.</li>
 *   <li><b>Canopy &amp; Aperture Localization:</b> Anchors continuous rain smoothly to overhead sky openings /
 *       open windows &amp; doorways via {@code Heightmap}, driving Embree ART roof muffling with ZERO comb-filter
 *       early delay echo and ZERO Doppler pitch wobble.</li>
 *   <li><b>Single-Trigger Spatial Thunder:</b> Plays non-repeating 96 kHz thunderclaps from exact lightning azimuth
 *       &amp; distance with seismic indoor bass transmission.</li>
 * </ul>
 */
public final class WeatherAudioEngine {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-WeatherAudio");
    private static final WeatherAudioEngine INSTANCE = new WeatherAudioEngine();
    private static final Path DEV_WEATHER_DIR = Path.of("src", "main", "resources", "assets", "jing_zero", "sounds", "ambient", "weather");
    private static final Path RUN_WEATHER_DIR = Path.of("..", "src", "main", "resources", "assets", "jing_zero", "sounds", "ambient", "weather");
    private static final int MAX_CONCURRENT_THUNDER_VOICES = 8;

    private final Object stateLock = new Object();
    private final AtomicBoolean scanSubmitted = new AtomicBoolean(false);
    private final List<MiniaudioSoundBuffer> lightRainPool = new ArrayList<>();
    private final List<MiniaudioSoundBuffer> heavyRainPool = new ArrayList<>();
    private final List<MiniaudioSoundBuffer> thunderPool = new ArrayList<>();
    private final List<MiniaudioSoundBuffer> windPool = new ArrayList<>();
    private final List<MiniaudioSoundBuffer> allOwnedBuffers = new ArrayList<>();
    private final List<MiniaudioVoice> activeThunderVoices = new ArrayList<>();
    private volatile boolean scanned = false;
    private volatile boolean paused = false;
    private MiniaudioVoice lightRainVoice;
    private MiniaudioVoice heavyRainVoice;
    private MiniaudioVoice windVoice;
    private int lastThunderIdx = -1;
    private long lastTickNanos = 0L;
    private float smoothAnchorX = Float.NaN;
    private float smoothAnchorY = Float.NaN;
    private float smoothAnchorZ = Float.NaN;
    private float smoothLightGain = 0.0f;
    private float smoothHeavyGain = 0.0f;
    private float smoothWindGain = 0.0f;

    private WeatherAudioEngine() {
    }

    public static WeatherAudioEngine getInstance() {
        return INSTANCE;
    }

    private static void setLoopVoicePaused(@Nullable MiniaudioVoice voice, boolean pause) {
        if (voice == null || voice.isDestroyed()) return;
        if (pause) {
            if (voice.playing()) voice.pause();
        } else {
            if (voice.getState() == MiniaudioVoice.STATE_PAUSED) voice.unpause();
        }
    }

    private static float[] computeCanopyOrApertureAnchor(ClientLevel level, double camX, double camY, double camZ) {
        int[][] offsets = {
                {0, 0}, {3, 0}, {-3, 0}, {0, 3}, {0, -3}, {6, 0}, {-6, 0}, {0, 6}, {0, -6}
        };
        double sumX = 0.0, sumZ = 0.0;
        int openCount = 0;
        int camFloorY = (int) Math.floor(camY);
        int camBx = (int) Math.floor(camX);
        int camBz = (int) Math.floor(camZ);

        for (int[] off : offsets) {
            int sx = camBx + off[0];
            int sz = camBz + off[1];
            int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, sx, sz);
            if (topY <= camFloorY + 2) {
                sumX += sx + 0.5;
                sumZ += sz + 0.5;
                openCount++;
            }
        }
        if (openCount > 0) {
            float openFrac = (float) openCount / offsets.length;
            double ax = sumX / openCount;
            double az = sumZ / openCount;
            double ay = (openFrac > 0.65f) ? (camY + 3.4) : (camY + 1.6);
            return new float[]{(float) ax, (float) ay, (float) az};
        }
        int centerRoofY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, camBx, camBz);
        return new float[]{(float) camX, (float) Math.max(camY + 2.5, centerRoofY + 1.5), (float) camZ};
    }

    private static void scanDevDirectory(Path dir, Map<String, RawAsset> out) {
        try {
            if (!Files.isDirectory(dir)) return;
            try (var stream = Files.list(dir)) {
                stream.filter(Files::isRegularFile).forEach(p -> {
                    String name = p.getFileName().toString();
                    if (!isSupportedAudioExt(name)) return;
                    String key = name.toLowerCase(Locale.ROOT);
                    if (out.containsKey(key)) return;
                    try {
                        byte[] bytes = Files.readAllBytes(p);
                        if (bytes.length > 44) {
                            out.put(key, new RawAsset(name, bytes, classifyTrack(name)));
                        }
                    } catch (Throwable ignored) {
                    }
                });
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isSupportedAudioExt(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".wav") || lower.endsWith(".flac")
                || lower.endsWith(".mp3") || lower.endsWith(".ogg");
    }

    private static TrackKind classifyTrack(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        boolean hasThunder = lower.contains("thunder") || lower.contains("lightning")
                || lower.contains("bolt") || lower.contains("crack")
                || lower.contains("rumble") || lower.contains("gok")
                || lower.contains("simsek") || lower.contains("yildirim");
        boolean explicitLoop = lower.contains("loop") || lower.contains("bed") || lower.contains("ambient");
        if (hasThunder && !explicitLoop) {
            return TrackKind.THUNDER;
        }
        if (lower.contains("wind") || lower.contains("blizzard") || lower.contains("sand")
                || lower.contains("gale") || lower.contains("gust") || lower.contains("ruzgar") || lower.contains("tipi")) {
            return TrackKind.WIND;
        }
        if (lower.contains("drizzle") || lower.contains("light") || lower.contains("soft")
                || lower.contains("gentle") || lower.contains("mist") || lower.contains("cise") || lower.contains("hafif")) {
            return TrackKind.RAIN_LIGHT;
        }
        return TrackKind.RAIN_HEAVY;
    }

    /**
     * Converts any downloaded continuous rain/wind recording into a click-free, zero-dip infinite loop by:
     * 1) trimming silent/faded lead-in and lead-out edges below -54 dB, and
     * 2) applying a constant-power sin/cos overlap crossfade over the loop boundary (~1.5 s at 96 kHz).
     */
    private static MiniaudioResourceManager.DecodedPcm conditionSeamlessLoopFloat32(MiniaudioResourceManager.DecodedPcm dec) {
        AudioFormat fmt = dec.format();
        if (fmt.getEncoding() != AudioFormat.Encoding.PCM_FLOAT || fmt.getSampleSizeInBits() != 32) {
            return dec;
        }
        int ch = Math.max(1, fmt.getChannels());
        int sr = Math.max(8000, Math.round(fmt.getSampleRate()));
        ByteBuffer src = dec.pcm().slice().order(ByteOrder.LITTLE_ENDIAN);
        int totalFrames = src.remaining() / (ch * 4);
        if (totalFrames < sr * 3) {
            return dec;
        }

        // Trim silent edges up to 1.0 s from head and tail
        int maxTrim = Math.min(sr, totalFrames / 6);
        int startFrame = 0;
        while (startFrame < maxTrim) {
            float peak = 0.0f;
            int base = startFrame * ch * 4;
            for (int c = 0; c < ch; c++) {
                peak = Math.max(peak, Math.abs(src.getFloat(base + c * 4)));
            }
            if (peak >= 0.002f) break;
            startFrame++;
        }
        int endFrame = totalFrames - 1;
        while (endFrame > totalFrames - 1 - maxTrim) {
            float peak = 0.0f;
            int base = endFrame * ch * 4;
            for (int c = 0; c < ch; c++) {
                peak = Math.max(peak, Math.abs(src.getFloat(base + c * 4)));
            }
            if (peak >= 0.002f) break;
            endFrame--;
        }

        int trimmedFrames = endFrame - startFrame + 1;
        if (trimmedFrames < sr * 2) {
            return dec;
        }

        int overlap = Math.min((sr * 3) / 2, trimmedFrames / 4);
        int loopFrames = trimmedFrames - overlap;
        ByteBuffer out = ByteBuffer.allocateDirect(loopFrames * ch * 4).order(ByteOrder.LITTLE_ENDIAN);

        // Copy dry body first [overlap .. loopFrames - 1]
        for (int f = overlap; f < loopFrames; f++) {
            int srcOff = (startFrame + f) * ch * 4;
            int dstOff = f * ch * 4;
            for (int c = 0; c < ch; c++) {
                out.putFloat(dstOff + c * 4, src.getFloat(srcOff + c * 4));
            }
        }
        // Blend boundary seam [0 .. overlap - 1]: tail decays via cos(t*pi/2), head rises via sin(t*pi/2)
        double halfPi = Math.PI * 0.5;
        for (int f = 0; f < overlap; f++) {
            double theta = ((double) f / (double) overlap) * halfPi;
            float headGain = (float) Math.sin(theta);
            float tailGain = (float) Math.cos(theta);
            int headOff = (startFrame + f) * ch * 4;
            int tailOff = (startFrame + loopFrames + f) * ch * 4;
            int dstOff = f * ch * 4;
            for (int c = 0; c < ch; c++) {
                float s = src.getFloat(headOff + c * 4) * headGain + src.getFloat(tailOff + c * 4) * tailGain;
                out.putFloat(dstOff + c * 4, s);
            }
        }
        out.position(0);
        return new MiniaudioResourceManager.DecodedPcm(out, fmt);
    }

    public boolean hasCustomRain() {
        return !lightRainPool.isEmpty() || !heavyRainPool.isEmpty();
    }

    public boolean hasCustomThunder() {
        return !thunderPool.isEmpty();
    }

    public boolean isPlayingCustomRain() {
        return hasCustomRain() && (smoothLightGain > 0.015f || smoothHeavyGain > 0.015f);
    }

    public void markNeedsRescan() {
        scanned = false;
        scanSubmitted.set(false);
    }

    public void setPaused(boolean gamePaused) {
        if (this.paused == gamePaused) return;
        this.paused = gamePaused;
        synchronized (stateLock) {
            setLoopVoicePaused(lightRainVoice, gamePaused);
            setLoopVoicePaused(heavyRainVoice, gamePaused);
            setLoopVoicePaused(windVoice, gamePaused);
            for (MiniaudioVoice tv : activeThunderVoices) {
                if (tv != null && !tv.isDestroyed()) {
                    if (gamePaused) tv.pause();
                    else tv.unpause();
                }
            }
        }
    }

    public void tick(boolean gamePaused) {
        setPaused(gamePaused);

        Minecraft mc = Minecraft.getInstance();
        MiniaudioAudioEngine audio = MiniaudioAudioEngine.getInstance();
        if (mc == null || mc.level == null || !audio.isEngineReady()) {
            fadeOutAllLoops();
            return;
        }

        if (!scanned && scanSubmitted.compareAndSet(false, true)) {
            ResourceManager rm = mc.getResourceManager();
            TbbThreadingBridge.getAudioExecutor().execute(() -> loadWeatherAssets(rm));
        }

        pruneFinishedThunderVoices();

        if (gamePaused) {
            return;
        }

        long now = System.nanoTime();
        float dt = (lastTickNanos == 0L) ? 0.05f : Math.max(0.005f, Math.min(0.25f, (now - lastTickNanos) * 1e-9f));
        lastTickNanos = now;

        WeatherSystem ws = WeatherSystem.getInstance();
        float rain = ws.getRainStrength();
        float thunder = ws.getThunderStrength();
        int climate = ws.getActiveClimateMode();

        var cam = mc.gameRenderer.getMainCamera();
        if (cam == null || !cam.isInitialized()) return;
        double camX = cam.getPosition().x;
        double camY = cam.getPosition().y;
        double camZ = cam.getPosition().z;

        // Compute sky-opening centroid around camera so indoor rain radiates cleanly from nearest window/doorway
        float[] openAnchor = computeCanopyOrApertureAnchor(mc.level, camX, camY, camZ);
        if (Float.isNaN(smoothAnchorX)) {
            smoothAnchorX = openAnchor[0];
            smoothAnchorY = openAnchor[1];
            smoothAnchorZ = openAnchor[2];
        } else {
            float posLerp = Math.min(1.0f, dt * 3.5f);
            smoothAnchorX += (openAnchor[0] - smoothAnchorX) * posLerp;
            smoothAnchorY += (openAnchor[1] - smoothAnchorY) * posLerp;
            smoothAnchorZ += (openAnchor[2] - smoothAnchorZ) * posLerp;
        }

        float weatherBusScale = (mc.options != null) ? mc.options.getSoundSourceVolume(SoundSource.WEATHER) : 1.0f;
        float targetLight = 0.0f;
        float targetHeavy = 0.0f;
        float targetWind = 0.0f;

        if (rain > 0.01f && weatherBusScale > 0.001f) {
            if (climate == WeatherSystem.CLIMATE_RAIN) {
                if (!lightRainPool.isEmpty() && !heavyRainPool.isEmpty()) {
                    float stormMix = Math.max(0.0f, Math.min(1.0f, (rain - 0.35f) * 1.45f + thunder * 0.45f));
                    targetLight = rain * (1.0f - stormMix * 0.55f) * 0.72f * weatherBusScale;
                    targetHeavy = rain * stormMix * 0.85f * weatherBusScale;
                } else {
                    targetHeavy = rain * 0.78f * weatherBusScale;
                    targetLight = targetHeavy;
                }
                if (!windPool.isEmpty()) {
                    targetWind = Math.max(0.0f, rain * 0.25f + thunder * 0.50f) * 0.65f * weatherBusScale;
                }
            } else {
                // Cold blizzard or desert sandstorm: hush rain drip slightly & drive high-res wind bed if present
                if (!windPool.isEmpty()) {
                    targetWind = rain * 0.85f * weatherBusScale;
                    targetLight = (!lightRainPool.isEmpty()) ? rain * 0.14f * weatherBusScale : 0.0f;
                } else if (!lightRainPool.isEmpty()) {
                    targetLight = rain * 0.24f * weatherBusScale;
                }
            }
        }

        float volLerp = Math.min(1.0f, dt * 2.2f);
        smoothLightGain += (targetLight - smoothLightGain) * volLerp;
        smoothHeavyGain += (targetHeavy - smoothHeavyGain) * volLerp;
        smoothWindGain += (targetWind - smoothWindGain) * volLerp;

        synchronized (stateLock) {
            if (!lightRainPool.isEmpty()) {
                lightRainVoice = updateContinuousBed(lightRainVoice, lightRainPool, smoothLightGain,
                        smoothAnchorX, smoothAnchorY, smoothAnchorZ, 1.0f);
            }
            if (!heavyRainPool.isEmpty() && heavyRainPool != lightRainPool) {
                heavyRainVoice = updateContinuousBed(heavyRainVoice, heavyRainPool, smoothHeavyGain,
                        smoothAnchorX, smoothAnchorY + 0.8f, smoothAnchorZ, 0.98f);
            }
            if (!windPool.isEmpty()) {
                windVoice = updateContinuousBed(windVoice, windPool, smoothWindGain,
                        smoothAnchorX, (float) camY + 2.2f, smoothAnchorZ, 1.0f);
            }
        }
    }

    /**
     * Triggers one high-resolution 96 kHz thunderclap WAV from exact world coordinates using
     * {@link MiniaudioVoice.AcousticProfile#WEATHER_THUNDER}. Returns {@code false} if no custom
     * thunder WAVs are present so caller can cleanly invoke vanilla fallback.
     */
    public boolean playThunderAt(double x, double y, double z, float intensity, float pitchBase) {
        MiniaudioAudioEngine audio = MiniaudioAudioEngine.getInstance();
        if (!audio.isEngineReady()) return false;

        MiniaudioSoundBuffer buf;
        synchronized (stateLock) {
            if (thunderPool.isEmpty()) {
                return false;
            }
            int size = thunderPool.size();
            int idx = (size == 1) ? 0 : ThreadLocalRandom.current().nextInt(size);
            if (size > 1 && idx == lastThunderIdx) {
                idx = (idx + 1 + ThreadLocalRandom.current().nextInt(size - 1)) % size;
            }
            lastThunderIdx = idx;
            buf = thunderPool.get(idx);
        }
        if (buf == null || buf.isDisposed()) return false;

        Minecraft mc = Minecraft.getInstance();
        float weatherBusScale = (mc != null && mc.options != null)
                ? mc.options.getSoundSourceVolume(SoundSource.WEATHER) : 1.0f;
        if (weatherBusScale <= 0.001f) return true;

        MiniaudioVoice voice = audio.acquireVoice(false);
        if (voice == null) return false;

        double dist = 24.0;
        if (mc != null && mc.gameRenderer.getMainCamera() != null && mc.gameRenderer.getMainCamera().isInitialized()) {
            var cpos = mc.gameRenderer.getMainCamera().getPosition();
            dist = Math.sqrt((x - cpos.x) * (x - cpos.x) + (y - cpos.y) * (y - cpos.y) + (z - cpos.z) * (z - cpos.z));
        }

        // Physical atmospheric thunder rolloff preservation (near hits crack loud, distant clouds roll warmly)
        var thunderSpec = JZSoundAcousticsRegistry.resolve(new net.minecraft.resources.ResourceLocation("jing_zero", "ambient.weather.thunder"));
        float baseMaxDist = thunderSpec.maxDistance() > 0.0f ? thunderSpec.maxDistance() : 460.0f;
        float maxDist = Math.max(baseMaxDist, (float) dist * 2.6f);
        float vol = Math.max(0.25f, Math.min(8.0f, (0.72f + intensity * 0.52f) * weatherBusScale * thunderSpec.gainMultiplier()));
        float organicPitch = Math.max(0.86f, Math.min(1.14f,
                pitchBase * (0.94f + ThreadLocalRandom.current().nextFloat() * 0.12f)));

        voice.setCategoryBus(CategoryBus.WEATHER);
        voice.setAcousticProfile(MiniaudioVoice.AcousticProfile.WEATHER_THUNDER);
        voice.setRelative(false);
        voice.linearAttenuation(maxDist);
        voice.setPosition((float) x, (float) y, (float) z);
        voice.setVolume(vol);
        if (thunderSpec.rolloff() > 0.0f) {
            voice.applyAcousticOverride(1.0f, -1.0f, thunderSpec.rolloff());
        }
        voice.setPitch(organicPitch);
        voice.setLooping(false);
        voice.attachStaticBuffer(buf);
        voice.play();

        synchronized (stateLock) {
            pruneFinishedThunderVoicesLocked();
            while (activeThunderVoices.size() >= MAX_CONCURRENT_THUNDER_VOICES) {
                MiniaudioVoice oldest = activeThunderVoices.remove(0);
                MiniaudioAudioEngine.getInstance().releaseVoice(oldest);
            }
            activeThunderVoices.add(voice);
        }
        return true;
    }

    @Nullable
    private MiniaudioVoice updateContinuousBed(
            @Nullable MiniaudioVoice existing,
            List<MiniaudioSoundBuffer> pool,
            float targetGain,
            float x, float y, float z,
            float pitch) {
        MiniaudioAudioEngine audio = MiniaudioAudioEngine.getInstance();
        if (targetGain <= 0.004f) {
            if (existing != null) {
                if (!existing.isDestroyed()) {
                    existing.stop();
                    audio.releaseVoice(existing);
                }
            }
            return null;
        }
        if (existing == null || existing.isDestroyed() || existing.stopped()) {
            if (existing != null && !existing.isDestroyed()) {
                audio.releaseVoice(existing);
            }
            MiniaudioSoundBuffer buf = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
            if (buf == null || buf.isDisposed()) return null;
            MiniaudioVoice v = audio.acquireVoice(false);
            if (v == null) return null;
            v.setCategoryBus(CategoryBus.WEATHER);
            v.setAcousticProfile(MiniaudioVoice.AcousticProfile.WEATHER_CONTINUOUS);
            v.setRelative(false);
            v.linearAttenuation(42.0f);
            v.setPosition(x, y, z);
            v.setPitch(pitch);
            v.setVolume(Math.min(1.5f, targetGain));
            v.setLooping(true);
            v.attachStaticBuffer(buf);
            v.play();
            return v;
        }

        existing.setPosition(x, y, z);
        existing.setVolume(Math.min(1.5f, targetGain));
        return existing;
    }

    private void fadeOutAllLoops() {
        synchronized (stateLock) {
            MiniaudioAudioEngine audio = MiniaudioAudioEngine.getInstance();
            if (lightRainVoice != null) {
                audio.releaseVoice(lightRainVoice);
                lightRainVoice = null;
            }
            if (heavyRainVoice != null) {
                audio.releaseVoice(heavyRainVoice);
                heavyRainVoice = null;
            }
            if (windVoice != null) {
                audio.releaseVoice(windVoice);
                windVoice = null;
            }
            smoothLightGain = 0.0f;
            smoothHeavyGain = 0.0f;
            smoothWindGain = 0.0f;
            smoothAnchorX = Float.NaN;
        }
    }

    private void pruneFinishedThunderVoices() {
        synchronized (stateLock) {
            pruneFinishedThunderVoicesLocked();
        }
    }

    private void pruneFinishedThunderVoicesLocked() {
        if (activeThunderVoices.isEmpty()) return;
        Iterator<MiniaudioVoice> it = activeThunderVoices.iterator();
        MiniaudioAudioEngine audio = MiniaudioAudioEngine.getInstance();
        while (it.hasNext()) {
            MiniaudioVoice v = it.next();
            if (v == null || v.isDestroyed() || v.stopped()) {
                it.remove();
                if (v != null && !v.isDestroyed()) {
                    audio.releaseVoice(v);
                }
            }
        }
    }

    /**
     * Releases all looping beds and cached 96 kHz weather buffers safely on audio teardown.
     */
    public void shutdown() {
        synchronized (stateLock) {
            MiniaudioAudioEngine audio = MiniaudioAudioEngine.getInstance();
            if (lightRainVoice != null) {
                audio.releaseVoice(lightRainVoice);
                lightRainVoice = null;
            }
            if (heavyRainVoice != null) {
                audio.releaseVoice(heavyRainVoice);
                heavyRainVoice = null;
            }
            if (windVoice != null) {
                audio.releaseVoice(windVoice);
                windVoice = null;
            }
            for (MiniaudioVoice tv : activeThunderVoices) {
                if (tv != null) audio.releaseVoice(tv);
            }
            activeThunderVoices.clear();
            lightRainPool.clear();
            heavyRainPool.clear();
            thunderPool.clear();
            windPool.clear();
            for (MiniaudioSoundBuffer b : allOwnedBuffers) {
                if (b != null) b.release();
            }
            allOwnedBuffers.clear();
            smoothLightGain = 0.0f;
            smoothHeavyGain = 0.0f;
            smoothWindGain = 0.0f;
            smoothAnchorX = Float.NaN;
            scanned = false;
            scanSubmitted.set(false);
        }
    }

    private void loadWeatherAssets(@Nullable ResourceManager rm) {
        try {
            Map<String, RawAsset> discovered = new HashMap<>();

            // 1. Scan Minecraft ResourceManager namespace `jing_zero:sounds/ambient/weather`
            if (rm != null) {
                try {
                    Map<ResourceLocation, Resource> found = rm.listResources("sounds/ambient/weather", loc ->
                            "jing_zero".equals(loc.getNamespace()) && isSupportedAudioExt(loc.getPath()));
                    for (Map.Entry<ResourceLocation, Resource> entry : found.entrySet()) {
                        String path = entry.getKey().getPath();
                        String fileName = path.substring(path.lastIndexOf('/') + 1);
                        try (InputStream is = entry.getValue().open()) {
                            byte[] bytes = is.readAllBytes();
                            if (bytes.length > 44) {
                                discovered.putIfAbsent(fileName.toLowerCase(Locale.ROOT),
                                        new RawAsset(fileName, bytes, classifyTrack(fileName)));
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable t) {
                    LOGGER.debug("[WeatherAudioEngine] ResourceManager weather scan notice: {}", t.getMessage());
                }
            }

            // 2. Also scan dev source folder directly so freshly dropped 96 kHz WAVs load without processResources rebuild
            scanDevDirectory(DEV_WEATHER_DIR, discovered);
            scanDevDirectory(RUN_WEATHER_DIR, discovered);

            List<MiniaudioSoundBuffer> newLight = new ArrayList<>();
            List<MiniaudioSoundBuffer> newHeavy = new ArrayList<>();
            List<MiniaudioSoundBuffer> newThunder = new ArrayList<>();
            List<MiniaudioSoundBuffer> newWind = new ArrayList<>();
            List<MiniaudioSoundBuffer> newOwned = new ArrayList<>();

            for (RawAsset raw : discovered.values()) {
                MiniaudioResourceManager.DecodedPcm dec = MiniaudioResourceManager.decodeMemoryNative(raw.bytes());
                if (dec == null) continue;
                if (raw.kind() != TrackKind.THUNDER) {
                    dec = conditionSeamlessLoopFloat32(dec);
                }
                MiniaudioSoundBuffer buf = MiniaudioSoundBuffer.createFloat32(dec.pcm(), dec.format());
                if (buf == null) continue;
                newOwned.add(buf);
                switch (raw.kind()) {
                    case THUNDER -> newThunder.add(buf);
                    case RAIN_LIGHT -> newLight.add(buf);
                    case RAIN_HEAVY -> newHeavy.add(buf);
                    case WIND -> newWind.add(buf);
                }
                LOGGER.info("[WeatherAudioEngine] Loaded {} [{} @ {} Hz, {}ch] -> {}",
                        raw.key(),
                        dec.format().getSampleSizeInBits() + "-bit " + dec.format().getEncoding(),
                        Math.round(dec.format().getSampleRate()),
                        dec.format().getChannels(),
                        raw.kind());
            }

            synchronized (stateLock) {
                lightRainPool.clear();
                heavyRainPool.clear();
                thunderPool.clear();
                windPool.clear();
                for (MiniaudioSoundBuffer old : allOwnedBuffers) {
                    if (old != null) old.release();
                }
                allOwnedBuffers.clear();

                allOwnedBuffers.addAll(newOwned);
                thunderPool.addAll(newThunder);
                windPool.addAll(newWind);
                lightRainPool.addAll(newLight.isEmpty() ? newHeavy : newLight);
                heavyRainPool.addAll(newHeavy.isEmpty() ? newLight : newHeavy);
                scanned = true;
            }
        } catch (Throwable t) {
            LOGGER.warn("[WeatherAudioEngine] Asset discovery error: {}", t.getMessage());
            scanned = true;
        }
    }

    private enum TrackKind {
        THUNDER,
        RAIN_LIGHT,
        RAIN_HEAVY,
        WIND
    }

    private record RawAsset(String key, byte[] bytes, TrackKind kind) {
    }
}
