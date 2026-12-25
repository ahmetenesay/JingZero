package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.vkl.VKLNative;
import net.chiretallyn.vkl.VklLoader;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>OpenVklAtmosphereEngine</h1>
 * Real-Time Intel OpenVKL 2.0 Multi-Attribute 3D Volumetric Field Engine powering:
 * <ul>
 *   <li><b>Explosion Fireballs &amp; Rising Charcoal Smoke Mushrooms:</b> Thermal buoyancy, vortex-ring expansion,
 *       incandescent blackbody fire temperature ({@code .g}) radiating from inside/behind swirling dark soot ({@code .r}),
 *       and ground shockwave dust rings.</li>
 *   <li><b>Hand-Break &amp; Impact Mineral Dust Clouds:</b> Block-colored 3D volumetric mineral dust puffs
 *       ({@code .b} = albedo luminance, {@code .a} = warm/cool mineral tint) advected by {@code WindFieldSystem}.</li>
 *   <li><b>Atmospheric Ground Mist &amp; Troposphere Haze:</b> Optional OpenVKL hybrid atmospheric field.</li>
 * </ul>
 * <p>
 * Uses a camera-anchored {@code 96x48x96} (1.0 block/voxel) {@code VK_FORMAT_R16G16B16A16_SFLOAT} 3D {@code VkImage}
 * backed by a native Intel OpenVKL 2.0 multi-attribute {@code structuredRegular} volume (Attribute 0: optical density,
 * Attribute 1: fire temperature) uploaded asynchronously with zero Render Thread stalls.
 */
public final class OpenVklAtmosphereEngine {

    public static final int VOL_X = 128;
    public static final int VOL_Y = 64;
    public static final int VOL_Z = 128;
    public static final float VOXEL_SPACING_M = 2.5f;
    public static final float WORLD_EXTENT_X = VOL_X * VOXEL_SPACING_M; // 320m (+-160m = 10 chunks)
    public static final float WORLD_EXTENT_Y = VOL_Y * VOXEL_SPACING_M; // 160m (+-80m)
    public static final float WORLD_EXTENT_Z = VOL_Z * VOXEL_SPACING_M; // 320m (+-160m = 10 chunks)

    private static final Logger LOGGER = LogManager.getLogger("JingZero-OpenVKL");
    private static final OpenVklAtmosphereEngine INSTANCE = new OpenVklAtmosphereEngine();
    private static final int TOTAL_VOXELS = VOL_X * VOL_Y * VOL_Z; // 442,368 voxels
    private static final int CHANNELS = 4; // RGBA16F: R=density, G=fireTemp, B=albedoLum, A=dustWarmth
    private static final int TOTAL_HALF_SHORTS = TOTAL_VOXELS * CHANNELS;
    private static final long STAGING_BYTES = (long) TOTAL_HALF_SHORTS * 2L; // 3.53 MB

    private static final int MAX_SMOKE_PLUMES = 24;
    private static final int MAX_DUST_PUFFS = 48;

    private final AtomicBoolean workerRunning = new AtomicBoolean(false);
    private final short[] readyHalfVoxels = new short[TOTAL_HALF_SHORTS];
    private final short[] scratchHalfVoxels = new short[TOTAL_HALF_SHORTS];
    private final ExecutorService vklExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "JingZero-OpenVKL-Volumetrics");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private final List<SmokePlume> smokePlumes = new ArrayList<>(MAX_SMOKE_PLUMES);
    private final List<ExplosionShockwave> shockwaves = new ArrayList<>(MAX_SMOKE_PLUMES);
    private volatile boolean vklNativeReady = false;
    private volatile boolean gpuVolumeReady = false;
    private volatile boolean uploadPending = false;

    private MemorySegment vklDevice = MemorySegment.NULL;
    private MemorySegment vklVolume = MemorySegment.NULL;
    private MemorySegment vklSampler = MemorySegment.NULL;
    private final List<DustPuff> dustPuffs = new ArrayList<>(MAX_DUST_PUFFS);
    private volatile int volumetricDeviceMode = 0; // 0=GPU only (+on-demand VKL smoke/dust/fire), 1=Hybrid, 2=CPU OpenVKL
    private MemorySegment vklDensityData = MemorySegment.NULL;
    private Arena vklArena = null;
    private MemorySegment vklFireData = MemorySegment.NULL;
    private MemorySegment vklAttrArrayData = MemorySegment.NULL;

    private MemorySegment vkDevice = MemorySegment.NULL;
    private MemorySegment volImage = MemorySegment.NULL;
    private MemorySegment volMemory = MemorySegment.NULL;
    private MemorySegment volImageView = MemorySegment.NULL;
    private MemorySegment volSampler = MemorySegment.NULL;
    private VulkanVramCleaner.VulkanBufferCarrier stagingBuffer = null;
    private MemorySegment mappedStaging = MemorySegment.NULL;
    private boolean volLayoutInitialized = false;
    private long lastDispatchFrame = -1000L;
    private float lastCamX = Float.NaN, lastCamY = Float.NaN, lastCamZ = Float.NaN;

    private final Object smokeLock = new Object();
    private MemorySegment vklHostDensityFloats = MemorySegment.NULL;
    private MemorySegment vklHostFireFloats = MemorySegment.NULL;
    private volatile boolean smokeFinalZeroFlushPending = false;
    private volatile boolean weatherMistWasActive = false;
    private volatile float lastUpdateTimeSec = 0.0f;

    private static void accumulateEventsAtVoxel(
            SmokePlume[] plumes,
            DustPuff[] puffs,
            float wx, float wy, float wz,
            float nowSec, float windVelX, float windVelZ,
            float[] outRgba) {
        float totalDens = 0.0f;
        float totalFire = 0.0f;
        float weightedLum = 0.0f;
        float weightedWarm = 0.0f;

        // 1. Explosion Fireballs, Rising Mushroom Clouds (Stem + Cap) & Ground Shockwave Dust Rings
        for (SmokePlume p : plumes) {
            float env = p.currentEnvelope(nowSec);
            if (env <= 0.002f) continue;

            float age = p.age(nowSec);
            float lifeFrac = Math.min(1.0f, age / Math.max(0.1f, p.maxLifetimeSec));
            float cx = (float) p.originX + windVelX * age * 0.60f;
            float cy = p.currentCenterY(nowSec);
            float cz = (float) p.originZ + windVelZ * age * 0.60f;
            float rad = p.currentRadius(nowSec);
            float powerScale = Math.max(0.5f, Math.min(3.5f, p.initialRadius / 3.5f));

            float dx = wx - cx;
            float dy = wy - cy;
            float dz = wz - cz;
            float horiz2 = dx * dx + dz * dz;
            float cutoff = rad * 2.45f;

            // (A) Rising buoyant mushroom cap (wide oblate dome + toroidal vortex rim)
            float capDens = 0.0f;
            if (horiz2 + dy * dy * 1.4f <= cutoff * cutoff) {
                float normR2 = (horiz2 + dy * dy * 2.25f) / Math.max(0.25f, rad * rad);
                float falloff = (float) Math.exp(-normR2 * 1.35f);
                // Toroidal rim thickening for mushroom cap overhang
                float hDist = (float) Math.sqrt(Math.max(0.0f, horiz2));
                float rimDist = hDist - rad * 0.62f;
                float rimBoost = 1.0f + 0.55f * powerScale * (float) Math.exp(-(rimDist * rimDist + dy * dy * 2.2f) / Math.max(0.3f, rad * rad * 0.22f));
                float curl = (float) (0.64 + 0.36 * Math.sin(wx * 0.42f + p.curlSeed + age * 1.8f)
                        * Math.cos(wz * 0.40f - wy * 0.36f + age * 1.4f));
                capDens = p.peakDensity * env * falloff * rimBoost * curl;
            }

            // (B) Towering Mushroom Stem / Rising Column connecting blast origin to cap
            float stemDens = 0.0f;
            if (p.initialRadius >= 2.2f && wy >= (float) p.originY - 1.5f && wy <= cy + rad * 0.15f) {
                float stemHeight = Math.max(1.0f, cy - (float) p.originY);
                float hFrac = Math.max(0.0f, Math.min(1.0f, (wy - (float) p.originY) / stemHeight));
                float stemRad = Math.max(1.8f, p.initialRadius * (0.28f + 0.14f * lifeFrac)) * (1.20f - 0.32f * hFrac + 0.24f * hFrac * hFrac);
                float stemWobbleX = (float) Math.sin(wy * 0.28f - age * 2.0f + p.curlSeed) * 0.65f * powerScale;
                float stemWobbleZ = (float) Math.cos(wy * 0.26f - age * 1.8f + p.curlSeed) * 0.65f * powerScale;
                float sdx = (wx - ((float) p.originX + windVelX * age * 0.35f * hFrac + stemWobbleX));
                float sdz = (wz - ((float) p.originZ + windVelZ * age * 0.35f * hFrac + stemWobbleZ));
                float sHoriz2 = sdx * sdx + sdz * sdz;
                if (sHoriz2 <= stemRad * stemRad * 3.0f) {
                    float sFalloff = (float) Math.exp(-(sHoriz2) / Math.max(0.35f, stemRad * stemRad));
                    float sCurl = (float) (0.70 + 0.30 * Math.sin(wy * 0.55f - age * 2.8f + p.curlSeed));
                    stemDens = p.peakDensity * 0.92f * env * sFalloff * sCurl;
                }
            }

            float smokeD = Math.max(capDens, stemDens);
            // Real 3D Fireball + Rising Flame Tongues + Mushroom Underside Glow (evaluated independently so flames lick out of smoke!)
            float fireEnv = p.currentFireEnvelope(nowSec);
            float fireD = 0.0f;
            if (fireEnv > 0.004f) {
                float fireCutoff = rad * 1.75f;
                if (horiz2 <= fireCutoff * fireCutoff && wy >= (float) p.originY - 1.5f && wy <= cy + rad * 0.65f) {
                    float fCenterY = (float) p.originY + Math.min(rad * 0.65f, (cy - (float) p.originY) * 0.42f);
                    float fDy = wy - fCenterY;
                    float fRad = Math.max(1.2f, rad * (0.68f + 0.14f * (float) Math.sin(age * 6.5f + p.curlSeed)));
                    float fNorm2 = (horiz2 + fDy * fDy * 0.62f) / (fRad * fRad);
                    float coreFire = (float) Math.exp(-fNorm2 * 1.35f);

                    // Rising roaring flame column from blast center up into mushroom cap
                    float colRad = Math.max(0.9f, p.initialRadius * (0.48f + 0.18f * lifeFrac));
                    float hFracFire = Math.max(0.0f, Math.min(1.0f, (wy - (float) p.originY) / Math.max(1.0f, cy - (float) p.originY)));
                    float colFalloff = (float) Math.exp(-horiz2 / (colRad * colRad)) * (1.0f - 0.35f * hFracFire);

                    // Animated turbulent flame tongues (azimuthal + vertical upward lick)
                    double angle = Math.atan2(dz, dx);
                    float tongues = (float) (0.58 + 0.42 * Math.sin(angle * 5.0 + wy * 0.72f - age * 8.5f + p.curlSeed)
                            * Math.cos(wx * 0.85f - wz * 0.85f - age * 6.2f));
                    float flicker = (float) (0.74 + 0.26 * Math.sin(wx * 1.15f - wy * 1.35f + age * 11.0f + p.curlSeed));
                    fireD = p.peakFireTemp * fireEnv * Math.max(coreFire, colFalloff * 0.85f) * tongues * flicker;
                }
            }

            if (smokeD > 0.002f || fireD > 0.004f) {
                // Carve heavy soot slightly inside the hottest flame core so fire burns visibly through smoke
                float effectiveSmokeD = (fireD > 0.35f)
                        ? smokeD * Math.max(0.28f, 1.0f - fireD * 0.20f)
                        : smokeD;
                // Super-dense matte dark-gray smoke (neutral warmth=0.0 so smoke is rich charcoal/dark-gray)
                float sootLum = Math.min(0.18f, 0.08f + 0.03f * powerScale + 0.05f * (1.0f - env));
                totalDens += effectiveSmokeD;
                totalFire += fireD;
                weightedLum += effectiveSmokeD * sootLum;
                // Keep warmth near 0.0 for matte dark gray smoke; fireGlow provides warm lighting from inside
            }

            // (C) Expanding low-altitude ground shockwave dust torus (first 4.5 seconds)
            if (age < 4.5f) {
                float ringDy = wy - (float) (p.originY + 0.55 + age * 0.25);
                if (Math.abs(ringDy) < 3.2f) {
                    float ringRad = p.initialRadius * (0.75f + age * 1.25f);
                    float hDist = (float) Math.sqrt(Math.max(0.0f, horiz2));
                    float tubeDist = hDist - ringRad;
                    float tubeR = 1.15f + age * 0.35f;
                    float tubeNorm2 = (tubeDist * tubeDist + ringDy * ringDy * 1.35f) / (tubeR * tubeR);
                    if (tubeNorm2 < 4.5f) {
                        float ringFade = (1.0f - age / 4.5f);
                        float ringD = p.peakDensity * 0.52f * ringFade * ringFade * (float) Math.exp(-tubeNorm2 * 1.55f);
                        totalDens += ringD;
                        weightedLum += ringD * 0.24f; // Matte gray-ash shockwave ring
                    }
                }
            }
        }

        // 2. Block-Break Mineral Dust Puffs (colored to exact broken block!)
        for (DustPuff dp : puffs) {
            float age = dp.age(nowSec);
            if (age >= dp.maxLifetimeSec) continue;
            float t = age / dp.maxLifetimeSec;
            float env = Math.min(1.0f, (age + 0.03f) / 0.14f) * (1.0f - t) * (1.0f - t);
            if (env <= 0.004f) continue;

            float cx = (float) dp.originX + windVelX * age * 0.45f;
            float cy = (float) dp.originY - 0.18f * age * age + 0.22f * age; // Slight pop then mineral settling
            float cz = (float) dp.originZ + windVelZ * age * 0.45f;
            float rad = 0.58f + 1.25f * (float) Math.sqrt(t);

            float dx = wx - cx;
            float dy = wy - cy;
            float dz = wz - cz;
            float d2 = dx * dx + dy * dy + dz * dz;
            if (d2 > (rad * 2.1f) * (rad * 2.1f)) continue;

            float norm2 = d2 / Math.max(0.15f, rad * rad);
            float swirl = (float) (0.70 + 0.30 * Math.sin(wx * 1.8f + dp.curlSeed + age * 2.5f)
                    * Math.cos(wz * 1.7f - wy * 1.4f));
            float dustD = dp.peakDensity * env * (float) Math.exp(-norm2 * 1.55f) * swirl;
            totalDens += dustD;
            weightedLum += dustD * dp.albedoLum;
            weightedWarm += dustD * dp.warmth;
            if (dp.emissiveFire > 0.0f) {
                totalFire += dp.emissiveFire * env * (float) Math.exp(-norm2 * 2.1f);
            }
        }

        if (totalDens > 1e-4f) {
            outRgba[0] = Math.min(8.0f, totalDens);
            outRgba[1] = Math.min(5.0f, totalFire);
            outRgba[2] = Math.max(0.06f, Math.min(0.96f, weightedLum / totalDens));
            outRgba[3] = Math.max(-1.0f, Math.min(1.0f, weightedWarm / totalDens));
        } else if (totalFire > 1e-4f) {
            outRgba[0] = 0.0f;
            outRgba[1] = Math.min(5.0f, totalFire);
            outRgba[2] = 0.20f;
            outRgba[3] = 0.45f;
        }
    }

    private boolean hasActiveWeatherMist() {
        var ws = net.chiretallyn.jing_zero.physics.WeatherSystem.getInstance();
        return ws.getRainStrength() > 0.22f || ws.getThunderStrength() > 0.15f;
    }

    public boolean isActive() {
        return (volumetricDeviceMode != 0 || hasActiveVolumetricEvents() || hasActiveWeatherMist() || smokeFinalZeroFlushPending) && gpuVolumeReady;
    }

    private OpenVklAtmosphereEngine() {
    }

    public static OpenVklAtmosphereEngine getInstance() {
        return INSTANCE;
    }

    public int getVolumetricDeviceMode() {
        return volumetricDeviceMode;
    }

    public void setVolumetricDeviceMode(int mode) {
        this.volumetricDeviceMode = Math.max(0, Math.min(2, mode));
    }

    public boolean hasActiveVolumetricEvents() {
        synchronized (smokeLock) {
            return !smokePlumes.isEmpty() || !dustPuffs.isEmpty();
        }
    }

    public boolean isNativeVklActive() {
        return vklNativeReady;
    }

    public boolean hasActiveSmoke() {
        synchronized (smokeLock) {
            return !smokePlumes.isEmpty();
        }
    }

    public int getActiveDustCount() {
        synchronized (smokeLock) {
            return dustPuffs.size();
        }
    }

    public int getActiveSmokeCount() {
        synchronized (smokeLock) {
            return smokePlumes.size();
        }
    }

    /**
     * Spawns a full 3D volumetric explosion fireball + dark swirling soot mushroom + ground shockwave dust ring.
     */
    public void spawnExplosionSmoke(double x, double y, double z, float explosionRadius, int brokenBlocksCount) {
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (!cfg.explosionSmokeVklEnabled) {
            return;
        }
        float r = Math.max(2.6f, Math.min(38.0f, 1.8f + explosionRadius * 0.52f + Math.min(2.5f, brokenBlocksCount * 0.02f)));
        float lifeSec = 14.0f + Math.min(76.0f, explosionRadius * 1.45f);
        float powerBoost = Math.max(0.8f, Math.min(3.5f, explosionRadius / 3.5f));
        float density = (3.10f + 0.85f * powerBoost) * cfg.explosionSmokeDensityScale;
        float fireTemp = (3.40f + 1.05f * powerBoost) * cfg.explosionSmokeDensityScale;
        float rise = 4.5f + Math.min(22.0f, explosionRadius * 0.42f);
        float seed = (float) (ThreadLocalRandom.current().nextDouble() * 6.2831853);
        synchronized (smokeLock) {
            while (smokePlumes.size() >= MAX_SMOKE_PLUMES) {
                smokePlumes.remove(0);
            }
            smokePlumes.add(new SmokePlume(x, y, z, r, lastUpdateTimeSec, lifeSec, density, fireTemp, rise, seed));
            while (shockwaves.size() >= MAX_SMOKE_PLUMES) {
                shockwaves.remove(0);
            }
            shockwaves.add(new ExplosionShockwave(x, y, z, Math.max(0.5f, explosionRadius), lastUpdateTimeSec));
            smokeFinalZeroFlushPending = true;
        }
        lastDispatchFrame = -1000L;
    }

    /**
     * Spawns a 3D block-colored volumetric mineral dust cloud (replacing flat 2D Minecraft break particles).
     */
    public void spawnBlockBreakDust(
            double x, double y, double z,
            float r, float g, float b,
            float opacityScale,
            boolean emissive) {
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (!cfg.explosionSmokeVklEnabled) {
            return;
        }
        float lum = Math.max(0.14f, Math.min(0.94f, 0.299f * r + 0.587f * g + 0.114f * b));
        float warmth = Math.max(-1.0f, Math.min(1.0f, (r - b) * 2.2f));
        float density = Math.max(0.25f, Math.min(2.2f, 0.92f * opacityScale * cfg.explosionSmokeDensityScale));
        float lifeSec = 1.85f + ThreadLocalRandom.current().nextFloat() * 0.85f;
        float fire = emissive ? 0.85f : 0.0f;
        float seed = (float) (ThreadLocalRandom.current().nextDouble() * 6.2831853);
        synchronized (smokeLock) {
            while (dustPuffs.size() >= MAX_DUST_PUFFS) {
                dustPuffs.remove(0);
            }
            dustPuffs.add(new DustPuff(x, y, z, lastUpdateTimeSec, lifeSec, density, lum, warmth, fire, seed));
            smokeFinalZeroFlushPending = true;
        }
        lastDispatchFrame = -1000L;
    }

    public void spawnDragonFireballImplosion(double x, double y, double z, float power, int hexColor) {
        float rLin = (float) Math.pow(((hexColor >> 16) & 0xFF) / 255.0, 2.2);
        float gLin = (float) Math.pow(((hexColor >> 8) & 0xFF) / 255.0, 2.2);
        float bLin = (float) Math.pow((hexColor & 0xFF) / 255.0, 2.2);
        float seed = (float) (ThreadLocalRandom.current().nextDouble() * 6.2831853);
        synchronized (smokeLock) {
            while (shockwaves.size() >= MAX_SMOKE_PLUMES) {
                shockwaves.remove(0);
            }
            shockwaves.add(new ExplosionShockwave(
                    x, y, z, Math.max(2.0f, power), lastUpdateTimeSec,
                    1 /* implosion */, rLin, gLin, bLin));
            while (smokePlumes.size() >= MAX_SMOKE_PLUMES) {
                smokePlumes.remove(0);
            }
            smokePlumes.add(new SmokePlume(x, y, z, 3.8f, lastUpdateTimeSec, 9.5f, 1.85f, 2.2f, 1.35f, seed));
            smokeFinalZeroFlushPending = true;
        }
        lastDispatchFrame = -1000L;
    }

    public void clearSmokePlumes() {
        synchronized (smokeLock) {
            smokePlumes.clear();
            dustPuffs.clear();
            shockwaves.clear();
            smokeFinalZeroFlushPending = false;
        }
    }

    /**
     * Fills CameraUBO shockwave uniform slots (12 floats):
     * out12[0..2] = world center, out12[3] = current 3D sphere radius,
     * out12[4] = HDR flash lumen, out12[5] = spherical shock alpha,
     * out12[6] = explosion power, out12[7] = shell thickness (m),
     * out12[8..10] = linear custom RGB, out12[11] = mode (0=normal, 1=implosion, 2=custom explosion).
     */
    public void fillPrimaryShockwaveUniforms(float[] out12) {
        if (out12 == null || out12.length < 8) {
            return;
        }
        Arrays.fill(out12, 0.0f);
        float nowSec = this.lastUpdateTimeSec;
        synchronized (smokeLock) {
            if (shockwaves.isEmpty()) {
                return;
            }
            ExplosionShockwave best = null;
            float bestScore = -1.0f;
            for (int i = 0; i < shockwaves.size(); i++) {
                ExplosionShockwave sw = shockwaves.get(i);
                if (sw.isExpired(nowSec)) {
                    continue;
                }
                float flash = sw.currentFlashLumen(nowSec);
                float alpha = sw.currentShockAlpha(nowSec);
                float score = flash + alpha * 4.0f;
                if (score > bestScore) {
                    bestScore = score;
                    best = sw;
                }
            }
            if (best != null && bestScore > 0.0005f) {
                out12[0] = (float) best.originX;
                out12[1] = (float) best.originY;
                out12[2] = (float) best.originZ;
                out12[3] = best.currentRadius(nowSec);
                out12[4] = best.currentFlashLumen(nowSec);
                out12[5] = best.currentShockAlpha(nowSec);
                out12[6] = best.power;
                out12[7] = best.currentShellThickness(nowSec);
                if (out12.length >= 12) {
                    out12[8] = best.colorR;
                    out12[9] = best.colorG;
                    out12[10] = best.colorB;
                    out12[11] = (float) best.mode;
                }
            }
        }
    }

    /**
     * Evaluates instantaneous volumetric smoke/dust density at a world point (backwards-compatible test helper).
     */
    public float evaluateSmokeDensityAt(float wx, float wy, float wz, float nowSec, float windVelX, float windVelZ) {
        float[] rgba = new float[4];
        evaluateVolumetricEventsAt(wx, wy, wz, nowSec, windVelX, windVelZ, rgba);
        return rgba[0];
    }

    /**
     * Evaluates all 4 physical OpenVKL channels {@code [density, fireTemp, albedoLum, warmth]} at world XYZ.
     */
    public void evaluateVolumetricEventsAt(
            float wx, float wy, float wz, float nowSec, float windVelX, float windVelZ, float[] outRgba4) {
        SmokePlume[] pSnap;
        DustPuff[] dSnap;
        synchronized (smokeLock) {
            pSnap = smokePlumes.isEmpty() ? new SmokePlume[0] : smokePlumes.toArray(new SmokePlume[0]);
            dSnap = dustPuffs.isEmpty() ? new DustPuff[0] : dustPuffs.toArray(new DustPuff[0]);
        }
        outRgba4[0] = 0.0f;
        outRgba4[1] = 0.0f;
        outRgba4[2] = 0.25f;
        outRgba4[3] = 0.0f;
        accumulateEventsAtVoxel(pSnap, dSnap, wx, wy, wz, nowSec, windVelX, windVelZ, outRgba4);
    }

    public void updateAndRecordUpload(
            MemorySegment cmd, Arena arena, long frameCounter,
            float camX, float camY, float camZ, float rainStrength, float cloudCoverage, float timeSec) {
        this.lastUpdateTimeSec = timeSec;
        if (hasActiveVolumetricEvents() || !shockwaves.isEmpty()) {
            synchronized (smokeLock) {
                smokePlumes.removeIf(p -> p.isExpired(timeSec));
                dustPuffs.removeIf(d -> d.isExpired(timeSec));
                shockwaves.removeIf(s -> s.isExpired(timeSec));
            }
        }
        boolean weatherMistNow = hasActiveWeatherMist();
        if (weatherMistWasActive && !weatherMistNow) {
            smokeFinalZeroFlushPending = true;
        }
        weatherMistWasActive = weatherMistNow;

        boolean activeEvents = hasActiveVolumetricEvents() || weatherMistNow;
        if (!gpuVolumeReady || (volumetricDeviceMode == 0 && !activeEvents && !smokeFinalZeroFlushPending)) {
            return;
        }

        // 1. Non-blocking vkCmdCopyBufferToImage upload whenever background OpenVKL worker finished
        if (uploadPending && cmd != null && !cmd.equals(MemorySegment.NULL) && !mappedStaging.equals(MemorySegment.NULL)) {
            uploadPending = false;
            if (!activeEvents && smokeFinalZeroFlushPending) {
                smokeFinalZeroFlushPending = false;
            }
            synchronized (readyHalfVoxels) {
                MemorySegment.copy(readyHalfVoxels, 0, mappedStaging, ValueLayout.JAVA_SHORT, 0L, TOTAL_HALF_SHORTS);
            }
            long cmdAddr = cmd.address();
            var sched = net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.getInstance();
            MemorySegment bar = sched.borrowImageBarrierArray(1);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    bar, 0, volImage.address(),
                    volLayoutInitialized ? 5 : 0, 7 /* TRANSFER_DST */,
                    volLayoutInitialized ? Vulkan.VK_ACCESS_SHADER_READ_BIT() : 0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                    1, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR(),
                    Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                    0, 0, 0L, 0, 0L, 1, bar.address());

            MemorySegment region = VkBufferImageCopy.allocate(arena);
            region.fill((byte) 0);
            MemorySegment sub = VkBufferImageCopy.imageSubresource(region);
            VkImageSubresourceLayers.aspectMask(sub, 1);
            VkImageSubresourceLayers.mipLevel(sub, 0);
            VkImageSubresourceLayers.baseArrayLayer(sub, 0);
            VkImageSubresourceLayers.layerCount(sub, 1);
            MemorySegment ext = VkBufferImageCopy.imageExtent(region);
            VkExtent3D.width(ext, VOL_X);
            VkExtent3D.height(ext, VOL_Y);
            VkExtent3D.depth(ext, VOL_Z);
            Vulkan.vkCmdCopyBufferToImage(cmd, stagingBuffer.buffer(), volImage, 7 /* TRANSFER_DST */, 1, region);

            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    bar, 0, volImage.address(),
                    7 /* TRANSFER_DST */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                    Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    1, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR(),
                    0, 0, 0L, 0, 0L, 1, bar.address());
            volLayoutInitialized = true;
        }

        // 2. Schedule async background OpenVKL volume update (every frame during active explosions/dust!)
        int interval = HybridWorkloadScheduler.getInstance().getRecommendedOpenVklUpdateIntervalFrames();
        if (activeEvents) {
            interval = 1;
        } else if (smokeFinalZeroFlushPending) {
            interval = 0;
        }
        float moveSq = Float.isNaN(lastCamX) ? 1e6f
                : ((camX - lastCamX) * (camX - lastCamX) + (camY - lastCamY) * (camY - lastCamY) + (camZ - lastCamZ) * (camZ - lastCamZ));
        if ((frameCounter - lastDispatchFrame >= interval || moveSq > 16.0f) && workerRunning.compareAndSet(false, true)) {
            lastDispatchFrame = frameCounter;
            lastCamX = camX;
            lastCamY = camY;
            lastCamZ = camZ;
            final float fCx = camX, fCy = camY, fCz = camZ;
            final float fRain = rainStrength, fCov = cloudCoverage, fTime = timeSec;
            vklExecutor.execute(() -> {
                try {
                    evaluateAtmosphereVolumeAsync(fCx, fCy, fCz, fRain, fCov, fTime);
                    uploadPending = true;
                } catch (Throwable ignored) {
                } finally {
                    workerRunning.set(false);
                }
            });
        }
    }

    public synchronized boolean ensureInitialized(VulkanContext ctx) {
        if (gpuVolumeReady) return true;
        if (ctx == null || !ctx.isInitialized()) return false;
        this.vkDevice = ctx.getDevice();
        if (vkDevice == null || vkDevice.equals(MemorySegment.NULL)) return false;

        // 1. Prime Intel OpenVKL 2.0 native CPU multi-attribute structuredRegular volume (Attr 0: Density, Attr 1: Fire Temp)
        if (!vklNativeReady && VklLoader.isAvailable()) {
            try {
                vklArena = TbbArena.ofShared();
                vklDevice = VKLNative.vklNewDevice(vklArena.allocateFrom("cpu"));
                if (!vklDevice.equals(MemorySegment.NULL)) {
                    VKLNative.vklCommitDevice(vklDevice);
                    vklHostDensityFloats = vklArena.allocate((long) TOTAL_VOXELS * 4L, 16L);
                    vklHostFireFloats = vklArena.allocate((long) TOTAL_VOXELS * 4L, 16L);
                    vklHostDensityFloats.fill((byte) 0);
                    vklHostFireFloats.fill((byte) 0);

                    vklVolume = VKLNative.vklNewVolume(vklArena, vklDevice, vklArena.allocateFrom("structuredRegular"));
                    VKLNative.vklSetVec3i(vklVolume, vklArena.allocateFrom("dimensions"), VOL_X, VOL_Y, VOL_Z);
                    VKLNative.vklSetVec3f(vklVolume, vklArena.allocateFrom("gridOrigin"),
                            -WORLD_EXTENT_X * 0.5f, -WORLD_EXTENT_Y * 0.5f, -WORLD_EXTENT_Z * 0.5f);
                    VKLNative.vklSetVec3f(vklVolume, vklArena.allocateFrom("gridSpacing"),
                            VOXEL_SPACING_M, VOXEL_SPACING_M, VOXEL_SPACING_M);

                    vklDensityData = VKLNative.vklNewData(vklArena, vklDevice, TOTAL_VOXELS,
                            VKLNative.VKL_FLOAT(), vklHostDensityFloats, VKLNative.VKL_DATA_SHARED_BUFFER(), 4L);
                    vklFireData = VKLNative.vklNewData(vklArena, vklDevice, TOTAL_VOXELS,
                            VKLNative.VKL_FLOAT(), vklHostFireFloats, VKLNative.VKL_DATA_SHARED_BUFFER(), 4L);

                    // Bind multi-attribute VKL_DATA array [density, fireTemperature] (with single-attr fallback)
                    try {
                        MemorySegment ptrArr = vklArena.allocate(ValueLayout.ADDRESS, 2L);
                        ptrArr.setAtIndex(ValueLayout.ADDRESS, 0L, vklDensityData);
                        ptrArr.setAtIndex(ValueLayout.ADDRESS, 1L, vklFireData);
                        vklAttrArrayData = VKLNative.vklNewData(vklArena, vklDevice, 2L,
                                VKLNative.VKL_DATA(), ptrArr, VKLNative.VKL_DATA_DEFAULT(), 8L);
                        VKLNative.vklSetData(vklVolume, vklArena.allocateFrom("data"), vklAttrArrayData);
                    } catch (Throwable singleAttrFallback) {
                        VKLNative.vklSetData(vklVolume, vklArena.allocateFrom("data"), vklDensityData);
                    }

                    VKLNative.vklCommit(vklVolume);
                    vklSampler = VKLNative.vklNewSampler(vklArena, vklVolume);
                    VKLNative.vklCommit(vklSampler);
                    vklNativeReady = true;
                    LOGGER.info("[OpenVklAtmosphereEngine] Intel OpenVKL 2.0 multi-attribute 96x48x96 RGBA16F volume armed (attrs={}).",
                            VKLNative.vklGetNumAttributes(vklVolume));
                }
            } catch (Throwable t) {
                LOGGER.warn("[OpenVklAtmosphereEngine] OpenVKL native init fallback ({}); using procedural 3D field.", t.getMessage());
                vklNativeReady = false;
            }
        }

        // 2. Create Vulkan 3D VkImage (96x48x96 VK_FORMAT_R16G16B16A16_SFLOAT = 97) + ImageView + Linear Sampler
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

            MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
            imgInfo.fill((byte) 0);
            VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
            VkImageCreateInfo.imageType(imgInfo, 2 /* VK_IMAGE_TYPE_3D */);
            VkImageCreateInfo.format(imgInfo, 97 /* VK_FORMAT_R16G16B16A16_SFLOAT */);
            MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
            VkExtent3D.width(ext, VOL_X);
            VkExtent3D.height(ext, VOL_Y);
            VkExtent3D.depth(ext, VOL_Z);
            VkImageCreateInfo.mipLevels(imgInfo, 1);
            VkImageCreateInfo.arrayLayers(imgInfo, 1);
            VkImageCreateInfo.samples(imgInfo, 1);
            VkImageCreateInfo.tiling(imgInfo, 0 /* OPTIMAL */);
            VkImageCreateInfo.usage(imgInfo, 2 /* TRANSFER_DST */ | 4 /* SAMPLED */);
            VkImageCreateInfo.sharingMode(imgInfo, 0);
            VkImageCreateInfo.initialLayout(imgInfo, 0 /* UNDEFINED */);

            MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImage(vkDevice, imgInfo, vkAlloc, pImg) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volImage = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0L));

            MemorySegment reqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetImageMemoryRequirements(vkDevice, volImage, reqs);
            int memType = ctx.findMemoryType(VkMemoryRequirements.memoryTypeBits(reqs), 1 /* DEVICE_LOCAL */);
            if (memType < 0) memType = ctx.findMemoryType(VkMemoryRequirements.memoryTypeBits(reqs), 0);

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            allocInfo.fill((byte) 0);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(reqs));
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkAllocateMemory(vkDevice, allocInfo, vkAlloc, pMem) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volMemory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0L));
            Vulkan.vkBindImageMemory(vkDevice, volImage, volMemory, 0L);

            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
            viewInfo.fill((byte) 0);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.image(viewInfo, volImage);
            VkImageViewCreateInfo.viewType(viewInfo, 2 /* VK_IMAGE_VIEW_TYPE_3D */);
            VkImageViewCreateInfo.format(viewInfo, 97 /* VK_FORMAT_R16G16B16A16_SFLOAT */);
            MemorySegment sr = VkImageViewCreateInfo.subresourceRange(viewInfo);
            VkImageSubresourceRange.aspectMask(sr, 1 /* COLOR */);
            VkImageSubresourceRange.baseMipLevel(sr, 0);
            VkImageSubresourceRange.levelCount(sr, 1);
            VkImageSubresourceRange.baseArrayLayer(sr, 0);
            VkImageSubresourceRange.layerCount(sr, 1);

            MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImageView(vkDevice, viewInfo, vkAlloc, pView) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volImageView = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0L));

            MemorySegment sInfo = VkSamplerCreateInfo.allocate(arena);
            sInfo.fill((byte) 0);
            VkSamplerCreateInfo.sType(sInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
            VkSamplerCreateInfo.magFilter(sInfo, 1 /* LINEAR */);
            VkSamplerCreateInfo.minFilter(sInfo, 1 /* LINEAR */);
            VkSamplerCreateInfo.mipmapMode(sInfo, 0);
            VkSamplerCreateInfo.addressModeU(sInfo, 2 /* CLAMP_TO_EDGE */);
            VkSamplerCreateInfo.addressModeV(sInfo, 2);
            VkSamplerCreateInfo.addressModeW(sInfo, 2);
            VkSamplerCreateInfo.maxAnisotropy(sInfo, 1.0f);
            MemorySegment pSamp = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateSampler(vkDevice, sInfo, vkAlloc, pSamp) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volSampler = MemorySegment.ofAddress(pSamp.get(ValueLayout.JAVA_LONG, 0L));

            stagingBuffer = ctx.allocateBuffer(STAGING_BYTES, 1 /* TRANSFER_SRC */, 2 | 4 /* HOST_VISIBLE | COHERENT */);
            MemorySegment pMap = arena.allocate(Vulkan.C_POINTER);
            VulkanFastCmd.mapMemory(vkDevice.address(), stagingBuffer.memory().address(), 0L, STAGING_BYTES, 0, pMap.address());
            mappedStaging = MemorySegment.ofAddress(pMap.get(ValueLayout.JAVA_LONG, 0L)).reinterpret(STAGING_BYTES);
            mappedStaging.fill((byte) 0);

            ctx.transitionSwapchainImage(volImage, 0, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                    0, Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT());
            volLayoutInitialized = true;
            gpuVolumeReady = true;
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[OpenVklAtmosphereEngine] 3D VkImage init warning: {}", t.getMessage());
            return false;
        }
    }

    private void evaluateAtmosphereVolumeAsync(
            float camX, float camY, float camZ, float rain, float coverage, float timeSec) {
        short[] localHalf = this.scratchHalfVoxels;
        boolean includeAtmo = (volumetricDeviceMode != 0);

        SmokePlume[] plumeSnap;
        DustPuff[] puffSnap;
        synchronized (smokeLock) {
            plumeSnap = smokePlumes.isEmpty() ? new SmokePlume[0] : smokePlumes.toArray(new SmokePlume[0]);
            puffSnap = dustPuffs.isEmpty() ? new DustPuff[0] : dustPuffs.toArray(new DustPuff[0]);
        }

        float[] windVec = new float[3];
        net.chiretallyn.jing_zero.physics.WindFieldSystem.getInstance()
                .sampleWindVelocity(camX, camY, camZ, timeSec, windVec);
        float smokeWindX = windVec[0];
        float smokeWindZ = windVec[2];

        float originX = camX - WORLD_EXTENT_X * 0.5f;
        float originY = camY - WORLD_EXTENT_Y * 0.5f;
        float originZ = camZ - WORLD_EXTENT_Z * 0.5f;

        boolean hasNativeBufs = vklNativeReady
                && vklHostDensityFloats != null && !vklHostDensityFloats.equals(MemorySegment.NULL)
                && vklHostFireFloats != null && !vklHostFireFloats.equals(MemorySegment.NULL);

        var weatherSys = net.chiretallyn.jing_zero.physics.WeatherSystem.getInstance();
        int climateMode = weatherSys.getActiveClimateMode();
        float thunderVal = weatherSys.getThunderStrength();
        float stormDriver = Math.max(rain, thunderVal * 0.85f);
        boolean activeWeatherMist = !weatherSys.isCameraUnderRoof() && stormDriver > 0.22f;

        if (!includeAtmo) {
            if (activeWeatherMist) {
                // Volumetric Storm Mist / Cold Blizzard Spindrift / Arid Desert Sandstorm gusts advected by WindFieldSystem
                float windAdvX = timeSec * (2.6f + smokeWindX * 0.85f);
                float windAdvZ = timeSec * (1.8f + smokeWindZ * 0.85f);
                float baseDensityScale = (climateMode == 2 ? 0.015f : (climateMode == 1 ? 0.011f : 0.0085f))
                        * Math.max(0.0f, Math.min(1.0f, (stormDriver - 0.18f) * 1.25f));
                float atmoLum = (climateMode == 2) ? 0.72f : ((climateMode == 1) ? 0.90f : 0.56f);
                float atmoWarm = (climateMode == 2) ? 0.68f : ((climateMode == 1) ? -0.35f : -0.25f);
                short zeroS = Float.floatToFloat16(0.0f);
                short lumS = Float.floatToFloat16(atmoLum);
                short warmS = Float.floatToFloat16(atmoWarm);

                int vIdx = 0;
                for (int z = 0; z < VOL_Z; z++) {
                    float wzRaw = originZ + (z + 0.5f) * VOXEL_SPACING_M;
                    float wz = wzRaw - windAdvZ;
                    for (int y = 0; y < VOL_Y; y++) {
                        float wy = originY + (y + 0.5f) * VOXEL_SPACING_M;
                        float relY = wy - camY;
                        // Sandstorms & blizzards hug terrain contours strongly; rain mist fills lower valley canopy
                        float yBand = (climateMode == 2)
                                ? (float) Math.exp(-Math.max(0.0, relY - 2.0) / 9.5)
                                : (float) Math.exp(-Math.max(0.0, wy - 64.0) / 20.0);
                        float dBase = baseDensityScale * yBand;
                        for (int x = 0; x < VOL_X; x++) {
                            float wxRaw = originX + (x + 0.5f) * VOXEL_SPACING_M;
                            float wx = wxRaw - windAdvX;
                            float gustA = (float) (0.5 + 0.5 * Math.sin(wx * 0.065 + wz * 0.045));
                            float gustB = (float) (0.5 + 0.5 * Math.cos(wx * 0.13 - wz * 0.11 + wy * 0.07));
                            float d = Math.max(0.0f, Math.min(0.055f, dBase * (0.28f + 0.72f * gustA * gustB)));
                            int hIdx = vIdx * CHANNELS;
                            localHalf[hIdx] = Float.floatToFloat16(d);
                            localHalf[hIdx + 1] = zeroS;
                            localHalf[hIdx + 2] = lumS;
                            localHalf[hIdx + 3] = warmS;
                            if (hasNativeBufs) {
                                vklHostDensityFloats.setAtIndex(ValueLayout.JAVA_FLOAT, vIdx, d);
                                vklHostFireFloats.setAtIndex(ValueLayout.JAVA_FLOAT, vIdx, 0.0f);
                            }
                            vIdx++;
                        }
                    }
                }
            } else {
                // Fast sparse evaluation: zero volume in <0.1ms and ONLY voxelize active plume/dust AABBs!
                Arrays.fill(localHalf, (short) 0);
                if (hasNativeBufs) {
                    vklHostDensityFloats.fill((byte) 0);
                    vklHostFireFloats.fill((byte) 0);
                }
            }
            if (plumeSnap.length > 0 || puffSnap.length > 0) {
                int minVx = VOL_X, maxVx = -1;
                int minVy = VOL_Y, maxVy = -1;
                int minVz = VOL_Z, maxVz = -1;

                for (SmokePlume p : plumeSnap) {
                    float age = p.age(timeSec);
                    float cx = (float) p.originX + smokeWindX * age * 0.60f;
                    float cy = p.currentCenterY(timeSec);
                    float cz = (float) p.originZ + smokeWindZ * age * 0.60f;
                    float rad = Math.max(p.currentRadius(timeSec) * 2.3f, p.initialRadius * (0.75f + Math.min(4.5f, age) * 1.15f) + 3.0f);
                    minVx = Math.min(minVx, (int) Math.floor((cx - rad - originX) / VOXEL_SPACING_M));
                    maxVx = Math.max(maxVx, (int) Math.ceil((cx + rad - originX) / VOXEL_SPACING_M));
                    minVy = Math.min(minVy, (int) Math.floor((Math.min(cy - rad, (float) p.originY - 3.0f) - originY) / VOXEL_SPACING_M));
                    maxVy = Math.max(maxVy, (int) Math.ceil((cy + rad - originY) / VOXEL_SPACING_M));
                    minVz = Math.min(minVz, (int) Math.floor((cz - rad - originZ) / VOXEL_SPACING_M));
                    maxVz = Math.max(maxVz, (int) Math.ceil((cz + rad - originZ) / VOXEL_SPACING_M));
                }
                for (DustPuff dp : puffSnap) {
                    float age = dp.age(timeSec);
                    float cx = (float) dp.originX + smokeWindX * age * 0.45f;
                    float cy = (float) dp.originY;
                    float cz = (float) dp.originZ + smokeWindZ * age * 0.45f;
                    float rad = 4.0f;
                    minVx = Math.min(minVx, (int) Math.floor((cx - rad - originX) / VOXEL_SPACING_M));
                    maxVx = Math.max(maxVx, (int) Math.ceil((cx + rad - originX) / VOXEL_SPACING_M));
                    minVy = Math.min(minVy, (int) Math.floor((cy - rad - originY) / VOXEL_SPACING_M));
                    maxVy = Math.max(maxVy, (int) Math.ceil((cy + rad - originY) / VOXEL_SPACING_M));
                    minVz = Math.min(minVz, (int) Math.floor((cz - rad - originZ) / VOXEL_SPACING_M));
                    maxVz = Math.max(maxVz, (int) Math.ceil((cz + rad - originZ) / VOXEL_SPACING_M));
                }

                final int fMinVx = Math.max(0, minVx);
                final int fMaxVx = Math.min(VOL_X - 1, maxVx);
                final int fMinVy = Math.max(0, minVy);
                final int fMaxVy = Math.min(VOL_Y - 1, maxVy);
                final int fMinVz = Math.max(0, minVz);
                final int fMaxVz = Math.min(VOL_Z - 1, maxVz);

                java.util.stream.IntStream.rangeClosed(fMinVz, fMaxVz).parallel().forEach(z -> {
                    float[] rgba = new float[4];
                    float wz = originZ + (z + 0.5f) * VOXEL_SPACING_M;
                    int zBase = z * VOL_Y * VOL_X;
                    for (int y = fMinVy; y <= fMaxVy; y++) {
                        float wy = originY + (y + 0.5f) * VOXEL_SPACING_M;
                        int yzBase = zBase + y * VOL_X;
                        for (int x = fMinVx; x <= fMaxVx; x++) {
                            float wx = originX + (x + 0.5f) * VOXEL_SPACING_M;
                            rgba[0] = 0.0f;
                            rgba[1] = 0.0f;
                            rgba[2] = 0.25f;
                            rgba[3] = 0.0f;
                            accumulateEventsAtVoxel(plumeSnap, puffSnap, wx, wy, wz, timeSec, smokeWindX, smokeWindZ, rgba);
                            if (rgba[0] > 1e-4f || rgba[1] > 1e-4f) {
                                int vIdx = yzBase + x;
                                int hIdx = vIdx * CHANNELS;
                                float combDens = rgba[0];
                                float combLum = rgba[2];
                                float combWarm = rgba[3];
                                if (activeWeatherMist) {
                                    float mistDens = Float.float16ToFloat(localHalf[hIdx]);
                                    if (mistDens > 1e-5f) {
                                        float mistLum = Float.float16ToFloat(localHalf[hIdx + 2]);
                                        float mistWarm = Float.float16ToFloat(localHalf[hIdx + 3]);
                                        combDens = mistDens + rgba[0];
                                        float invD = 1.0f / Math.max(1e-4f, combDens);
                                        combLum = (mistDens * mistLum + rgba[0] * rgba[2]) * invD;
                                        combWarm = (mistDens * mistWarm + rgba[0] * rgba[3]) * invD;
                                    }
                                }
                                localHalf[hIdx] = Float.floatToFloat16(combDens);
                                localHalf[hIdx + 1] = Float.floatToFloat16(rgba[1]);
                                localHalf[hIdx + 2] = Float.floatToFloat16(combLum);
                                localHalf[hIdx + 3] = Float.floatToFloat16(combWarm);
                                if (hasNativeBufs) {
                                    vklHostDensityFloats.setAtIndex(ValueLayout.JAVA_FLOAT, vIdx, combDens);
                                    vklHostFireFloats.setAtIndex(ValueLayout.JAVA_FLOAT, vIdx, rgba[1]);
                                }
                            }
                        }
                    }
                });
            }
        } else {
            // Full hybrid atmosphere + explosion smoke + dust evaluation
            float windX = timeSec * 1.4f;
            float windZ = timeSec * 0.6f;
            float rainBoost = 1.0f + rain * 1.65f;
            float[] rgba = new float[4];
            int vIdx = 0;
            for (int z = 0; z < VOL_Z; z++) {
                float wzRaw = originZ + (z + 0.5f) * VOXEL_SPACING_M;
                float wz = wzRaw + windZ;
                for (int y = 0; y < VOL_Y; y++) {
                    float wy = originY + (y + 0.5f) * VOXEL_SPACING_M;
                    float groundMist = (float) Math.exp(-Math.max(0.0, wy - 62.0) / 22.0) * 0.015f;
                    float cloudBelt = (float) Math.exp(-Math.pow((wy - 196.0) / 36.0, 2.0)) * coverage * 0.028f;
                    float altBase = groundMist + cloudBelt;
                    for (int x = 0; x < VOL_X; x++) {
                        float wxRaw = originX + (x + 0.5f) * VOXEL_SPACING_M;
                        float wx = wxRaw + windX;
                        float w1 = (float) (0.5 + 0.5 * Math.sin(wx * 0.031 + Math.cos(wz * 0.029) * 1.7) * Math.cos(wz * 0.037 + wy * 0.025));
                        float w2 = (float) (0.5 + 0.5 * Math.sin(wx * 0.083 - wz * 0.071 + wy * 0.041));
                        float atmoD = Math.max(0.0f, Math.min(0.08f, altBase * (0.35f + 0.65f * w1 * w2) * rainBoost));

                        rgba[0] = 0.0f;
                        rgba[1] = 0.0f;
                        rgba[2] = 0.78f;
                        rgba[3] = -0.15f;
                        float atmoLum = (climateMode == 2 && rain > 0.15f) ? 0.72f : ((climateMode == 1 && rain > 0.15f) ? 0.90f : 0.80f);
                        float atmoWarm = (climateMode == 2 && rain > 0.15f) ? 0.68f : ((climateMode == 1 && rain > 0.15f) ? -0.35f : -0.15f);
                        if (plumeSnap.length > 0 || puffSnap.length > 0) {
                            accumulateEventsAtVoxel(plumeSnap, puffSnap, wxRaw, wy, wzRaw, timeSec, smokeWindX, smokeWindZ, rgba);
                        }
                        float finalDens = atmoD + rgba[0];
                        float finalLum = (rgba[0] > 1e-4f)
                                ? (atmoD * atmoLum + rgba[0] * rgba[2]) / Math.max(1e-4f, finalDens)
                                : atmoLum;
                        float finalWarm = (rgba[0] > 1e-4f)
                                ? (atmoD * atmoWarm + rgba[0] * rgba[3]) / Math.max(1e-4f, finalDens)
                                : atmoWarm;

                        int hIdx = vIdx * CHANNELS;
                        localHalf[hIdx] = Float.floatToFloat16(finalDens);
                        localHalf[hIdx + 1] = Float.floatToFloat16(rgba[1]);
                        localHalf[hIdx + 2] = Float.floatToFloat16(finalLum);
                        localHalf[hIdx + 3] = Float.floatToFloat16(finalWarm);
                        if (hasNativeBufs) {
                            vklHostDensityFloats.setAtIndex(ValueLayout.JAVA_FLOAT, vIdx, finalDens);
                            vklHostFireFloats.setAtIndex(ValueLayout.JAVA_FLOAT, vIdx, rgba[1]);
                        }
                        vIdx++;
                    }
                }
            }
        }

        if (vklNativeReady && !vklVolume.equals(MemorySegment.NULL)) {
            try {
                VKLNative.vklCommit(vklVolume);
            } catch (Throwable ignored) {
            }
        }
        synchronized (readyHalfVoxels) {
            System.arraycopy(localHalf, 0, readyHalfVoxels, 0, TOTAL_HALF_SHORTS);
        }
    }

    public void destroy() {
        shutdown();
    }

    public synchronized void shutdown() {
        gpuVolumeReady = false;
        uploadPending = false;
        vklExecutor.shutdownNow();
        clearSmokePlumes();

        if (vkDevice != null && !vkDevice.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            if (!volSampler.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySampler(vkDevice, volSampler, vkAlloc);
                volSampler = MemorySegment.NULL;
            }
            if (!volImageView.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImageView(vkDevice, volImageView, vkAlloc);
                volImageView = MemorySegment.NULL;
            }
            if (!volImage.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImage(vkDevice, volImage, vkAlloc);
                volImage = MemorySegment.NULL;
            }
            if (!volMemory.equals(MemorySegment.NULL)) {
                Vulkan.vkFreeMemory(vkDevice, volMemory, vkAlloc);
                volMemory = MemorySegment.NULL;
            }
            if (stagingBuffer != null) {
                if (!mappedStaging.equals(MemorySegment.NULL)) {
                    VulkanFastCmd.unmapMemory(vkDevice.address(), stagingBuffer.memory().address());
                    mappedStaging = MemorySegment.NULL;
                }
                stagingBuffer.close();
                stagingBuffer = null;
            }
        }
        vkDevice = MemorySegment.NULL;

        if (vklNativeReady) {
            try {
                if (!vklSampler.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklSampler);
                if (!vklVolume.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklVolume);
                if (!vklAttrArrayData.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklAttrArrayData);
                if (!vklDensityData.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklDensityData);
                if (!vklFireData.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklFireData);
                if (!vklDevice.equals(MemorySegment.NULL)) VKLNative.vklReleaseDevice(vklDevice);
            } catch (Throwable ignored) {
            }
            vklSampler = MemorySegment.NULL;
            vklVolume = MemorySegment.NULL;
            vklAttrArrayData = MemorySegment.NULL;
            vklDensityData = MemorySegment.NULL;
            vklFireData = MemorySegment.NULL;
            vklDevice = MemorySegment.NULL;
            vklNativeReady = false;
        }
        if (vklArena != null) {
            try {
                vklArena.close();
            } catch (Throwable ignored) {
            }
            vklArena = null;
            vklHostDensityFloats = MemorySegment.NULL;
            vklHostFireFloats = MemorySegment.NULL;
        }
    }

    public MemorySegment getVolumeImageView() {
        return volImageView;
    }

    public MemorySegment getVolumeSampler() {
        return volSampler;
    }

    /**
     * Multi-phase 3D Explosion Plume: incandescent white-orange fireball core + swirling charcoal mushroom + ground dust ring.
     */
    public static final class SmokePlume {
        public final double originX, originY, originZ;
        public final float initialRadius;
        public final float birthTimeSec;
        public final float maxLifetimeSec;
        public final float peakDensity;
        public final float peakFireTemp;
        public final float riseSpeedMps;
        public final float curlSeed;

        SmokePlume(double x, double y, double z, float initialRadius,
                   float birthTimeSec, float maxLifetimeSec, float peakDensity,
                   float peakFireTemp, float riseSpeedMps, float curlSeed) {
            this.originX = x;
            this.originY = y;
            this.originZ = z;
            this.initialRadius = initialRadius;
            this.birthTimeSec = birthTimeSec;
            this.maxLifetimeSec = maxLifetimeSec;
            this.peakDensity = peakDensity;
            this.peakFireTemp = peakFireTemp;
            this.riseSpeedMps = riseSpeedMps;
            this.curlSeed = curlSeed;
        }

        public float age(float nowSec) {
            return Math.max(0.0f, nowSec - birthTimeSec);
        }

        public boolean isExpired(float nowSec) {
            return age(nowSec) >= maxLifetimeSec;
        }

        public float currentCenterY(float nowSec) {
            float a = age(nowSec);
            return (float) (originY + riseSpeedMps * a / (1.0f + 0.085f * a));
        }

        public float currentRadius(float nowSec) {
            float a = age(nowSec);
            return initialRadius * (0.45f + 0.36f * (float) Math.sqrt(a + 0.06f));
        }

        public float currentEnvelope(float nowSec) {
            float a = age(nowSec);
            if (a >= maxLifetimeSec) return 0.0f;
            float fadeIn = Math.min(1.0f, (a + 0.04f) / 0.16f);
            float tOut = a / maxLifetimeSec;
            float fadeOut = 1.0f - tOut;
            return fadeIn * fadeOut * fadeOut;
        }

        /**
         * Long-lived roaring fireball + rising flame tongues (second longest-lived element after smoke: 90% of smoke lifetime).
         */
        public float currentFireEnvelope(float nowSec) {
            float a = age(nowSec);
            float fireLife = maxLifetimeSec * 0.90f;
            if (a >= fireLife) return 0.0f;
            float tOut = a / fireLife;
            float burst = (float) Math.exp(-a * 0.65f) * 1.55f;
            float roaringCore = (float) Math.pow(1.0f - tOut, 1.35f) * 1.15f;
            return Math.max(0.0f, burst + roaringCore);
        }
    }

    /**
     * Localized 3D Block-Colored Volumetric Mineral Dust Cloud spawned on hand block-breaking &amp; debris impacts.
     */
    public static final class DustPuff {
        public final double originX, originY, originZ;
        public final float birthTimeSec;
        public final float maxLifetimeSec;
        public final float peakDensity;
        public final float albedoLum;
        public final float warmth;
        public final float emissiveFire;
        public final float curlSeed;

        DustPuff(double x, double y, double z, float birthTimeSec, float maxLifetimeSec,
                 float peakDensity, float albedoLum, float warmth, float emissiveFire, float curlSeed) {
            this.originX = x;
            this.originY = y;
            this.originZ = z;
            this.birthTimeSec = birthTimeSec;
            this.maxLifetimeSec = maxLifetimeSec;
            this.peakDensity = peakDensity;
            this.albedoLum = albedoLum;
            this.warmth = warmth;
            this.emissiveFire = emissiveFire;
            this.curlSeed = curlSeed;
        }

        public float age(float nowSec) {
            return Math.max(0.0f, nowSec - birthTimeSec);
        }

        public boolean isExpired(float nowSec) {
            return age(nowSec) >= maxLifetimeSec;
        }
    }

    /**
     * 3D Spherical Shockwave + High-Lumen HDR Detonation Flash.
     * Both shockwave fade duration and flash fade duration scale directly with explosion power.
     */
    public static final class ExplosionShockwave {
        public final double originX, originY, originZ;
        public final float power;
        public final float birthTimeSec;
        public final float shockFadeSec;
        public final float flashFadeSec;
        public final float maxRadius;
        public final float peakFlashLumen;
        public final int mode; // 0 = normal explosion, 1 = implosion, 2 = custom-color explosion
        public final float colorR, colorG, colorB;

        ExplosionShockwave(double x, double y, double z, float power, float birthTimeSec) {
            this(x, y, z, power, birthTimeSec, 0, 1.0f, 0.90f, 0.72f);
        }

        ExplosionShockwave(double x, double y, double z, float power, float birthTimeSec,
                           int mode, float colorR, float colorG, float colorB) {
            this.originX = x;
            this.originY = y;
            this.originZ = z;
            this.power = Math.max(0.5f, power);
            this.birthTimeSec = birthTimeSec;
            this.mode = mode;
            this.colorR = colorR;
            this.colorG = colorG;
            this.colorB = colorB;
            this.shockFadeSec = (mode == 1) ? (1.15f + this.power * 0.20f) : (0.75f + this.power * 0.42f);
            this.flashFadeSec = (mode == 1) ? (1.05f + this.power * 0.16f) : (0.22f + this.power * 0.14f);
            this.maxRadius = (mode == 1) ? Math.max(14.0f, this.power * 3.2f) : Math.max(8.0f, this.power * 9.5f);
            float pExcess = Math.max(0.0f, this.power - 1.2f);
            this.peakFlashLumen = (this.power <= 1.2f)
                    ? (1.2f * this.power)
                    : (1.44f + pExcess * pExcess * 3.8f);
        }

        public float age(float nowSec) {
            return Math.max(0.0f, nowSec - birthTimeSec);
        }

        public boolean isExpired(float nowSec) {
            return age(nowSec) >= Math.max(shockFadeSec, flashFadeSec);
        }

        public float currentRadius(float nowSec) {
            float a = age(nowSec);
            if (a >= shockFadeSec) return 0.0f;
            float t = Math.min(1.0f, (a + 0.015f) / shockFadeSec);
            if (mode == 1) {
                // Implosion: collapses inward from maxRadius -> 0.0
                return Math.max(0.05f, maxRadius * (1.0f - (float) Math.pow(t, 0.72)));
            }
            return maxRadius * (float) Math.pow(t, 0.45);
        }

        public float currentShockAlpha(float nowSec) {
            float a = age(nowSec);
            if (a >= shockFadeSec) return 0.0f;
            float fadeIn = Math.min(1.0f, (a + 0.015f) / 0.05f);
            float tOut = a / shockFadeSec;
            float fadeOut = (float) Math.pow(1.0f - tOut, (mode == 1) ? 0.85 : 1.35);
            float powerWeight = Math.min(1.0f, 0.35f + power * 0.22f);
            return fadeIn * fadeOut * powerWeight;
        }

        public float currentFlashLumen(float nowSec) {
            float a = age(nowSec);
            if (a >= flashFadeSec) return 0.0f;
            float t = a / flashFadeSec;
            if (mode == 1) {
                // Implosion: builds up toward collapse singularity then flashes sharply
                float collapseSpike = (float) Math.exp(-Math.pow((t - 0.72f) * 4.5f, 2.0));
                return peakFlashLumen * 0.45f * (0.25f + 1.35f * collapseSpike) * (1.0f - t * 0.5f);
            }
            return peakFlashLumen * (float) Math.exp(-4.0f * t) * (1.0f - t);
        }

        public float currentShellThickness(float nowSec) {
            return Math.max(0.5f, 0.4f + power * 0.25f + 0.035f * currentRadius(nowSec));
        }
    }
}
