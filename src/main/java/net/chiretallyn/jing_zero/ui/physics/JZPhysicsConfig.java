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
 * (including configurable leash snap distance and rope stretch/resolution limits).
 */
public final class JZPhysicsConfig {

    public static final float MIN_LEASH_SNAP_DISTANCE = 4.0f;
    public static final float MAX_LEASH_SNAP_DISTANCE = 64.0f;
    public static final int DEFAULT_RADIAL_SIDES = 64;
    public static final int MIN_LONGITUDINAL_SEGMENTS = 16;
    public static final int MAX_LONGITUDINAL_SEGMENTS = 512;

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

    public void copyFrom(JZPhysicsConfig other) {
        if (other == null) return;
        this.leashSnapDistance = other.leashSnapDistance;
        this.leashMaxLongitudinalSegments = other.leashMaxLongitudinalSegments;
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
        } catch (IOException ignored) {
        }
    }

    public void save() {
        leashSnapDistance = Math.max(MIN_LEASH_SNAP_DISTANCE, Math.min(MAX_LEASH_SNAP_DISTANCE, leashSnapDistance));
        leashMaxLongitudinalSegments = Math.max(MIN_LONGITUDINAL_SEGMENTS,
                Math.min(MAX_LONGITUDINAL_SEGMENTS, leashMaxLongitudinalSegments));
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Properties p = new Properties();
            p.setProperty("leashSnapDistance", Float.toString(leashSnapDistance));
            p.setProperty("leashMaxLongitudinalSegments", Integer.toString(leashMaxLongitudinalSegments));
            try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
                p.store(out, "JingZero BepuPhysics v2 Configuration");
            }
        } catch (IOException ignored) {
        }
    }
}
