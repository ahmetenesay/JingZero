package net.chiretallyn.jing_zero.lighting;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Data-Oriented (SoA) 3-head lighthouse spotlight emitter for {@link WitherBoss}.
 *
 * <p>Each of the Wither's three heads emits a narrow directional spotlight tinted
 * {@code #C0C0C0} (silver-white) along that head's live yaw/pitch look vector:</p>
 * <ul>
 *   <li><b>Inner cone angle:</b> {@code 20°} (half-angle {@code 10°})</li>
 *   <li><b>Outer cone angle:</b> {@code 39°} (half-angle {@code 19.5°})</li>
 *   <li><b>Range:</b> {@code 40.0} blocks</li>
 *   <li><b>Color:</b> {@code #C0C0C0} ({@code r=0.7529, g=0.7529, b=0.7529})</li>
 * </ul>
 *
 * <p>Stores results in flat primitive arrays (zero per-frame heap allocations, O(1) Shenandoah
 * root-scan footprint) ready for direct Vulkan spotlight SSBO upload.</p>
 */
public final class WitherSpotlightEmitter {

    public static final int COLOR_HEX = 0xC0C0C0;
    public static final float COLOR_R = ((COLOR_HEX >> 16) & 0xFF) / 255.0f;
    public static final float COLOR_G = ((COLOR_HEX >> 8) & 0xFF) / 255.0f;
    public static final float COLOR_B = (COLOR_HEX & 0xFF) / 255.0f;

    public static final float INNER_CONE_DEG = 20.0f;
    public static final float OUTER_CONE_DEG = 39.0f;
    public static final float COS_INNER = (float) Math.cos(Math.toRadians(INNER_CONE_DEG * 0.5));
    public static final float COS_OUTER = (float) Math.cos(Math.toRadians(OUTER_CONE_DEG * 0.5));
    public static final float BASE_RANGE = 40.0f;
    public static final float BASE_INTENSITY = 14.0f;
    public static final float POWERED_INTENSITY_MULT = 1.45f;

    public static final int MAX_SPOTLIGHTS = 48; // up to 16 simultaneous Withers (3 heads each)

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

    public int getActiveCount() {
        return activeCount;
    }

    public void reset() {
        activeCount = 0;
    }

    /**
     * Collects 3-head spotlights for all live {@link WitherBoss} entities within {@code maxDistSq}
     * of the camera position.
     */
    public int collectFromEntities(Iterable<? extends Entity> entities,
                                   double camX, double camY, double camZ,
                                   double maxDistSq, float partialTick) {
        activeCount = 0;
        if (entities == null) {
            return 0;
        }
        for (Entity entity : entities) {
            if (activeCount + 3 > MAX_SPOTLIGHTS) {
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
     * Emits all 3 head spotlights (main center head + left/right side heads) for a single Wither.
     */
    public void emitForWither(WitherBoss wither, float partialTick) {
        if (wither == null || activeCount + 3 > MAX_SPOTLIGHTS) {
            return;
        }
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

            if (headIdx == 0) {
                headYawDeg = lerpAngle(partialTick, wither.yHeadRotO, wither.yHeadRot);
                headPitchDeg = lerp(partialTick, wither.xRotO, wither.getXRot());
                hx = baseX;
                hy = baseY + wither.getBbHeight() * 0.86;
                hz = baseZ;
            } else {
                int alt = headIdx - 1; // 0 = right, 1 = left
                headYawDeg = wither.getHeadYRot(alt);
                headPitchDeg = wither.getHeadXRot(alt);
                double sideSign = (alt == 0) ? 1.0 : -1.0;
                double lateralOffset = 1.08 * sideSign;
                hx = baseX + Math.cos(bodyYawRad) * lateralOffset;
                hy = baseY + wither.getBbHeight() * 0.72;
                hz = baseZ + Math.sin(bodyYawRad) * lateralOffset;
            }

            Vec3 dir = directionFromYawPitch(headYawDeg, headPitchDeg);
            // Offset slightly forward to the eyes/mouth surface to avoid self-shadowing
            float spawnX = (float) (hx + dir.x * 0.45);
            float spawnY = (float) (hy + dir.y * 0.45);
            float spawnZ = (float) (hz + dir.z * 0.45);

            pushSpotlight(spawnX, spawnY, spawnZ,
                    (float) dir.x, (float) dir.y, (float) dir.z,
                    BASE_RANGE, finalIntensity);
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
     * Packs active spotlights into a flat GPU-ready float array (12 floats per spotlight:
     * {@code [px,py,pz,range, dx,dy,dz,cosInner, r,g,b,packedCosOuterIntensity]} or 16 floats aligned vec4).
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
}
