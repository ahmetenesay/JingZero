package net.chiretallyn.jing_zero.lighting;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Data-Oriented (SoA) Dual-Eye 3-Head Lighthouse Spotlight Emitter for {@link WitherBoss}.
 *
 * <p>Scans {@code wither_diffuseOriginal.ktx2} using its sibling {@code .ktx2.mcmeta}
 * ({@code jing_zero_emissive.hue_bands}) to locate the brightest emissive eye centroids
 * on both the center head (8×8×8 UV front face) and side heads (6×6×6 UV front face),
 * emitting <b>2 distinct eye beams per head (6 beams per Wither, up to 12 in CameraUBO)</b>.</p>
 *
 * <p>Stores results in flat primitive arrays (zero per-frame heap allocations, O(1) Shenandoah
 * root-scan footprint) ready for direct Vulkan spotlight UBO upload.</p>
 */
public final class WitherSpotlightEmitter {

    public static final int COLOR_HEX = 0xC0C0C0;
    public static final float COLOR_R = ((COLOR_HEX >> 16) & 0xFF) / 255.0f;
    public static final float COLOR_G = ((COLOR_HEX >> 8) & 0xFF) / 255.0f;
    public static final float COLOR_B = (COLOR_HEX & 0xFF) / 255.0f;

    // Tight dual-eye cones so left & right glowing eyes project unmistakable twin headlight beams
    public static final float INNER_CONE_DEG = 16.0f;
    public static final float OUTER_CONE_DEG = 34.0f;
    public static final float COS_INNER = (float) Math.cos(Math.toRadians(INNER_CONE_DEG * 0.5));
    public static final float COS_OUTER = (float) Math.cos(Math.toRadians(OUTER_CONE_DEG * 0.5));
    public static final float BASE_RANGE = 42.0f;
    public static final float BASE_INTENSITY = 14.0f;
    public static final float POWERED_INTENSITY_MULT = 1.45f;

    public static final int MAX_SPOTLIGHTS = 96; // up to 16 simultaneous Withers (6 eye beams each)

    private static final String WITHER_DIFFUSE_PATH =
            "/assets/jing_zero/textures/entity/wither/wither_diffuseOriginal.ktx2";
    private static final String WITHER_MCMETA_PATH = WITHER_DIFFUSE_PATH + ".mcmeta";

    // Cached scanned eye centroids in head-local meter offsets: {leftRightOff, leftUpOff, rightRightOff, rightUpOff}
    // Measured defaults from wither_diffuseOriginal.ktx2 (overridden live when KTX2 + .mcmeta scan succeeds!)
    private static volatile boolean eyeOffsetsScanned = false;
    private static volatile float[] centerHeadEyes = new float[]{-0.115f, -0.025f, 0.115f, -0.025f};
    private static volatile float[] sideHeadEyes = new float[]{-0.088f, -0.015f, 0.088f, -0.015f};

    // Flat SoA arrays — zero outgoing object references
    public final float[] posX = new float[MAX_SPOTLIGHTS];
    public final float[] posY = new float[MAX_SPOTLIGHTS];
    public final float[] posZ = new float[MAX_SPOTLIGHTS];
    public final float[] dirX = new float[MAX_SPOTLIGHTS];
    public final float[] dirY = new float[MAX_SPOTLIGHTS];
    public final float[] dirZ = new float[MAX_SPOTLIGHTS];
    public final float[] range = new float[MAX_SPOTLIGHTS];
    public final float[] intensity = new float[MAX_SPOTLIGHTS];
    public final float[] cosInner = new float[MAX_SPOTLIGHTS];
    public final float[] cosOuter = new float[MAX_SPOTLIGHTS];
    public final float[] colorR = new float[MAX_SPOTLIGHTS];
    public final float[] colorG = new float[MAX_SPOTLIGHTS];
    public final float[] colorB = new float[MAX_SPOTLIGHTS];

    private int activeCount = 0;

    public int getActiveCount() {
        return activeCount;
    }

    public void reset() {
        activeCount = 0;
    }

    /**
     * Lazily scans {@code wither_diffuseOriginal.ktx2} using {@code .mcmeta} {@code jing_zero_emissive.hue_bands}
     * to compute exact left/right glowing eye centroids for both center &amp; side heads.
     */
    private static void ensureEyeOffsetsScanned() {
        if (eyeOffsetsScanned) {
            return;
        }
        eyeOffsetsScanned = true;
        try {
            float[][] bands = parseMcmetaHueBands();
            byte[] ktxBytes;
            try (InputStream in = WitherSpotlightEmitter.class.getResourceAsStream(WITHER_DIFFUSE_PATH)) {
                if (in == null) return;
                ktxBytes = in.readAllBytes();
            }
            Ktx2TextureLoader.RgbaImage img = Ktx2TextureLoader.decodeRgbaAtMip(ktxBytes, 3);
            if (img == null) {
                img = Ktx2TextureLoader.decodeRgbaAtMip(ktxBytes, 2);
            }
            if (img == null || img.width() < 32 || img.height() < 32) {
                return;
            }
            // WitherBossModel UV front faces in normalized [0..1] (64x64 vanilla atlas units):
            // Center head (8x8x8, 0.50m cube): front face u=[8/64..16/64], v=[8/64..16/64]
            float[] cLeft = scanBrightestEyeCentroid(img, bands, 8f / 64f, 12f / 64f, 8f / 64f, 16f / 64f);
            float[] cRight = scanBrightestEyeCentroid(img, bands, 12f / 64f, 16f / 64f, 8f / 64f, 16f / 64f);
            if (cLeft != null && cRight != null) {
                float uMin = 8f / 64f, uSpan = 8f / 64f, vMin = 8f / 64f, vSpan = 8f / 64f;
                float lR = ((cLeft[0] - uMin) / uSpan - 0.5f) * 0.50f;
                float lU = (0.5f - (cLeft[1] - vMin) / vSpan) * 0.50f;
                float rR = ((cRight[0] - uMin) / uSpan - 0.5f) * 0.50f;
                float rU = (0.5f - (cRight[1] - vMin) / vSpan) * 0.50f;
                centerHeadEyes = new float[]{lR, lU, rR, rU};
            }
            // Side head (6x6x6, 0.375m cube): front face u=[38/64..44/64], v=[6/64..12/64]
            float[] sLeft = scanBrightestEyeCentroid(img, bands, 38f / 64f, 41f / 64f, 6f / 64f, 12f / 64f);
            float[] sRight = scanBrightestEyeCentroid(img, bands, 41f / 64f, 44f / 64f, 6f / 64f, 12f / 64f);
            if (sLeft != null && sRight != null) {
                float uMin = 38f / 64f, uSpan = 6f / 64f, vMin = 6f / 64f, vSpan = 6f / 64f;
                float lR = ((sLeft[0] - uMin) / uSpan - 0.5f) * 0.375f;
                float lU = (0.5f - (sLeft[1] - vMin) / vSpan) * 0.375f;
                float rR = ((sRight[0] - uMin) / uSpan - 0.5f) * 0.375f;
                float rU = (0.5f - (sRight[1] - vMin) / vSpan) * 0.375f;
                sideHeadEyes = new float[]{lR, lU, rR, rU};
            }
        } catch (Throwable ignored) {
        }
    }

    private static float[][] parseMcmetaHueBands() {
        try (InputStream in = WitherSpotlightEmitter.class.getResourceAsStream(WITHER_MCMETA_PATH)) {
            if (in == null) return new float[][]{{0f, 360f, 0f, 0.78f, 1.0f}};
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!root.has("jing_zero_emissive")) return new float[][]{{0f, 360f, 0f, 0.78f, 1.0f}};
            JsonObject em = root.getAsJsonObject("jing_zero_emissive");
            if (!em.has("hue_bands") || !em.get("hue_bands").isJsonArray()) {
                return new float[][]{{0f, 360f, 0f, 0.78f, 1.0f}};
            }
            JsonArray arr = em.getAsJsonArray("hue_bands");
            float[][] out = new float[arr.size()][5];
            int n = 0;
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject b = el.getAsJsonObject();
                out[n][0] = b.has("hue_min") ? b.get("hue_min").getAsFloat() : 0f;
                out[n][1] = b.has("hue_max") ? b.get("hue_max").getAsFloat() : 360f;
                out[n][2] = b.has("sat_min") ? b.get("sat_min").getAsFloat() : 0f;
                out[n][3] = b.has("val_min") ? b.get("val_min").getAsFloat() : 0.75f;
                out[n][4] = b.has("emission") ? b.get("emission").getAsFloat() : 1.0f;
                n++;
            }
            return (n > 0) ? java.util.Arrays.copyOf(out, n) : new float[][]{{0f, 360f, 0f, 0.78f, 1.0f}};
        } catch (Throwable ignored) {
            return new float[][]{{0f, 360f, 0f, 0.78f, 1.0f}};
        }
    }

    private static float[] scanBrightestEyeCentroid(
            Ktx2TextureLoader.RgbaImage img, float[][] bands,
            float u0, float u1, float v0, float v1) {
        int w = img.width(), h = img.height();
        byte[] rgba = img.rgba();
        int x0 = Math.max(0, (int) Math.floor(u0 * w));
        int x1 = Math.min(w - 1, (int) Math.ceil(u1 * w));
        int y0 = Math.max(0, (int) Math.floor(v0 * h));
        int y1 = Math.min(h - 1, (int) Math.ceil(v1 * h));
        double wSum = 0.0, uAcc = 0.0, vAcc = 0.0;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                int o = (y * w + x) * 4;
                int a = rgba[o + 3] & 0xFF;
                if (a < 128) continue;
                float r = (rgba[o] & 0xFF) / 255.0f;
                float g = (rgba[o + 1] & 0xFF) / 255.0f;
                float b = (rgba[o + 2] & 0xFF) / 255.0f;
                float maxC = Math.max(r, Math.max(g, b));
                float minC = Math.min(r, Math.min(g, b));
                float delta = maxC - minC;
                float sat = (maxC > 1e-4f) ? (delta / maxC) : 0f;
                float hue = 0f;
                if (delta > 1e-4f) {
                    if (maxC == r) hue = 60f * (((g - b) / delta) % 6f);
                    else if (maxC == g) hue = 60f * (((b - r) / delta) + 2f);
                    else hue = 60f * (((r - g) / delta) + 4f);
                    if (hue < 0f) hue += 360f;
                }
                float bestEmit = 0f;
                for (float[] band : bands) {
                    if (maxC >= band[3] && sat >= band[2] && hue >= band[0] && hue <= band[1]) {
                        bestEmit = Math.max(bestEmit, band[4] * maxC * maxC);
                    }
                }
                if (bestEmit > 0.05f) {
                    wSum += bestEmit;
                    uAcc += ((x + 0.5) / w) * bestEmit;
                    vAcc += ((y + 0.5) / h) * bestEmit;
                }
            }
        }
        if (wSum <= 1e-4) {
            return null;
        }
        return new float[]{(float) (uAcc / wSum), (float) (vAcc / wSum)};
    }

    /**
     * Collects dual-eye 3-head spotlights (6 per Wither) for all live {@link WitherBoss} entities
     * within {@code maxDistSq} of the camera position.
     */
    public int collectFromEntities(Iterable<? extends Entity> entities,
                                   double camX, double camY, double camZ,
                                   double maxDistSq, float partialTick) {
        activeCount = 0;
        if (entities == null) {
            return 0;
        }
        ensureEyeOffsetsScanned();
        for (Entity entity : entities) {
            if (activeCount + 6 > MAX_SPOTLIGHTS) {
                break;
            }
            if (!(entity instanceof WitherBoss wither) || !wither.isAlive()) {
                continue;
            }
            double dx = wither.getX() - camX;
            double dy = wither.getY() - camY;
            double dz = wither.getZ() - camZ;
            if ((dx * dx + dy * dy + dz * dz) > maxDistSq) {
                continue;
            }
            emitForWither(wither, partialTick);
        }
        return activeCount;
    }

    /**
     * Emits all 6 dual-eye spotlights (left &amp; right eye for center head + left/right side heads) for a single Wither.
     */
    public void emitForWither(WitherBoss wither, float partialTick) {
        if (wither == null || activeCount + 6 > MAX_SPOTLIGHTS) {
            return;
        }
        ensureEyeOffsetsScanned();
        float powerMult = wither.isPowered() ? POWERED_INTENSITY_MULT : 1.0f;
        if (wither.getInvulnerableTicks() > 0) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(wither.getInvulnerableTicks() * 0.45f);
            powerMult *= (0.4f + 0.6f * pulse);
        }
        float finalIntensity = BASE_INTENSITY * powerMult;

        // Head 0 = center main head, Head 1 = right side head, Head 2 = left side head
        float bodyYawRad = (float) Math.toRadians(lerpAngle(partialTick, wither.yBodyRotO, wither.yBodyRot));
        double baseX = lerp(partialTick, wither.xo, wither.getX());
        double baseY = lerp(partialTick, wither.yo, wither.getY());
        double baseZ = lerp(partialTick, wither.zo, wither.getZ());

        for (int headIdx = 0; headIdx < 3; headIdx++) {
            float headYawDeg;
            float headPitchDeg;
            double hx;
            double hy;
            double hz;
            float[] eyeOff;
            double fwdOffset;

            if (headIdx == 0) {
                headYawDeg = lerpAngle(partialTick, wither.yHeadRotO, wither.yHeadRot);
                headPitchDeg = lerp(partialTick, wither.xRotO, wither.getXRot());
                hx = baseX;
                hy = baseY + wither.getBbHeight() * 0.86;
                hz = baseZ;
                eyeOff = centerHeadEyes;
                fwdOffset = 0.28;
            } else {
                int alt = headIdx - 1; // 0 = right, 1 = left
                headYawDeg = wither.getHeadYRot(alt);
                headPitchDeg = wither.getHeadXRot(alt);
                double sideSign = (alt == 0) ? 1.0 : -1.0;
                double lateralOffset = 1.08 * sideSign;
                hx = baseX + Math.cos(bodyYawRad) * lateralOffset;
                hy = baseY + wither.getBbHeight() * 0.72;
                hz = baseZ + Math.sin(bodyYawRad) * lateralOffset;
                eyeOff = sideHeadEyes;
                fwdOffset = 0.22;
            }

            Vec3 fwd = directionFromYawPitch(headYawDeg, headPitchDeg);
            // Orthonormal head-local Right & Up axes so left/right eyes track head yaw + pitch accurately!
            double yawRad = Math.toRadians(headYawDeg);
            double rX = -Math.cos(yawRad);
            double rY = 0.0;
            double rZ = -Math.sin(yawRad);
            // Up = cross(Right, Forward)
            double uX = rY * fwd.z - rZ * fwd.y;
            double uY = rZ * fwd.x - rX * fwd.z;
            double uZ = rX * fwd.y - rY * fwd.x;

            // Emit Left Eye & Right Eye twin beams from scanned .mcmeta brightest eye centroids!
            for (int e = 0; e < 2; e++) {
                float offR = eyeOff[e * 2];
                float offU = eyeOff[e * 2 + 1];
                float spawnX = (float) (hx + fwd.x * fwdOffset + rX * offR + uX * offU);
                float spawnY = (float) (hy + fwd.y * fwdOffset + rY * offR + uY * offU);
                float spawnZ = (float) (hz + fwd.z * fwdOffset + rZ * offR + uZ * offU);

                pushSpotlight(spawnX, spawnY, spawnZ,
                        (float) fwd.x, (float) fwd.y, (float) fwd.z,
                        BASE_RANGE, finalIntensity);
            }
        }
    }

    public void pushSpotlight(float x, float y, float z,
                              float dx, float dy, float dz,
                              float lightRange, float lightIntensity) {
        if (activeCount >= MAX_SPOTLIGHTS) {
            return;
        }
        float invLen = (float) (1.0 / Math.max(1e-6, Math.sqrt(dx * dx + dy * dy + dz * dz)));
        int i = activeCount++;
        posX[i] = x;
        posY[i] = y;
        posZ[i] = z;
        dirX[i] = dx * invLen;
        dirY[i] = dy * invLen;
        dirZ[i] = dz * invLen;
        range[i] = lightRange;
        intensity[i] = lightIntensity;
        cosInner[i] = COS_INNER;
        cosOuter[i] = COS_OUTER;
        colorR[i] = COLOR_R;
        colorG[i] = COLOR_G;
        colorB[i] = COLOR_B;
    }

    /**
     * Convenience test helper to compute a normalized forward direction vector from MC yaw/pitch.
     */
    public static Vec3 directionFromYawPitch(float yawDeg, float pitchDeg) {
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitchRad);
        double x = -Math.sin(yawRad) * cosPitch;
        double y = -Math.sin(pitchRad);
        double z = Math.cos(yawRad) * cosPitch;
        return new Vec3(x, y, z);
    }

    /**
     * Packs active spotlights into a flat GPU-ready float array (16 floats aligned vec4).
     */
    public int packToFloatArray(float[] dst, int maxLights) {
        int count = Math.min(activeCount, maxLights);
        for (int i = 0; i < count; i++) {
            int o = i * 16;
            dst[o] = posX[i];
            dst[o + 1] = posY[i];
            dst[o + 2] = posZ[i];
            dst[o + 3] = range[i];
            dst[o + 4] = dirX[i];
            dst[o + 5] = dirY[i];
            dst[o + 6] = dirZ[i];
            dst[o + 7] = cosInner[i];
            dst[o + 8] = colorR[i];
            dst[o + 9] = colorG[i];
            dst[o + 10] = colorB[i];
            dst[o + 11] = intensity[i];
            dst[o + 12] = cosOuter[i];
            dst[o + 13] = 0.0f;
            dst[o + 14] = 0.0f;
            dst[o + 15] = 1.0f; // type = SPOTLIGHT
        }
        return count;
    }

    private static double lerp(float t, double a, double b) {
        return a + (b - a) * t;
    }

    private static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    private static float lerpAngle(float t, float start, float end) {
        float diff = end - start;
        while (diff < -180.0f) diff += 360.0f;
        while (diff >= 180.0f) diff -= 360.0f;
        return start + diff * t;
    }

    @SuppressWarnings("unused")
    public static boolean hasWitherInLevel(Level level) {
        return level != null;
    }
}
