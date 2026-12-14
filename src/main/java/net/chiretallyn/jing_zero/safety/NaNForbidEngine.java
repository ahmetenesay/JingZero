package net.chiretallyn.jing_zero.safety;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>NaNForbidEngine</h1>
 * High-speed deterministic {@code NaN} / {@code ±Infinity} / Tick-Skew firewall protecting JingZero
 * across all engine layers:
 * <ul>
 *   <li><b>NBT &amp; {@code .dat} Persistence:</b> Recursive scrubbing of {@code FloatTag}, {@code DoubleTag},
 *       {@code Pos}, {@code Motion}, {@code Rotation}, {@code Health}, {@code FallDistance}, and {@code Attributes}
 *       during both {@code NbtIo} reads and writes so corrupt floating-point state never hits disk or loads into worlds.</li>
 *   <li><b>Tick Skew &amp; Frame Delta Clamping:</b> Eliminates OS suspend/resume jumps, negative monotonic deltas,
 *       and {@code dt * v -> Inf -> NaN} explosions in client {@code Timer}, server tick loops, and BEPU physics.</li>
 *   <li><b>Entity &amp; LivingEntity State Guards:</b> Enforces finite position, bounded velocity, wrapped finite
 *       angles, and finite health/absorption (preventing "immortal NaN entity" corruption).</li>
 *   <li><b>Core Math &amp; Matrix Hygiene:</b> Sanitizes trigonometry/sqrt inputs, 3x3/4x4 matrices, and quaternions
 *       prior to Intel oneMKL BLAS or Vulkan/Skia upload.</li>
 * </ul>
 */
public final class NaNForbidEngine {

    public static final double MAX_WORLD_COORD = 30_000_000.0;
    public static final double MAX_VERTICAL_COORD = 100_000.0;
    public static final double MAX_ENTITY_SPEED = 128.0;
    public static final float MAX_SAFE_ANGLE_DEG = 100_000.0f;
    public static final float MAX_SAFE_NBT_FLOAT = 1.0e35f;
    public static final double MAX_SAFE_NBT_DOUBLE = 1.0e300;
    public static final float MIN_TICK_DELTA_SEC = 1.0e-5f;
    public static final float MAX_TICK_DELTA_SEC = 0.25f;
    public static final long MAX_TICK_MS_JUMP = 250L;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-NaNForbid");
    private static final int MAX_NBT_DEPTH = 512;
    private static final EnumMap<Domain, AtomicLong> DOMAIN_COUNTS = new EnumMap<>(Domain.class);
    private static final AtomicLong TOTAL_BLOCKED = new AtomicLong(0L);
    private static final AtomicLong LAST_LOG_MS = new AtomicLong(0L);

    static {
        for (Domain d : Domain.values()) {
            DOMAIN_COUNTS.put(d, new AtomicLong(0L));
        }
    }

    private NaNForbidEngine() {
    }

    public static void recordViolation(Domain domain, String detail) {
        TOTAL_BLOCKED.incrementAndGet();
        AtomicLong counter = DOMAIN_COUNTS.get(domain);
        long count = (counter != null) ? counter.incrementAndGet() : 1L;
        long now = System.currentTimeMillis();
        long prev = LAST_LOG_MS.get();
        if (count <= 5L || (now - prev >= 5000L && LAST_LOG_MS.compareAndSet(prev, now))) {
            LOGGER.warn("[NaNForbid:{}] Blocked/sanitized invalid FP value (#{}): {}", domain, count, detail);
        }
    }

    public static long getTotalBlockedCount() {
        return TOTAL_BLOCKED.get();
    }

    public static long getBlockedCount(Domain domain) {
        AtomicLong c = DOMAIN_COUNTS.get(domain);
        return (c != null) ? c.get() : 0L;
    }

    public static Map<Domain, Long> snapshotCounts() {
        EnumMap<Domain, Long> copy = new EnumMap<>(Domain.class);
        for (Domain d : Domain.values()) {
            copy.put(d, getBlockedCount(d));
        }
        return copy;
    }

    public static void resetStats() {
        TOTAL_BLOCKED.set(0L);
        for (AtomicLong c : DOMAIN_COUNTS.values()) {
            c.set(0L);
        }
    }

    /**
     * Flushes IEEE-754 subnormal (denormal) floats and {@code -0.0f} to canonical {@code +0.0f}
     * to prevent FPU microcode traps and negative-zero sign edge cases across native FFM/SIMD boundaries.
     */
    public static float flushSubnormalAndNegZero(float value) {
        if (value == 0.0f || Math.abs(value) < Float.MIN_NORMAL) {
            return 0.0f;
        }
        return value;
    }

    /**
     * Flushes IEEE-754 subnormal (denormal) doubles and {@code -0.0d} to canonical {@code +0.0d}.
     */
    public static double flushSubnormalAndNegZero(double value) {
        if (value == 0.0d || Math.abs(value) < Double.MIN_NORMAL) {
            return 0.0d;
        }
        return value;
    }

    public static boolean isSubnormalOrNegZero(float value) {
        if (value == 0.0f) {
            return Float.floatToRawIntBits(value) == Integer.MIN_VALUE; // -0.0f
        }
        return Math.abs(value) < Float.MIN_NORMAL;
    }

    public static boolean isSubnormalOrNegZero(double value) {
        if (value == 0.0d) {
            return Double.doubleToRawLongBits(value) == Long.MIN_VALUE; // -0.0d
        }
        return Math.abs(value) < Double.MIN_NORMAL;
    }

    public static float sanitizeFloat(float value, float fallback, Domain domain) {
        if (Float.isFinite(value)) {
            return flushSubnormalAndNegZero(value);
        }
        recordViolation(domain, "float=" + value + " -> " + fallback);
        return flushSubnormalAndNegZero(fallback);
    }

    public static double sanitizeDouble(double value, double fallback, Domain domain) {
        if (Double.isFinite(value)) {
            return flushSubnormalAndNegZero(value);
        }
        recordViolation(domain, "double=" + value + " -> " + fallback);
        return flushSubnormalAndNegZero(fallback);
    }

    public static float sanitizeFiniteNonNegativeFloat(float value, float maxCap, float fallback, Domain domain) {
        if (!Float.isFinite(value)) {
            recordViolation(domain, "non-finite float=" + value + " -> " + fallback);
            return flushSubnormalAndNegZero(fallback);
        }
        if (value <= 0.0f) {
            return 0.0f;
        }
        return flushSubnormalAndNegZero(Math.min(value, maxCap));
    }

    public static double sanitizeCoord(double coord, Domain domain) {
        if (!Double.isFinite(coord)) {
            recordViolation(domain, "coord=" + coord + " -> 0.0");
            return 0.0;
        }
        if (coord > MAX_WORLD_COORD) {
            recordViolation(domain, "coord overflow=" + coord + " -> +" + MAX_WORLD_COORD);
            return MAX_WORLD_COORD;
        }
        if (coord < -MAX_WORLD_COORD) {
            recordViolation(domain, "coord underflow=" + coord + " -> -" + MAX_WORLD_COORD);
            return -MAX_WORLD_COORD;
        }
        return flushSubnormalAndNegZero(coord);
    }

    public static double sanitizeVerticalCoord(double y, Domain domain) {
        if (!Double.isFinite(y)) {
            recordViolation(domain, "y=" + y + " -> 64.0");
            return 64.0;
        }
        if (y > MAX_VERTICAL_COORD) {
            recordViolation(domain, "y overflow=" + y);
            return MAX_VERTICAL_COORD;
        }
        if (y < -MAX_VERTICAL_COORD) {
            recordViolation(domain, "y underflow=" + y);
            return -MAX_VERTICAL_COORD;
        }
        return flushSubnormalAndNegZero(y);
    }

    public static double sanitizeVelocity(double v, Domain domain) {
        if (!Double.isFinite(v)) {
            recordViolation(domain, "vel=" + v + " -> 0.0");
            return 0.0;
        }
        if (v > MAX_ENTITY_SPEED) {
            recordViolation(domain, "vel>" + MAX_ENTITY_SPEED + " (" + v + ")");
            return MAX_ENTITY_SPEED;
        }
        if (v < -MAX_ENTITY_SPEED) {
            recordViolation(domain, "vel<-" + MAX_ENTITY_SPEED + " (" + v + ")");
            return -MAX_ENTITY_SPEED;
        }
        return flushSubnormalAndNegZero(v);
    }

    public static float sanitizeAngleDeg(float deg, Domain domain) {
        if (!Float.isFinite(deg)) {
            recordViolation(domain, "angle=" + deg + " -> 0.0");
            return 0.0f;
        }
        if (deg > MAX_SAFE_ANGLE_DEG || deg < -MAX_SAFE_ANGLE_DEG) {
            float wrapped = deg % 360.0f;
            return Float.isFinite(wrapped) ? flushSubnormalAndNegZero(wrapped) : 0.0f;
        }
        return flushSubnormalAndNegZero(deg);
    }

    public static float sanitizeHealth(float health, float maxHealth, Domain domain) {
        float safeMax = (Float.isFinite(maxHealth) && maxHealth > 0.0f) ? maxHealth : 20.0f;
        if (Float.isNaN(health)) {
            float restored = Math.min(safeMax, 20.0f);
            recordViolation(domain, "health=NaN -> " + restored);
            return restored;
        }
        if (health == Float.POSITIVE_INFINITY) {
            recordViolation(domain, "health=+Inf -> " + safeMax);
            return safeMax;
        }
        if (health == Float.NEGATIVE_INFINITY || health < 0.0f) {
            if (!Float.isFinite(health)) {
                recordViolation(domain, "health=-Inf -> 0.0");
            }
            return 0.0f;
        }
        return health;
    }

    public static Vec3 sanitizePosVec3(Vec3 vec, Domain domain) {
        if (vec == null) {
            return Vec3.ZERO;
        }
        if (Double.isFinite(vec.x) && Double.isFinite(vec.y) && Double.isFinite(vec.z)
                && Math.abs(vec.x) <= MAX_WORLD_COORD
                && Math.abs(vec.y) <= MAX_VERTICAL_COORD
                && Math.abs(vec.z) <= MAX_WORLD_COORD) {
            return vec;
        }
        return new Vec3(
                sanitizeCoord(vec.x, domain),
                sanitizeVerticalCoord(vec.y, domain),
                sanitizeCoord(vec.z, domain));
    }

    public static Vec3 sanitizeMotionVec3(Vec3 vec, Domain domain) {
        if (vec == null) {
            return Vec3.ZERO;
        }
        if (Double.isFinite(vec.x) && Double.isFinite(vec.y) && Double.isFinite(vec.z)
                && Math.abs(vec.x) <= MAX_ENTITY_SPEED
                && Math.abs(vec.y) <= MAX_ENTITY_SPEED
                && Math.abs(vec.z) <= MAX_ENTITY_SPEED) {
            return vec;
        }
        return new Vec3(
                sanitizeVelocity(vec.x, domain),
                sanitizeVelocity(vec.y, domain),
                sanitizeVelocity(vec.z, domain));
    }

    /**
     * Guards against OS clock skew / monotonic jitter in tick timers.
     * Prevents negative elapsed durations and huge multi-second wake spikes.
     */
    public static long clampTickElapsedMs(long rawDeltaMs) {
        if (rawDeltaMs < 0L) {
            recordViolation(Domain.TICK_SKEW, "negative elapsedMs=" + rawDeltaMs + " -> 0");
            return 0L;
        }
        if (rawDeltaMs > MAX_TICK_MS_JUMP) {
            recordViolation(Domain.TICK_SKEW, "clock-jump elapsedMs=" + rawDeltaMs + " -> " + MAX_TICK_MS_JUMP);
            return MAX_TICK_MS_JUMP;
        }
        return rawDeltaMs;
    }

    public static float clampTickDeltaSec(float dtSec, Domain domain) {
        if (!Float.isFinite(dtSec) || dtSec <= 0.0f) {
            recordViolation(domain, "invalid dtSec=" + dtSec + " -> " + (1.0f / 60.0f));
            return 1.0f / 60.0f;
        }
        if (dtSec > MAX_TICK_DELTA_SEC) {
            recordViolation(domain, "dtSec spike=" + dtSec + " -> " + MAX_TICK_DELTA_SEC);
            return MAX_TICK_DELTA_SEC;
        }
        return Math.max(MIN_TICK_DELTA_SEC, dtSec);
    }

    public static void sanitizeMatrix16(float[] m, boolean identityFallback) {
        if (m == null || m.length < 16) return;
        boolean bad = false;
        for (int i = 0; i < 16; i++) {
            float v = m[i];
            if (!Float.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_FLOAT) {
                bad = true;
                break;
            }
            if (isSubnormalOrNegZero(v)) {
                m[i] = 0.0f;
            }
        }
        if (!bad) return;
        recordViolation(Domain.MATH_MATRIX, "non-finite or overflow element in 4x4 matrix");
        if (identityFallback) {
            java.util.Arrays.fill(m, 0, 16, 0.0f);
            m[0] = m[5] = m[10] = m[15] = 1.0f;
        } else {
            for (int i = 0; i < 16; i++) {
                float v = m[i];
                if (!Float.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_FLOAT) {
                    m[i] = (i % 5 == 0) ? 1.0f : 0.0f;
                } else {
                    m[i] = flushSubnormalAndNegZero(v);
                }
            }
        }
    }

    public static void sanitizeMatrix9(float[] m, boolean identityFallback) {
        if (m == null || m.length < 9) return;
        boolean bad = false;
        for (int i = 0; i < 9; i++) {
            float v = m[i];
            if (!Float.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_FLOAT) {
                bad = true;
                break;
            }
            if (isSubnormalOrNegZero(v)) {
                m[i] = 0.0f;
            }
        }
        if (!bad) return;
        recordViolation(Domain.MATH_MATRIX, "non-finite or overflow element in 3x3 matrix");
        if (identityFallback) {
            java.util.Arrays.fill(m, 0, 9, 0.0f);
            m[0] = m[4] = m[8] = 1.0f;
        } else {
            for (int i = 0; i < 9; i++) {
                float v = m[i];
                if (!Float.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_FLOAT) {
                    m[i] = (i % 4 == 0) ? 1.0f : 0.0f;
                } else {
                    m[i] = flushSubnormalAndNegZero(v);
                }
            }
        }
    }

    /**
     * Validates, scrubs subnormals/-0.0f, and renormalizes drifted or extreme-magnitude quaternions
     * using FP64 norm accumulation so values such as {@code 1e20f} never overflow FP32 dot products.
     */
    public static void sanitizeQuaternion4(float[] q) {
        if (q == null || q.length < 4) return;
        if (!Float.isFinite(q[0]) || !Float.isFinite(q[1]) || !Float.isFinite(q[2]) || !Float.isFinite(q[3])) {
            recordViolation(Domain.MATH_MATRIX, "non-finite quaternion -> identity");
            q[0] = 0.0f;
            q[1] = 0.0f;
            q[2] = 0.0f;
            q[3] = 1.0f;
            return;
        }
        double dx = q[0];
        double dy = q[1];
        double dz = q[2];
        double dw = q[3];
        double lenSq = dx * dx + dy * dy + dz * dz + dw * dw;
        if (!Double.isFinite(lenSq) || lenSq < 1.0e-12) {
            recordViolation(Domain.MATH_MATRIX, "degenerate quaternion lenSq=" + lenSq + " -> identity");
            q[0] = 0.0f;
            q[1] = 0.0f;
            q[2] = 0.0f;
            q[3] = 1.0f;
            return;
        }
        if (Math.abs(lenSq - 1.0) > 1.0e-3) {
            if (lenSq > 1.0e6) {
                recordViolation(Domain.MATH_MATRIX, "extreme-magnitude quaternion lenSq=" + lenSq + " renormalized");
            }
            double invLen = 1.0 / Math.sqrt(lenSq);
            q[0] = flushSubnormalAndNegZero((float) (dx * invLen));
            q[1] = flushSubnormalAndNegZero((float) (dy * invLen));
            q[2] = flushSubnormalAndNegZero((float) (dz * invLen));
            q[3] = flushSubnormalAndNegZero((float) (dw * invLen));
            return;
        }
        q[0] = flushSubnormalAndNegZero(q[0]);
        q[1] = flushSubnormalAndNegZero(q[1]);
        q[2] = flushSubnormalAndNegZero(q[2]);
        q[3] = flushSubnormalAndNegZero(q[3]);
    }

    /**
     * Deeply scrubs {@code NaN}, {@code ±Infinity}, and out-of-range coordinates from any {@link CompoundTag}
     * ({@code level.dat}, {@code playerdata/*.dat}, chunk NBT, entities, tile entities).
     *
     * @return number of corrupted/non-finite numeric tags repaired
     */
    public static int sanitizeCompoundTag(CompoundTag root) {
        if (root == null) return 0;
        return sanitizeCompoundRecursive(root, 0);
    }

    private static int sanitizeCompoundRecursive(CompoundTag tag, int depth) {
        if (tag == null || depth > MAX_NBT_DEPTH) {
            return 0;
        }
        int fixes = 0;
        // Copy key snapshot cleanly only if keys mutate, or iterate safely over keySet copy to avoid CME on put()
        String[] keys = tag.getAllKeys().toArray(new String[0]);
        for (String key : keys) {
            Tag child = tag.get(key);
            if (child == null) continue;
            byte id = child.getId();
            if (id == Tag.TAG_FLOAT) {
                float v = ((FloatTag) child).getAsFloat();
                if (!Float.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_FLOAT
                        || isSubnormalOrNegZero(v) || isSemanticFloatOutOfBounds(key, v)) {
                    float clean = (!Float.isFinite(v) || isSemanticFloatOutOfBounds(key, v))
                            ? sanitizeNamedFloat(key, v)
                            : (Math.abs(v) > MAX_SAFE_NBT_FLOAT
                            ? clampExtremeFloat(key, v)
                            : flushSubnormalAndNegZero(v));
                    tag.put(key, FloatTag.valueOf(clean));
                    fixes++;
                }
            } else if (id == Tag.TAG_DOUBLE) {
                double v = ((DoubleTag) child).getAsDouble();
                if (!Double.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_DOUBLE || isSubnormalOrNegZero(v)) {
                    double clean;
                    if (!Double.isFinite(v)) {
                        recordViolation(Domain.NBT_DAT, "key='" + key + "' double=" + v + " -> 0.0");
                        clean = 0.0;
                    } else if (Math.abs(v) > MAX_SAFE_NBT_DOUBLE) {
                        clean = Math.copySign(MAX_SAFE_NBT_DOUBLE, v);
                        recordViolation(Domain.NBT_DAT, "key='" + key + "' extreme double=" + v + " -> " + clean);
                    } else {
                        clean = flushSubnormalAndNegZero(v);
                    }
                    tag.put(key, DoubleTag.valueOf(clean));
                    fixes++;
                }
            } else if (id == Tag.TAG_LIST) {
                fixes += sanitizeListTag((ListTag) child, key, depth + 1);
            } else if (id == Tag.TAG_COMPOUND) {
                fixes += sanitizeCompoundRecursive((CompoundTag) child, depth + 1);
            }
        }
        return fixes;
    }

    private static float clampExtremeFloat(String key, float v) {
        float clamped = Math.copySign(MAX_SAFE_NBT_FLOAT, v);
        recordViolation(Domain.NBT_DAT, "key='" + key + "' extreme float=" + v + " -> " + clamped);
        return clamped;
    }

    private static boolean isSemanticFloatOutOfBounds(String key, float v) {
        if ("Health".equals(key)) {
            return v < 0.0f || v > 1.0e6f;
        }
        if ("AbsorptionAmount".equals(key) || "FallDistance".equals(key)) {
            return v < 0.0f || v > 1.0e6f;
        }
        return false;
    }

    private static float sanitizeNamedFloat(String key, float v) {
        if ("Health".equals(key)) {
            return sanitizeHealth(v, 20.0f, Domain.NBT_DAT);
        }
        if ("AbsorptionAmount".equals(key) || "FallDistance".equals(key)) {
            return sanitizeFiniteNonNegativeFloat(v, 1.0e6f, 0.0f, Domain.NBT_DAT);
        }
        return sanitizeFloat(v, 0.0f, Domain.NBT_DAT);
    }

    private static int sanitizeListTag(ListTag list, String parentKey, int depth) {
        if (list == null || depth > MAX_NBT_DEPTH || list.isEmpty()) {
            return 0;
        }
        int fixes = 0;
        byte elemType = list.getElementType();
        if (elemType == Tag.TAG_FLOAT) {
            boolean isRotation = "Rotation".equals(parentKey);
            for (int i = 0; i < list.size(); i++) {
                Tag t = list.get(i);
                if (t instanceof FloatTag ft) {
                    float v = ft.getAsFloat();
                    if (!Float.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_FLOAT
                            || isSubnormalOrNegZero(v) || (isRotation && Math.abs(v) > MAX_SAFE_ANGLE_DEG)) {
                        float clean;
                        if (isRotation) {
                            clean = sanitizeAngleDeg(v, Domain.NBT_DAT);
                        } else if (!Float.isFinite(v)) {
                            clean = sanitizeFloat(v, 0.0f, Domain.NBT_DAT);
                        } else if (Math.abs(v) > MAX_SAFE_NBT_FLOAT) {
                            clean = clampExtremeFloat(parentKey + "[" + i + "]", v);
                        } else {
                            clean = flushSubnormalAndNegZero(v);
                        }
                        list.setTag(i, FloatTag.valueOf(clean));
                        fixes++;
                    }
                }
            }
        } else if (elemType == Tag.TAG_DOUBLE) {
            boolean isPos = "Pos".equals(parentKey);
            boolean isMotion = "Motion".equals(parentKey);
            for (int i = 0; i < list.size(); i++) {
                Tag t = list.get(i);
                if (t instanceof DoubleTag dt) {
                    double v = dt.getAsDouble();
                    if (isPos) {
                        double clean = (i == 1)
                                ? sanitizeVerticalCoord(v, Domain.NBT_DAT)
                                : sanitizeCoord(v, Domain.NBT_DAT);
                        if (Double.doubleToRawLongBits(clean) != Double.doubleToRawLongBits(v)) {
                            list.setTag(i, DoubleTag.valueOf(clean));
                            fixes++;
                        }
                    } else if (isMotion) {
                        double clean = sanitizeVelocity(v, Domain.NBT_DAT);
                        if (Double.doubleToRawLongBits(clean) != Double.doubleToRawLongBits(v)) {
                            list.setTag(i, DoubleTag.valueOf(clean));
                            fixes++;
                        }
                    } else if (!Double.isFinite(v) || Math.abs(v) > MAX_SAFE_NBT_DOUBLE || isSubnormalOrNegZero(v)) {
                        double clean;
                        if (!Double.isFinite(v)) {
                            clean = 0.0;
                            recordViolation(Domain.NBT_DAT, "list['" + parentKey + "'][" + i + "]=" + v + " -> 0.0");
                        } else if (Math.abs(v) > MAX_SAFE_NBT_DOUBLE) {
                            clean = Math.copySign(MAX_SAFE_NBT_DOUBLE, v);
                            recordViolation(Domain.NBT_DAT, "list['" + parentKey + "'][" + i + "] extreme=" + v);
                        } else {
                            clean = flushSubnormalAndNegZero(v);
                        }
                        list.setTag(i, DoubleTag.valueOf(clean));
                        fixes++;
                    }
                }
            }
        } else if (elemType == Tag.TAG_COMPOUND) {
            for (int i = 0; i < list.size(); i++) {
                Tag t = list.get(i);
                if (t instanceof CompoundTag ct) {
                    fixes += sanitizeCompoundRecursive(ct, depth + 1);
                }
            }
        } else if (elemType == Tag.TAG_LIST) {
            for (int i = 0; i < list.size(); i++) {
                Tag t = list.get(i);
                if (t instanceof ListTag nested) {
                    fixes += sanitizeListTag(nested, parentKey, depth + 1);
                }
            }
        }
        return fixes;
    }

    public enum Domain {
        NBT_DAT,
        TICK_SKEW,
        ENTITY_POS,
        ENTITY_MOTION,
        ENTITY_ROTATION,
        ENTITY_FALL,
        LIVING_HEALTH_ATTR,
        MATH_MTH,
        MATH_MATRIX,
        PHYSICS_BEPU,
        CHUNK_REPAIR
    }
}
