package net.chiretallyn.jing_zero.physics;

import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * <h1>WeatherSystem</h1>
 * Unified JingZero Meteorological, Lightning &amp; Microclimate Controller.
 * <p>
 * <ul>
 *   <li><b>Biome Microclimate Detection:</b> Classifies live local precipitation type around the camera into
 *       <b>Rain / Thunderstorm (0)</b>, <b>Snow / Blizzard (1)</b>, or <b>Desert Sandstorm (2)</b>.</li>
 *   <li><b>Physically Delayed Thunder (Speed of Sound ~343 m/s):</b> Tracks live {@link LightningBolt} entities
 *       and high-altitude intra-cloud lightning flashes, triggering delayed boom audio and distance-attenuated
 *       SDL3 directional rumble haptics proportional to storm proximity.</li>
 *   <li><b>Synchronized Wind &amp; Shelter Heuristics:</b> Samples sky exposure overhead so roofs shield interiors
 *       cleanly while storms howl across open terrain.</li>
 * </ul>
 */
public final class WeatherSystem {

    public static final int CLIMATE_RAIN = 0;
    public static final int CLIMATE_SNOW = 1;
    public static final int CLIMATE_SANDSTORM = 2;
    private static final WeatherSystem INSTANCE = new WeatherSystem();
    private static final float SPEED_OF_SOUND_MPS = 343.0f;
    private static final ThreadLocal<Boolean> ALLOW_VANILLA_THUNDER_FALLBACK = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private final Set<Integer> seenBoltIds = new HashSet<>();
    private final List<DelayedThunderCue> pendingThunder = new ArrayList<>();
    private volatile int activeClimateMode = CLIMATE_RAIN;
    private volatile float lightningFlashIntensity = 0.0f;
    private volatile float rainStrength = 0.0f;
    private volatile float thunderStrength = 0.0f;
    private volatile float regionalOvercast = 0.0f;
    private volatile float regionalStormStrength = 0.0f;
    private volatile float ambientDimFactor = 1.0f;
    private volatile boolean cameraUnderRoof = false;
    private long lastUpdateNanos = 0L;
    private long nextCloudLightningNanos = 0L;

    private WeatherSystem() {
    }

    public static WeatherSystem getInstance() {
        return INSTANCE;
    }

    public static boolean isAllowingVanillaThunderFallback() {
        return Boolean.TRUE.equals(ALLOW_VANILLA_THUNDER_FALLBACK.get());
    }

    public void updateClient(ClientLevel level, double camX, double camY, double camZ, float yawDeg, float partialTick) {
        if (level == null) {
            reset();
            return;
        }
        long now = System.nanoTime();
        float dt = (lastUpdateNanos == 0L) ? 0.016f : Math.max(0.001f, Math.min(0.10f, (now - lastUpdateNanos) * 1e-9f));
        lastUpdateNanos = now;

        float rain = Math.max(0.0f, Math.min(1.0f, level.getRainLevel(partialTick)));
        float thunder = Math.max(0.0f, Math.min(1.0f, level.getThunderLevel(partialTick)));
        this.rainStrength = rain;
        this.thunderStrength = thunder;

        // 1. Classify Biome Microclimate & continuous Temperature/Humidity Regional Weather Fronts
        //    (Cool/humid climate zones hold long-duration brooding storms with true ground ambient dimming;
        //     hot/arid zones remain clear and cloudless — independent of hard biome ID boundaries!)
        BlockPos camPos = BlockPos.containing(camX, camY, camZ);
        int climate = CLIMATE_RAIN;
        boolean underRoof = false;
        float localTemp = 0.5f;
        float localHumidity = 0.5f;
        try {
            Holder<Biome> biomeHolder = level.getBiome(camPos);
            Biome biome = biomeHolder.value();
            localTemp = biome.getBaseTemperature();
            localHumidity = biome.getModifiedClimateSettings().downfall();
            Biome.Precipitation precip = biome.getPrecipitationAt(camPos);
            if (precip == Biome.Precipitation.SNOW || biome.coldEnoughToSnow(camPos)) {
                climate = CLIMATE_SNOW;
            } else if (precip == Biome.Precipitation.NONE && localTemp >= 1.2f) {
                climate = CLIMATE_SANDSTORM;
            }
            int topMotionY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, camPos.getX(), camPos.getZ());
            underRoof = camY < (topMotionY - 0.5);
        } catch (Throwable ignored) {
        }
        // Slow synoptic weather front noise (~1,600m cells drifting across hours of game time)
        double dayHours = (level.getDayTime() + partialTick) / 1000.0;
        double fx = camX * 0.00062 + dayHours * 0.045;
        double fz = camZ * 0.00062 - dayHours * 0.028;
        double frontWave = 0.5 + 0.30 * Math.sin(fx + 0.45 * Math.cos(fz * 1.3))
                + 0.20 * Math.cos(fz * 1.7 - fx * 0.6);
        float moistureBias = Math.max(0.0f, Math.min(1.0f, localHumidity * 0.95f + (0.65f - Math.min(0.65f, Math.max(-0.5f, localTemp))) * 0.35f));
        float aridClearMask = Math.max(0.0f, Math.min(1.0f, (1.15f - localTemp) * 1.35f + localHumidity * 0.85f));
        float regCloud = (float) Math.max(0.0, Math.min(1.0, (frontWave * 0.65 + moistureBias * 0.55 - 0.42) * 1.85)) * aridClearMask;
        float regStorm = (float) Math.max(0.0, Math.min(1.0, (regCloud - 0.52) / 0.48)) * Math.max(0.0f, Math.min(1.0f, localHumidity * 1.25f));
        this.regionalOvercast = regCloud;
        this.regionalStormStrength = regStorm;
        // Effective ambient light dimming on the ground (overcast storms darken skylight & ambient realistically!)
        float combinedStorm = Math.max(thunder, Math.max(rain * 0.72f, regStorm * 0.88f));
        float combinedOvercast = Math.max(rain * 0.65f, regCloud * 0.75f);
        this.ambientDimFactor = Math.max(0.32f, 1.0f - combinedOvercast * 0.30f - combinedStorm * 0.38f);
        // Blend localized storm front softly into effective rain/thunder for clouds, fog & audio
        rain = Math.max(rain, regStorm * 0.65f);
        thunder = Math.max(thunder, Math.max(0.0f, (regStorm - 0.55f) / 0.45f) * 0.75f);
        this.rainStrength = rain;
        this.thunderStrength = thunder;
        this.activeClimateMode = climate;
        this.cameraUnderRoof = underRoof;

        // 2. Track real world LightningBolts + intra-cloud storm sheet flashes
        if (lightningFlashIntensity > 0.0f) {
            lightningFlashIntensity = Math.max(0.0f, lightningFlashIntensity - dt * 2.35f);
        }

        if (level.getSkyFlashTime() > 0) {
            lightningFlashIntensity = Math.max(lightningFlashIntensity, 1.35f);
        }

        try {
            for (Entity e : level.entitiesForRendering()) {
                if (e instanceof LightningBolt bolt && seenBoltIds.add(bolt.getId())) {
                    double dx = bolt.getX() - camX;
                    double dy = bolt.getY() - camY;
                    double dz = bolt.getZ() - camZ;
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    double invH = Math.hypot(dx, dz) > 1e-3 ? (1.0 / Math.hypot(dx, dz)) : 0.0;
                    double rad = Math.toRadians(yawDeg);
                    float pan = (float) Math.max(-1.0, Math.min(1.0, (dx * invH) * (-Math.cos(rad)) + (dz * invH) * (-Math.sin(rad))));
                    float proxGain = (float) Math.max(0.20, Math.min(1.60, 1.45 - dist / 140.0));
                    lightningFlashIntensity = Math.max(lightningFlashIntensity, Math.min(1.85f, 0.9f + proxGain * 0.65f));

                    // 0 ms Visual HDR Branching Midpoint-Displacement Bolt + BEPU Radial Air-Blast Shockwave
                    ProceduralLightningManager.getInstance().spawnStrikeBolt(
                            bolt.getId(), bolt.getX(), bolt.getY(), bolt.getZ());
                    if (dist < 36.0) {
                        net.chiretallyn.jing_zero.physics.fracture.BlockFractureManager.getInstance()
                                .applyRadialAirBlast(bolt.getX(), bolt.getY(), bolt.getZ(), 14.0f, 16.0f);
                    }

                    // True speed-of-sound delay (~343 m/s) for distant thunder crack!
                    long delayNs = (long) (Math.min(5.0, dist / SPEED_OF_SOUND_MPS) * 1_000_000_000.0);
                    pendingThunder.add(new DelayedThunderCue(
                            now + Math.max(40_000_000L, delayNs),
                            bolt.getX(), bolt.getY(), bolt.getZ(),
                            proxGain, pan
                    ));
                }
            }
            if (seenBoltIds.size() > 256) {
                seenBoltIds.clear();
            }
        } catch (Throwable ignored) {
        }

        // Intra-cloud sheet lightning & cloud-to-ground forked bolts during active thunderstorms or heavy regional storms
        if (thunder > 0.08f || regStorm > 0.35f) {
            if (nextCloudLightningNanos == 0L) {
                nextCloudLightningNanos = now + (long) ((1.6 + ThreadLocalRandom.current().nextDouble() * 3.8) * 1e9);
            } else if (now >= nextCloudLightningNanos) {
                float effStorm = Math.max(thunder, regStorm * 0.85f);
                float pulse = 0.85f + ThreadLocalRandom.current().nextFloat() * 1.10f * effStorm;
                lightningFlashIntensity = Math.max(lightningFlashIntensity, Math.min(2.0f, pulse));
                double ang = ThreadLocalRandom.current().nextDouble(0.0, Math.PI * 2.0);
                boolean farRumble = ThreadLocalRandom.current().nextDouble() < 0.30;
                double dist = farRumble
                        ? (480.0 + ThreadLocalRandom.current().nextDouble(420.0))
                        : (48.0 + ThreadLocalRandom.current().nextDouble(185.0));
                if (!farRumble) {
                    if (ThreadLocalRandom.current().nextDouble() < 0.42) {
                        // Cloud-to-ground forked strike in view distance
                        ProceduralLightningManager.getInstance().spawnStrikeBolt(
                                -1,
                                camX + Math.cos(ang) * Math.min(dist, 145.0),
                                camY - 4.0,
                                camZ + Math.sin(ang) * Math.min(dist, 145.0));
                    } else {
                        // Sprawling intra-cloud sheet discharge across storm ceiling
                        ProceduralLightningManager.getInstance().spawnCloudArc(
                                camX + Math.cos(ang) * Math.min(dist, 150.0),
                                camY + 95.0 + ThreadLocalRandom.current().nextDouble() * 45.0,
                                camZ + Math.sin(ang) * Math.min(dist, 150.0));
                    }
                }
                long delayNs = (long) ((dist / SPEED_OF_SOUND_MPS) * 1_000_000_000.0);
                pendingThunder.add(new DelayedThunderCue(
                        now + delayNs,
                        camX + Math.cos(ang) * dist,
                        camY + 45.0,
                        camZ + Math.sin(ang) * dist,
                        0.55f * effStorm,
                        (float) Math.sin(ang)
                ));
                long baseMs = (long) Math.max(1200, (1.0f - effStorm * 0.65f) * 5800.0f);
                nextCloudLightningNanos = now + (baseMs + ThreadLocalRandom.current().nextLong(baseMs)) * 1_000_000L;
            }
        } else {
            nextCloudLightningNanos = 0L;
        }

        // 3. Drain delayed thunder sound & directional stereo controller haptic
        if (!pendingThunder.isEmpty()) {
            Iterator<DelayedThunderCue> it = pendingThunder.iterator();
            while (it.hasNext()) {
                DelayedThunderCue cue = it.next();
                if (now >= cue.triggerNanos()) {
                    it.remove();
                    try {
                        float thunderPitch = 0.88f + ThreadLocalRandom.current().nextFloat() * 0.20f;
                        boolean playedHiRes = net.chiretallyn.jing_zero.audio.WeatherAudioEngine.getInstance()
                                .playThunderAt(cue.x(), cue.y(), cue.z(), cue.intensity(), thunderPitch);
                        if (!playedHiRes) {
                            ALLOW_VANILLA_THUNDER_FALLBACK.set(Boolean.TRUE);
                            try {
                                level.playLocalSound(
                                        cue.x(), cue.y(), cue.z(),
                                        SoundEvents.LIGHTNING_BOLT_THUNDER,
                                        SoundSource.WEATHER,
                                        Math.min(2.0f, 0.8f + cue.intensity()),
                                        0.78f + ThreadLocalRandom.current().nextFloat() * 0.25f,
                                        false
                                );
                            } finally {
                                ALLOW_VANILLA_THUNDER_FALLBACK.set(Boolean.FALSE);
                            }
                        }
                        GlfwGamepadManager.getInstance().triggerHapticEventWithPan(
                                JZInputConfig.HapticEvent.EXPLOSION,
                                Math.min(0.85f, cue.intensity() * 0.55f),
                                cue.pan(),
                                220
                        );
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    public boolean isManagingThunderAudio() {
        return net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine.getInstance().isEngineReady();
    }

    public int getActiveClimateMode() {
        return activeClimateMode;
    }

    public float getLightningFlashIntensity() {
        return lightningFlashIntensity;
    }

    public float getRainStrength() {
        return rainStrength;
    }

    public float getThunderStrength() {
        return thunderStrength;
    }

    public float getRegionalOvercast() {
        return regionalOvercast;
    }

    public float getRegionalStormStrength() {
        return regionalStormStrength;
    }

    public float getAmbientDimFactor() {
        return ambientDimFactor;
    }

    public boolean isCameraUnderRoof() {
        return cameraUnderRoof;
    }

    /**
     * Encodes both biome precipitation mode (0=Rain, 1=Snow, 2=Sandstorm) and instantaneous lightning flash
     * intensity {@code [0..2.0]} losslessly into a single float slot ({@code camera.cloudParams2.w}).
     */
    public float packWeatherUboFloat() {
        float flash = Math.max(0.0f, Math.min(2.0f, lightningFlashIntensity));
        return activeClimateMode * 4.0f + flash;
    }

    public void reset() {
        activeClimateMode = CLIMATE_RAIN;
        lightningFlashIntensity = 0.0f;
        rainStrength = 0.0f;
        thunderStrength = 0.0f;
        regionalOvercast = 0.0f;
        regionalStormStrength = 0.0f;
        ambientDimFactor = 1.0f;
        cameraUnderRoof = false;
        seenBoltIds.clear();
        pendingThunder.clear();
        nextCloudLightningNanos = 0L;
        lastUpdateNanos = 0L;
    }

    private record DelayedThunderCue(long triggerNanos, double x, double y, double z, float intensity, float pan) {
    }
}
