package net.chiretallyn.jing_zero.ui.physics;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig;
import java.util.Properties;

/**
 * Configuration and persistence for JingZero's BepuPhysics v2 parameters
 * (ropes, non-deterministic 3D block fracture shards, secondary momentum breaking,
 * impact audio, distance culling, and Intel OpenVKL 2.0 3D smoke/dust/fire).
 */
public final class JZPhysicsConfig {

    public static final float MIN_LEASH_SNAP_DISTANCE = 4.0f;
    public static final float MAX_LEASH_SNAP_DISTANCE = 64.0f;
    public static final int DEFAULT_RADIAL_SIDES = 64;
    public static final int MIN_LONGITUDINAL_SEGMENTS = 16;
    public static final int MAX_LONGITUDINAL_SEGMENTS = 512;

    public static final int MIN_SHARDS_PER_BLOCK = 6;
    public static final int MAX_SHARDS_PER_BLOCK = 48;
    public static final int MIN_ACTIVE_SHARDS = 128;
    public static final int MAX_ACTIVE_SHARDS = 2048;
    public static final int MIN_SHARD_TRIANGLES = 32;
    public static final int MAX_SHARD_TRIANGLES = 128;
    public static final int MIN_PROTOTYPE_COUNT = 16;
    public static final int MAX_PROTOTYPE_COUNT = 64;
    public static final float MIN_HAND_LIFETIME_SEC = 1.0f;
    public static final float MAX_HAND_LIFETIME_SEC = 10.0f;
    public static final float MIN_EXPLOSION_LIFETIME_SEC = 2.0f;
    public static final float MAX_EXPLOSION_LIFETIME_SEC = 18.0f;
    public static final float MIN_EXPLOSION_FORCE_SCALE = 0.25f;
    public static final float MAX_EXPLOSION_FORCE_SCALE = 3.0f;
    public static final float MIN_SMOKE_DENSITY_SCALE = 0.25f;
    public static final float MAX_SMOKE_DENSITY_SCALE = 3.0f;
    public static final int RNG_MODE_VORONOI_POOL = 0;
    public static final int RNG_MODE_TRUE_RANDOM = 1;

    public static final float MIN_FRACTURE_RENDER_DIST = 16.0f;
    public static final float MAX_FRACTURE_RENDER_DIST = 128.0f;

    private static final Path CONFIG_PATH = Paths.get("config", "jing_zero_physics.properties");
    private static volatile JZPhysicsConfig instance;

    public float leashSnapDistance = 12.0f;
    public int leashMaxLongitudinalSegments = MAX_LONGITUDINAL_SEGMENTS;

    /**
     * Enables real-time BEPUphysics v2 Simulation 3D convex block fracture shards.
     */
    public boolean blockFractureEnabled = true;

    /**
     * Shard geometry RNG mode:
     * 0 = Rotating Voronoi Pool (PRNG), 1 = True Randomness (OS Kernel TRNG/HRNG via Panama FFM).
     */
    public int fractureRngMode = RNG_MODE_VORONOI_POOL;

    /**
     * Base non-deterministic shards spawned per broken block (6..48, default 18).
     */
    public int fractureShardsPerBlock = 18;

    /**
     * Maximum concurrent active 3D BEPU shards in VulkanTLAS Tier 2 (128..2048, default 1024).
     */
    public int fractureMaxActiveShards = 1024;

    /** Upper triangle budget per watertight convex shard (32..128, default 96). */
    public int fractureShardMaxTriangles = 96;

    /** Rolling non-deterministic 7-morphology shard BLAS/ConvexHull slots (16..64, default 64). */
    public int fracturePrototypeCount = 64;

    /**
     * Hand-broken shard lifetime in seconds (1.0..10.0, default 4.0).
     */
    public float fractureHandLifetimeSec = 4.0f;

    /**
     * Explosion debris lifetime in seconds (2.0..18.0, default 8.0).
     */
    public float fractureExplosionLifetimeSec = 8.0f;

    /** Radial blast impulse &amp; spin multiplier (0.25x..3.0x). */
    public float explosionForceScale = 1.15f;

    /** Enables Intel OpenVKL 2.0 3D RGBA16F volumetric smoke, block-colored dust, and blackbody fire. */
    public boolean explosionSmokeVklEnabled = true;

    /**
     * Optical density &amp; fire glow multiplier for OpenVKL 3D smoke/dust/fire (0.25x..3.0x).
     */
    public float explosionSmokeDensityScale = 1.35f;

    /**
     * Enables momentum-based secondary shattering of fragile blocks (glass, ice, lanterns, leaves).
     */
    public boolean fractureSecondaryBreakEnabled = true;

    /**
     * Enables throttled physical block impact &amp; clatter sounds when shards collide.
     */
    public boolean fractureImpactAudioEnabled = true;

    /**
     * Suppresses vanilla 2D billboard block-break &amp; explosion sprites when 3D shards &amp; OpenVKL dust are active.
     */
    public boolean suppressVanillaBreakParticles = true;

    /** Maximum distance (blocks) from camera at which fractured blocks spawn 3D debris (16..128). */
    public float fractureMaxRenderDistance = 56.0f;

    private JZPhysicsConfig() {
        load();
    }

    private JZPhysicsConfig(boolean skipLoad) {
        if (!skipLoad) {
            load();
        }
    }

    public static JZPhysicsConfig getInstance() {
        JZPhysicsConfig cur = instance;
        if (cur == null) {
            synchronized (JZPhysicsConfig.class) {
                cur = instance;
                if (cur == null) {
                    cur = new JZPhysicsConfig();
                    instance = cur;
                }
            }
        }
        return cur;
    }

    public static int computeDynamicLongitudinalSegments(double ropeLength, float snapDistance) {
        float safeSnap = Math.max(MIN_LEASH_SNAP_DISTANCE, Math.min(MAX_LEASH_SNAP_DISTANCE, snapDistance));
        int maxSeg = Math.max(MIN_LONGITUDINAL_SEGMENTS,
                Math.min(MAX_LONGITUDINAL_SEGMENTS, getInstance().leashMaxLongitudinalSegments));
        double frac = Math.max(0.0, Math.min(1.0, ropeLength / Math.max(1.0, safeSnap * 0.85)));
        int dynamic = (int) Math.round(MIN_LONGITUDINAL_SEGMENTS + frac * (maxSeg - MIN_LONGITUDINAL_SEGMENTS));
        return Math.max(MIN_LONGITUDINAL_SEGMENTS, Math.min(maxSeg, dynamic));
    }

    private static float parseFloat(String val, float def, float min, float max) {
        if (val == null) return def;
        try {
            float parsed = Float.parseFloat(val.trim());
            if (!Float.isFinite(parsed)) return def;
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static int parseInt(String val, int def, int min, int max) {
        if (val == null) return def;
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(val.trim())));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static boolean parseBool(String val, boolean def) {
        if (val == null) return def;
        String trimmed = val.trim().toLowerCase(java.util.Locale.ROOT);
        if ("true".equals(trimmed) || "1".equals(trimmed)) return true;
        if ("false".equals(trimmed) || "0".equals(trimmed)) return false;
        return def;
    }

    public void copyFrom(JZPhysicsConfig other) {
        if (other == null) return;
        this.leashSnapDistance = other.leashSnapDistance;
        this.leashMaxLongitudinalSegments = other.leashMaxLongitudinalSegments;
        this.blockFractureEnabled = other.blockFractureEnabled;
        this.fractureRngMode = other.fractureRngMode;
        this.fractureShardsPerBlock = other.fractureShardsPerBlock;
        this.fractureMaxActiveShards = other.fractureMaxActiveShards;
        this.fractureShardMaxTriangles = other.fractureShardMaxTriangles;
        this.fracturePrototypeCount = other.fracturePrototypeCount;
        this.fractureHandLifetimeSec = other.fractureHandLifetimeSec;
        this.fractureExplosionLifetimeSec = other.fractureExplosionLifetimeSec;
        this.explosionForceScale = other.explosionForceScale;
        this.explosionSmokeVklEnabled = other.explosionSmokeVklEnabled;
        this.explosionSmokeDensityScale = other.explosionSmokeDensityScale;
        this.fractureSecondaryBreakEnabled = other.fractureSecondaryBreakEnabled;
        this.fractureImpactAudioEnabled = other.fractureImpactAudioEnabled;
        this.suppressVanillaBreakParticles = other.suppressVanillaBreakParticles;
        this.fractureMaxRenderDistance = other.fractureMaxRenderDistance;
    }

    public void resetDefaults() {
        this.leashSnapDistance = 12.0f;
        this.leashMaxLongitudinalSegments = MAX_LONGITUDINAL_SEGMENTS;
        this.blockFractureEnabled = true;
        this.fractureRngMode = RNG_MODE_VORONOI_POOL;
        this.fractureShardsPerBlock = 18;
        this.fractureMaxActiveShards = 1024;
        this.fractureShardMaxTriangles = 96;
        this.fracturePrototypeCount = 64;
        this.fractureHandLifetimeSec = 4.0f;
        this.fractureExplosionLifetimeSec = 8.0f;
        this.explosionForceScale = 1.15f;
        this.explosionSmokeVklEnabled = true;
        this.explosionSmokeDensityScale = 1.35f;
        this.fractureSecondaryBreakEnabled = true;
        this.fractureImpactAudioEnabled = true;
        this.suppressVanillaBreakParticles = true;
        this.fractureMaxRenderDistance = 56.0f;
    }

    public JZPhysicsConfig snapshot() {
        JZPhysicsConfig snap = new JZPhysicsConfig(true);
        snap.copyFrom(this);
        return snap;
    }

    public void load() {
        java.util.Map<String, String> entries = JZUnifiedXmlConfig.readSectionWithLegacyFallback("physics", CONFIG_PATH);
        if (entries.isEmpty()) return;
        Properties p = JZUnifiedXmlConfig.toProperties(entries);
        try {
            leashSnapDistance = parseFloat(p.getProperty("leashSnapDistance"), 12.0f,
                    MIN_LEASH_SNAP_DISTANCE, MAX_LEASH_SNAP_DISTANCE);
            leashMaxLongitudinalSegments = parseInt(p.getProperty("leashMaxLongitudinalSegments"),
                    MAX_LONGITUDINAL_SEGMENTS, MIN_LONGITUDINAL_SEGMENTS, MAX_LONGITUDINAL_SEGMENTS);
            blockFractureEnabled = parseBool(p.getProperty("blockFractureEnabled"), true);
            fractureRngMode = parseInt(p.getProperty("fractureRngMode"), RNG_MODE_VORONOI_POOL,
                    RNG_MODE_VORONOI_POOL, RNG_MODE_TRUE_RANDOM);
            fractureShardsPerBlock = parseInt(p.getProperty("fractureShardsPerBlock"), 18,
                    MIN_SHARDS_PER_BLOCK, MAX_SHARDS_PER_BLOCK);
            fractureMaxActiveShards = parseInt(p.getProperty("fractureMaxActiveShards"), 1024,
                    MIN_ACTIVE_SHARDS, MAX_ACTIVE_SHARDS);
            fractureShardMaxTriangles = parseInt(p.getProperty("fractureShardMaxTriangles"), 96,
                    MIN_SHARD_TRIANGLES, MAX_SHARD_TRIANGLES);
            fracturePrototypeCount = parseInt(p.getProperty("fracturePrototypeCount"), 64,
                    MIN_PROTOTYPE_COUNT, MAX_PROTOTYPE_COUNT);
            fractureHandLifetimeSec = parseFloat(p.getProperty("fractureHandLifetimeSec"), 4.0f,
                    MIN_HAND_LIFETIME_SEC, MAX_HAND_LIFETIME_SEC);
            fractureExplosionLifetimeSec = parseFloat(p.getProperty("fractureExplosionLifetimeSec"), 8.0f,
                    MIN_EXPLOSION_LIFETIME_SEC, MAX_EXPLOSION_LIFETIME_SEC);
            explosionForceScale = parseFloat(p.getProperty("explosionForceScale"), 1.15f,
                    MIN_EXPLOSION_FORCE_SCALE, MAX_EXPLOSION_FORCE_SCALE);
            explosionSmokeVklEnabled = parseBool(p.getProperty("explosionSmokeVklEnabled"), true);
            explosionSmokeDensityScale = parseFloat(p.getProperty("explosionSmokeDensityScale"), 1.35f,
                    MIN_SMOKE_DENSITY_SCALE, MAX_SMOKE_DENSITY_SCALE);
            fractureSecondaryBreakEnabled = parseBool(p.getProperty("fractureSecondaryBreakEnabled"), true);
            fractureImpactAudioEnabled = parseBool(p.getProperty("fractureImpactAudioEnabled"), true);
            suppressVanillaBreakParticles = parseBool(p.getProperty("suppressVanillaBreakParticles"), true);
            fractureMaxRenderDistance = parseFloat(p.getProperty("fractureMaxRenderDistance"), 56.0f,
                    MIN_FRACTURE_RENDER_DIST, MAX_FRACTURE_RENDER_DIST);
        } catch (RuntimeException ignored) {
        }
    }

    public void save() {
        leashSnapDistance = Math.max(MIN_LEASH_SNAP_DISTANCE, Math.min(MAX_LEASH_SNAP_DISTANCE, leashSnapDistance));
        leashMaxLongitudinalSegments = Math.max(MIN_LONGITUDINAL_SEGMENTS,
                Math.min(MAX_LONGITUDINAL_SEGMENTS, leashMaxLongitudinalSegments));
        fractureShardsPerBlock = Math.max(MIN_SHARDS_PER_BLOCK, Math.min(MAX_SHARDS_PER_BLOCK, fractureShardsPerBlock));
        fractureRngMode = (fractureRngMode == RNG_MODE_TRUE_RANDOM) ? RNG_MODE_TRUE_RANDOM : RNG_MODE_VORONOI_POOL;
        fractureMaxActiveShards = Math.max(MIN_ACTIVE_SHARDS, Math.min(MAX_ACTIVE_SHARDS, fractureMaxActiveShards));
        fractureShardMaxTriangles = Math.max(MIN_SHARD_TRIANGLES, Math.min(MAX_SHARD_TRIANGLES, fractureShardMaxTriangles));
        fracturePrototypeCount = Math.max(MIN_PROTOTYPE_COUNT, Math.min(MAX_PROTOTYPE_COUNT, fracturePrototypeCount));
        fractureHandLifetimeSec = Math.max(MIN_HAND_LIFETIME_SEC, Math.min(MAX_HAND_LIFETIME_SEC, fractureHandLifetimeSec));
        fractureExplosionLifetimeSec = Math.max(MIN_EXPLOSION_LIFETIME_SEC,
                Math.min(MAX_EXPLOSION_LIFETIME_SEC, fractureExplosionLifetimeSec));
        explosionForceScale = Math.max(MIN_EXPLOSION_FORCE_SCALE, Math.min(MAX_EXPLOSION_FORCE_SCALE, explosionForceScale));
        explosionSmokeDensityScale = Math.max(MIN_SMOKE_DENSITY_SCALE,
                Math.min(MAX_SMOKE_DENSITY_SCALE, explosionSmokeDensityScale));
        fractureMaxRenderDistance = Math.max(MIN_FRACTURE_RENDER_DIST,
                Math.min(MAX_FRACTURE_RENDER_DIST, fractureMaxRenderDistance));
        try {
            Properties p = new Properties();
            p.setProperty("leashSnapDistance", Float.toString(leashSnapDistance));
            p.setProperty("leashMaxLongitudinalSegments", Integer.toString(leashMaxLongitudinalSegments));
            p.setProperty("blockFractureEnabled", Boolean.toString(blockFractureEnabled));
            p.setProperty("fractureRngMode", Integer.toString(fractureRngMode));
            p.setProperty("fractureShardsPerBlock", Integer.toString(fractureShardsPerBlock));
            p.setProperty("fractureMaxActiveShards", Integer.toString(fractureMaxActiveShards));
            p.setProperty("fractureShardMaxTriangles", Integer.toString(fractureShardMaxTriangles));
            p.setProperty("fracturePrototypeCount", Integer.toString(fracturePrototypeCount));
            p.setProperty("fractureHandLifetimeSec", Float.toString(fractureHandLifetimeSec));
            p.setProperty("fractureExplosionLifetimeSec", Float.toString(fractureExplosionLifetimeSec));
            p.setProperty("explosionForceScale", Float.toString(explosionForceScale));
            p.setProperty("explosionSmokeVklEnabled", Boolean.toString(explosionSmokeVklEnabled));
            p.setProperty("explosionSmokeDensityScale", Float.toString(explosionSmokeDensityScale));
            p.setProperty("fractureSecondaryBreakEnabled", Boolean.toString(fractureSecondaryBreakEnabled));
            p.setProperty("fractureImpactAudioEnabled", Boolean.toString(fractureImpactAudioEnabled));
            p.setProperty("suppressVanillaBreakParticles", Boolean.toString(suppressVanillaBreakParticles));
            p.setProperty("fractureMaxRenderDistance", Float.toString(fractureMaxRenderDistance));
            JZUnifiedXmlConfig.writeSection("physics", JZUnifiedXmlConfig.fromProperties(p));
        } catch (RuntimeException ignored) {
        }
    }
}
