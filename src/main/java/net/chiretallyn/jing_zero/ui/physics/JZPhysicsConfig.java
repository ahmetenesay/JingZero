package net.chiretallyn.jing_zero.ui.physics;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Configuration and persistence for JingZero's BepuPhysics v2 parameters
 * (ropes, non-deterministic 3D block fracture shards, explosion kinematics, and OpenVKL explosion smoke).
 */
public final class JZPhysicsConfig {

    public static final float MIN_LEASH_SNAP_DISTANCE = 4.0f;
    public static final float MAX_LEASH_SNAP_DISTANCE = 64.0f;
    public static final int DEFAULT_RADIAL_SIDES = 64;
    public static final int MIN_LONGITUDINAL_SEGMENTS = 16;
    public static final int MAX_LONGITUDINAL_SEGMENTS = 512;

    public static final int MIN_SHARDS_PER_BLOCK = 3;
    public static final int MAX_SHARDS_PER_BLOCK = 12;
    public static final int MIN_ACTIVE_SHARDS = 128;
    public static final int MAX_ACTIVE_SHARDS = 1024;
    public static final int MIN_SHARD_TRIANGLES = 32;
    public static final int MAX_SHARD_TRIANGLES = 128;
    public static final int MIN_PROTOTYPE_COUNT = 16;
    public static final int MAX_PROTOTYPE_COUNT = 64;
    public static final float MIN_HAND_LIFETIME_SEC = 1.0f;
    public static final float MAX_HAND_LIFETIME_SEC = 8.0f;
    public static final float MIN_EXPLOSION_LIFETIME_SEC = 2.0f;
    public static final float MAX_EXPLOSION_LIFETIME_SEC = 15.0f;
    public static final float MIN_EXPLOSION_FORCE_SCALE = 0.25f;
    public static final float MAX_EXPLOSION_FORCE_SCALE = 3.0f;
    public static final float MIN_SMOKE_DENSITY_SCALE = 0.25f;
    public static final float MAX_SMOKE_DENSITY_SCALE = 3.0f;

    private static final Path CONFIG_PATH = Paths.get("config", "jing_zero_physics.properties");
    private static volatile JZPhysicsConfig instance;

    /**
     * Distance (blocks) at which an over-stretched leash snaps.
     */
    public float leashSnapDistance = 12.0f;

    /**
     * Maximum dynamic longitudinal rope segments (16..512), scaled by actual rope length + stretch.
     */
    public int leashMaxLongitudinalSegments = MAX_LONGITUDINAL_SEGMENTS;

    /**
     * Enables real-time BEPU v2 rigid-body 3D block fracture shards on hand break &amp; explosions.
     */
    public boolean blockFractureEnabled = true;

    /**
     * Base convex shards spawned per fractured block (non-deterministically jittered at runtime).
     */
    public int fractureShardsPerBlock = 6;

    /**
     * Maximum concurrent active 3D rigid-body fracture shards in VulkanTLAS Tier 2.
     */
    public int fractureMaxActiveShards = 512;

    /**
     * Upper triangle budget per watertight convex fracture shard (32..128).
     */
    public int fractureShardMaxTriangles = 96;

    /**
     * Number of rolling non-deterministic shard BLAS/ConvexHull slots (16..64).
     */
    public int fracturePrototypeCount = 64;

    /**
     * Lifetime of hand-broken block shards in seconds (1.0..8.0).
     */
    public float fractureHandLifetimeSec = 3.5f;

    /**
     * Lifetime of explosion-ejected block shards in seconds (2.0..15.0).
     */
    public float fractureExplosionLifetimeSec = 7.0f;

    /**
     * Radial impulse &amp; spin multiplier for explosion debris (0.25x..3.0x).
     */
    public float explosionForceScale = 1.0f;

    /**
     * Enables Intel OpenVKL 2.0 3D volumetric explosion smoke plumes.
     */
    public boolean explosionSmokeVklEnabled = true;

    /**
     * Density multiplier for volumetric OpenVKL explosion smoke (0.25x..3.0x).
     */
    public float explosionSmokeDensityScale = 1.2f;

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

    /**
     * Computes dynamic longitudinal rope segments in {@code [16 .. leashMaxLongitudinalSegments]}
     * scaled proportionally by rope arc length and stretch margin (reaching 512 near full stretch/snap).
     */
    public static int computeDynamicLongitudinalSegments(double ropeLength, float snapDistance) {
        float safeSnap = Math.max(MIN_LEASH_SNAP_DISTANCE, Math.min(MAX_LEASH_SNAP_DISTANCE, snapDistance));
        int maxSeg = Math.max(MIN_LONGITUDINAL_SEGMENTS,
                Math.min(MAX_LONGITUDINAL_SEGMENTS, getInstance().leashMaxLongitudinalSegments));
        // Scale smoothly with length (~32 segs/block at medium length, capped at 512)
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
        this.fractureShardsPerBlock = other.fractureShardsPerBlock;
        this.fractureMaxActiveShards = other.fractureMaxActiveShards;
        this.fractureShardMaxTriangles = other.fractureShardMaxTriangles;
        this.fracturePrototypeCount = other.fracturePrototypeCount;
        this.fractureHandLifetimeSec = other.fractureHandLifetimeSec;
        this.fractureExplosionLifetimeSec = other.fractureExplosionLifetimeSec;
        this.explosionForceScale = other.explosionForceScale;
        this.explosionSmokeVklEnabled = other.explosionSmokeVklEnabled;
        this.explosionSmokeDensityScale = other.explosionSmokeDensityScale;
    }

    public void resetDefaults() {
        this.leashSnapDistance = 12.0f;
        this.leashMaxLongitudinalSegments = MAX_LONGITUDINAL_SEGMENTS;
        this.blockFractureEnabled = true;
        this.fractureShardsPerBlock = 6;
        this.fractureMaxActiveShards = 512;
        this.fractureShardMaxTriangles = 96;
        this.fracturePrototypeCount = 64;
        this.fractureHandLifetimeSec = 3.5f;
        this.fractureExplosionLifetimeSec = 7.0f;
        this.explosionForceScale = 1.0f;
        this.explosionSmokeVklEnabled = true;
        this.explosionSmokeDensityScale = 1.2f;
    }

    public JZPhysicsConfig snapshot() {
        JZPhysicsConfig snap = new JZPhysicsConfig(true);
        snap.copyFrom(this);
        return snap;
    }

    public void load() {
        if (!Files.exists(CONFIG_PATH)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(CONFIG_PATH)) {
            p.load(in);
            leashSnapDistance = parseFloat(p.getProperty("leashSnapDistance"), 12.0f,
                    MIN_LEASH_SNAP_DISTANCE, MAX_LEASH_SNAP_DISTANCE);
            leashMaxLongitudinalSegments = parseInt(p.getProperty("leashMaxLongitudinalSegments"),
                    MAX_LONGITUDINAL_SEGMENTS, MIN_LONGITUDINAL_SEGMENTS, MAX_LONGITUDINAL_SEGMENTS);
            blockFractureEnabled = parseBool(p.getProperty("blockFractureEnabled"), true);
            fractureShardsPerBlock = parseInt(p.getProperty("fractureShardsPerBlock"), 6,
                    MIN_SHARDS_PER_BLOCK, MAX_SHARDS_PER_BLOCK);
            fractureMaxActiveShards = parseInt(p.getProperty("fractureMaxActiveShards"), 512,
                    MIN_ACTIVE_SHARDS, MAX_ACTIVE_SHARDS);
            fractureShardMaxTriangles = parseInt(p.getProperty("fractureShardMaxTriangles"), 96,
                    MIN_SHARD_TRIANGLES, MAX_SHARD_TRIANGLES);
            fracturePrototypeCount = parseInt(p.getProperty("fracturePrototypeCount"), 64,
                    MIN_PROTOTYPE_COUNT, MAX_PROTOTYPE_COUNT);
            fractureHandLifetimeSec = parseFloat(p.getProperty("fractureHandLifetimeSec"), 3.5f,
                    MIN_HAND_LIFETIME_SEC, MAX_HAND_LIFETIME_SEC);
            fractureExplosionLifetimeSec = parseFloat(p.getProperty("fractureExplosionLifetimeSec"), 7.0f,
                    MIN_EXPLOSION_LIFETIME_SEC, MAX_EXPLOSION_LIFETIME_SEC);
            explosionForceScale = parseFloat(p.getProperty("explosionForceScale"), 1.0f,
                    MIN_EXPLOSION_FORCE_SCALE, MAX_EXPLOSION_FORCE_SCALE);
            explosionSmokeVklEnabled = parseBool(p.getProperty("explosionSmokeVklEnabled"), true);
            explosionSmokeDensityScale = parseFloat(p.getProperty("explosionSmokeDensityScale"), 1.2f,
                    MIN_SMOKE_DENSITY_SCALE, MAX_SMOKE_DENSITY_SCALE);
        } catch (IOException ignored) {
        }
    }

    public void save() {
        leashSnapDistance = Math.max(MIN_LEASH_SNAP_DISTANCE, Math.min(MAX_LEASH_SNAP_DISTANCE, leashSnapDistance));
        leashMaxLongitudinalSegments = Math.max(MIN_LONGITUDINAL_SEGMENTS,
                Math.min(MAX_LONGITUDINAL_SEGMENTS, leashMaxLongitudinalSegments));
        fractureShardsPerBlock = Math.max(MIN_SHARDS_PER_BLOCK, Math.min(MAX_SHARDS_PER_BLOCK, fractureShardsPerBlock));
        fractureMaxActiveShards = Math.max(MIN_ACTIVE_SHARDS, Math.min(MAX_ACTIVE_SHARDS, fractureMaxActiveShards));
        fractureShardMaxTriangles = Math.max(MIN_SHARD_TRIANGLES, Math.min(MAX_SHARD_TRIANGLES, fractureShardMaxTriangles));
        fracturePrototypeCount = Math.max(MIN_PROTOTYPE_COUNT, Math.min(MAX_PROTOTYPE_COUNT, fracturePrototypeCount));
        fractureHandLifetimeSec = Math.max(MIN_HAND_LIFETIME_SEC, Math.min(MAX_HAND_LIFETIME_SEC, fractureHandLifetimeSec));
        fractureExplosionLifetimeSec = Math.max(MIN_EXPLOSION_LIFETIME_SEC,
                Math.min(MAX_EXPLOSION_LIFETIME_SEC, fractureExplosionLifetimeSec));
        explosionForceScale = Math.max(MIN_EXPLOSION_FORCE_SCALE, Math.min(MAX_EXPLOSION_FORCE_SCALE, explosionForceScale));
        explosionSmokeDensityScale = Math.max(MIN_SMOKE_DENSITY_SCALE,
                Math.min(MAX_SMOKE_DENSITY_SCALE, explosionSmokeDensityScale));
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Properties p = new Properties();
            p.setProperty("leashSnapDistance", Float.toString(leashSnapDistance));
            p.setProperty("leashMaxLongitudinalSegments", Integer.toString(leashMaxLongitudinalSegments));
            p.setProperty("blockFractureEnabled", Boolean.toString(blockFractureEnabled));
            p.setProperty("fractureShardsPerBlock", Integer.toString(fractureShardsPerBlock));
            p.setProperty("fractureMaxActiveShards", Integer.toString(fractureMaxActiveShards));
            p.setProperty("fractureShardMaxTriangles", Integer.toString(fractureShardMaxTriangles));
            p.setProperty("fracturePrototypeCount", Integer.toString(fracturePrototypeCount));
            p.setProperty("fractureHandLifetimeSec", Float.toString(fractureHandLifetimeSec));
            p.setProperty("fractureExplosionLifetimeSec", Float.toString(fractureExplosionLifetimeSec));
            p.setProperty("explosionForceScale", Float.toString(explosionForceScale));
            p.setProperty("explosionSmokeVklEnabled", Boolean.toString(explosionSmokeVklEnabled));
            p.setProperty("explosionSmokeDensityScale", Float.toString(explosionSmokeDensityScale));
            try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
                p.store(out, "JingZero BepuPhysics v2 Configuration");
            }
        } catch (IOException ignored) {
        }
    }
}
