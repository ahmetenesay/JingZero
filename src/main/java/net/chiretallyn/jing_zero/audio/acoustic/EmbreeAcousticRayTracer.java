package net.chiretallyn.jing_zero.audio.acoustic;

import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

import java.util.Arrays;

/**
 * Strictly CPU Intel Embree 4 Acoustic Ray Tracing (ART) Solver.
 * <p>
 * Uses {@link EmbreeWorldAccelerator.VoxelRayScene} ({@code RTC_GEOMETRY_TYPE_QUAD}, AVX2/AVX-512
 * {@code rtcIntersect8}/{@code rtcIntersect16} packets + {@code rtcIntersect1} with zero GPU compute)
 * paired with a parallel per-box {@link AcousticCategory} array derived from Minecraft's
 * {@code SoundType} &amp; {@code FluidState}.
 * <p>
 * Computes:
 * <ul>
 *   <li>Multi-bounce Fibonacci sphere impulse field -> mean free path, enclosure factor, early reflection delay/energy,
 *       and Eyring/Sabine RT60 reverb parameters mapped cleanly for Miniaudio {@code verblib} &amp; {@code ma_delay_node}.</li>
 *   <li>5-ray Fresnel-disk source-to-listener direct occlusion &amp; solid chord-thickness integration ->
 *       direct gain attenuation + {@code ma_lpf_node} cutoff frequency (Hz).</li>
 * </ul>
 */
public final class EmbreeAcousticRayTracer {

    private static final float SPEED_OF_SOUND_MPS = 343.0f;
    private static final float MAX_CUTOFF_HZ = 20000.0f;
    private static final float MIN_CUTOFF_HZ = 280.0f;

    // 6 box face normals matching EmbreeWorldAccelerator.VoxelRayScene quad ordering:
    // 0=-Z, 1=+Z, 2=-Y, 3=+Y, 4=-X, 5=+X
    private static final float[] FACE_NX = {0f, 0f, 0f, 0f, -1f, 1f};
    private static final float[] FACE_NY = {0f, 0f, -1f, 1f, 0f, 0f};
    private static final float[] FACE_NZ = {-1f, 1f, 0f, 0f, 0f, 0f};

    // Fibonacci unit sphere LUTs cached for 16, 32, and 64 primary rays
    private static final float[][] FIB_16 = buildFibonacciDirections(16);
    private static final float[][] FIB_32 = buildFibonacciDirections(32);
    private static final float[][] FIB_64 = buildFibonacciDirections(64);

    private EmbreeAcousticRayTracer() {
    }

    public static EnvironmentMetrics traceEnvironment(
            AcousticScene scene,
            double worldListenerX,
            double worldListenerY,
            double worldListenerZ,
            int rayBudget,
            int maxBounces,
            float maxRange,
            boolean uniformMaterial,
            AcousticCategory listenerFluid) {
        boolean underwater = (listenerFluid == AcousticCategory.LIQUID_WATER);
        boolean underLava = (listenerFluid == AcousticCategory.LIQUID_LAVA);

        if (scene == null || scene.isClosed() || scene.rayScene == null || scene.boxCount == 0) {
            float lpfCap = underLava ? 0.85f : (underwater ? 0.65f : 0.45f);
            float openWet = (underwater || underLava) ? 0.18f : EnvironmentMetrics.OPEN_AIR.reverbWet;
            return new EnvironmentMetrics(
                    underwater || underLava ? 0.45f : 0.05f,
                    24.0f,
                    underwater ? 0.55f : 0.14f,
                    18.0f,
                    0.02f,
                    0.12f,
                    underwater ? 0.35f : 0.10f,
                    lpfCap,
                    openWet,
                    0.50f,
                    0.50f,
                    underwater ? AcousticCategory.LIQUID_WATER : (underLava ? AcousticCategory.LIQUID_LAVA : AcousticCategory.AIR),
                    underwater,
                    underLava
            );
        }

        float[][] dirs = (rayBudget <= 16) ? FIB_16 : (rayBudget >= 64 ? FIB_64 : FIB_32);
        int N = dirs.length;
        int bounces = Math.max(1, Math.min(3, maxBounces));
        float range = Math.max(8.0f, Math.min(64.0f, maxRange));

        float lx = (float) (worldListenerX - scene.anchorX);
        float ly = (float) (worldListenerY - scene.anchorY);
        float lz = (float) (worldListenerZ - scene.anchorZ);

        float[] ox = new float[N];
        float[] oy = new float[N];
        float[] oz = new float[N];
        float[] dx = new float[N];
        float[] dy = new float[N];
        float[] dz = new float[N];
        float[] tNear = new float[N];
        float[] tFar = new float[N];
        float[] energy = new float[N];
        int[] origIdx = new int[N];

        float[] outT = new float[N];
        int[] outBox = new int[N];
        int[] outFace = new int[N];

        for (int i = 0; i < N; i++) {
            ox[i] = lx;
            oy[i] = ly;
            oz[i] = lz;
            dx[i] = dirs[i][0];
            dy[i] = dirs[i][1];
            dz[i] = dirs[i][2];
            tNear[i] = 0.03f;
            tFar[i] = range;
            energy[i] = 1.0f;
            origIdx[i] = i;
        }

        int activeCount = N;

        int primaryHits = 0;
        double primaryHitDistSum = 0.0;
        double primaryReflWeightSum = 0.0;
        double weightedEarlyDistSum = 0.0;

        double totalPathWeight = 0.0;
        double weightedPathDist = 0.0;
        double absSum = 0.0;
        double hfBiasSum = 0.0;
        double reflSum = 0.0;
        double surfaceWeightSum = 0.0;

        double[] categoryScores = new double[AcousticCategory.values().length];

        for (int b = 0; b < bounces && activeCount > 0; b++) {
            scene.rayScene.intersectBatchWithFaces(ox, oy, oz, dx, dy, dz, tNear, tFar, outT, outBox, outFace, activeCount);

            int nextActive = 0;
            for (int i = 0; i < activeCount; i++) {
                int box = outBox[i];
                int face = outFace[i];
                float t = outT[i];
                float w = energy[i];

                if (box < 0 || face < 0 || face > 5) {
                    // Sky escape: contributes long free path at small open-air weight
                    double seg = Math.min(range, t);
                    weightedPathDist += seg * w * 0.35;
                    totalPathWeight += w * 0.35;
                    continue;
                }

                AcousticCategory cat = scene.getMaterial(box, uniformMaterial);
                double absAvg = cat.averageAbsorption();
                double refl = Math.max(0.05, Math.min(0.98, cat.reflectivity));

                weightedPathDist += t * w;
                totalPathWeight += w;

                absSum += absAvg * w;
                hfBiasSum += cat.hfDampingBias() * w;
                reflSum += refl * w;
                surfaceWeightSum += w;
                categoryScores[cat.ordinal()] += w;

                if (b == 0) {
                    primaryHits++;
                    primaryHitDistSum += t;
                    double eRefl = refl * (1.0 / (1.0 + 0.08 * t));
                    primaryReflWeightSum += eRefl;
                    weightedEarlyDistSum += t * eRefl;
                }

                if (b + 1 < bounces) {
                    float nextEnergy = (float) (w * (1.0 - absAvg));
                    if (nextEnergy < 0.06f) {
                        continue;
                    }
                    float nx = FACE_NX[face];
                    float ny = FACE_NY[face];
                    float nz = FACE_NZ[face];

                    float vx = dx[i];
                    float vy = dy[i];
                    float vz = dz[i];
                    float dot = vx * nx + vy * ny + vz * nz;
                    if (dot > 0f) {
                        // Interior backface fallback: flip normal inward
                        nx = -nx;
                        ny = -ny;
                        nz = -nz;
                        dot = -dot;
                    }

                    // Specular reflection vector R = V - 2(V·N)N
                    float rx = vx - 2.0f * dot * nx;
                    float ry = vy - 2.0f * dot * ny;
                    float rz = vz - 2.0f * dot * nz;

                    // Deterministic Lambertian scattering mix proportional to material roughness/scattering
                    float scatter = cat.scattering * 0.45f;
                    if (scatter > 0.01f) {
                        int id = origIdx[i] * 31 + b * 17;
                        float jx = (((id * 1103515245) >> 16) & 255) / 127.5f - 1.0f;
                        float jy = (((id * 214013 + 2531011) >> 16) & 255) / 127.5f - 1.0f;
                        float jz = (((id * 1664525 + 1013904223) >> 16) & 255) / 127.5f - 1.0f;
                        rx = rx * (1.0f - scatter) + (nx + jx * 0.5f) * scatter;
                        ry = ry * (1.0f - scatter) + (ny + jy * 0.5f) * scatter;
                        rz = rz * (1.0f - scatter) + (nz + jz * 0.5f) * scatter;
                    }

                    float len = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
                    if (len < 1e-5f) {
                        rx = nx;
                        ry = ny;
                        rz = nz;
                        len = 1.0f;
                    }
                    rx /= len;
                    ry /= len;
                    rz /= len;

                    float hx = ox[i] + dx[i] * t + nx * 0.025f;
                    float hy = oy[i] + dy[i] * t + ny * 0.025f;
                    float hz = oz[i] + dz[i] * t + nz * 0.025f;

                    ox[nextActive] = hx;
                    oy[nextActive] = hy;
                    oz[nextActive] = hz;
                    dx[nextActive] = rx;
                    dy[nextActive] = ry;
                    dz[nextActive] = rz;
                    tNear[nextActive] = 0.02f;
                    tFar[nextActive] = range * 0.85f;
                    energy[nextActive] = nextEnergy;
                    origIdx[nextActive] = origIdx[i];
                    nextActive++;
                }
            }
            activeCount = nextActive;
        }

        // Compute aggregate acoustic metrics
        float enclosure = (float) primaryHits / (float) N;
        float meanFreePath = (totalPathWeight > 1e-5)
                ? (float) Math.max(1.5, Math.min(range, weightedPathDist / totalPathWeight))
                : range;
        float meanAlpha = (surfaceWeightSum > 1e-5)
                ? (float) Math.max(0.02, Math.min(0.95, absSum / surfaceWeightSum))
                : 0.35f;
        float meanHfDamp = (surfaceWeightSum > 1e-5)
                ? (float) Math.max(0.05, Math.min(0.96, hfBiasSum / surfaceWeightSum))
                : 0.40f;
        float meanRefl = (surfaceWeightSum > 1e-5)
                ? (float) Math.max(0.05, Math.min(0.98, reflSum / surfaceWeightSum))
                : 0.30f;

        // Eyring room equation scaled smoothly by enclosure:
        // RT60 = 0.161 * lambda / (-4 * ln(1 - alpha))
        float lnTerm = (float) Math.max(0.03, -Math.log(Math.max(0.04, 1.0 - meanAlpha)));
        float rawRt60 = (0.161f * meanFreePath) / (4.0f * lnTerm);
        // Scale down in open-air spaces where rays escape to sky
        float enclosedWeight = clamp(enclosure * 1.18f, 0.05f, 1.0f);
        float effectiveRt60 = clamp(rawRt60 * (0.12f + 0.88f * enclosedWeight * enclosedWeight), 0.12f, 4.2f);

        // Dominant hit material for telemetry
        AcousticCategory dominant = AcousticCategory.AIR;
        double bestScore = 0.0;
        for (int c = 1; c < categoryScores.length; c++) {
            if (categoryScores[c] > bestScore) {
                bestScore = categoryScores[c];
                dominant = AcousticCategory.fromOrdinal(c);
            }
        }
        if (underwater) dominant = AcousticCategory.LIQUID_WATER;
        else if (underLava) dominant = AcousticCategory.LIQUID_LAVA;

        // Map to Early Reflection Tap parameters
        float meanPrimaryDist = (primaryHits > 0) ? (float) (primaryHitDistSum / primaryHits) : 12.0f;
        float earlyDist = (primaryReflWeightSum > 1e-5)
                ? (float) (weightedEarlyDistSum / primaryReflWeightSum)
                : meanPrimaryDist;
        // Round-trip acoustic travel time in milliseconds (clamped cleanly to delay bank 14..75 ms)
        float earlyDelayMs = clamp((2.0f * earlyDist / SPEED_OF_SOUND_MPS) * 1000.0f, 14.0f, 75.0f);
        float earlyEnergy = (primaryHits > 0) ? (float) (primaryReflWeightSum / N) : 0.0f;
        float earlyWet = clamp(earlyEnergy * 0.42f * (0.25f + 0.75f * enclosedWeight), 0.0f, 0.36f);
        float earlyDecay = clamp(meanRefl * 0.32f * enclosedWeight, 0.04f, 0.38f);

        // Map to Miniaudio verblib roomSize, damping, width, wet
        float roomSize = clamp((0.16f + effectiveRt60 * 0.22f) * (0.35f + 0.65f * enclosedWeight), 0.08f, 0.94f);
        float damping = meanHfDamp;
        if (underwater) damping = Math.max(damping, 0.78f);
        if (underLava) damping = Math.max(damping, 0.88f);

        float reverbWidth = clamp(0.45f + 0.55f * enclosedWeight, 0.35f, 1.0f);
        float reverbWet = clamp(enclosedWeight * enclosedWeight * meanRefl * (0.22f + 0.14f * Math.min(2.5f, effectiveRt60)), 0.02f, 0.62f);
        if (underwater || underLava) {
            reverbWet = Math.max(reverbWet, 0.22f);
        }

        return new EnvironmentMetrics(
                enclosure,
                meanFreePath,
                effectiveRt60,
                earlyDelayMs,
                earlyWet,
                earlyDecay,
                roomSize,
                damping,
                reverbWet,
                reverbWidth,
                meanAlpha,
                dominant,
                underwater,
                underLava
        );
    }

    /**
     * Traces a 5-ray Fresnel-disk bundle between listener and source on CPU via Embree 4,
     * integrating exact traversed block thicknesses and material transmission coefficients.
     */
    public static OcclusionMetrics traceDirectOcclusion(
            AcousticScene scene,
            double worldListenerX, double worldListenerY, double worldListenerZ,
            double worldSourceX, double worldSourceY, double worldSourceZ,
            float occlusionStrength,
            boolean uniformMaterial,
            boolean airAndFluidDamping,
            AcousticCategory listenerFluid) {

        double dx = worldSourceX - worldListenerX;
        double dy = worldSourceY - worldListenerY;
        double dz = worldSourceZ - worldListenerZ;
        float distance = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);

        float maxOpenCutoff = MAX_CUTOFF_HZ;
        if (airAndFluidDamping) {
            if (listenerFluid == AcousticCategory.LIQUID_LAVA) {
                maxOpenCutoff = 560.0f;
            } else if (listenerFluid == AcousticCategory.LIQUID_WATER) {
                maxOpenCutoff = 1150.0f;
            } else if (distance > 8.0f) {
                // High-frequency air absorption over long outdoor distances
                float airAttn = clamp((distance - 8.0f) / 56.0f, 0.0f, 1.0f);
                maxOpenCutoff = MAX_CUTOFF_HZ - airAttn * 11500.0f;
            }
        }

        if (distance < 0.35f || scene == null || scene.isClosed() || scene.rayScene == null || scene.boxCount == 0) {
            float direct = (airAndFluidDamping && listenerFluid == AcousticCategory.LIQUID_LAVA) ? 0.65f
                    : ((airAndFluidDamping && listenerFluid == AcousticCategory.LIQUID_WATER) ? 0.80f : 1.0f);
            return new OcclusionMetrics(direct, maxOpenCutoff, 0.0f, 0.0f);
        }

        float ux = (float) (dx / distance);
        float uy = (float) (dy / distance);
        float uz = (float) (dz / distance);

        // Build orthonormal basis (tx,ty,tz) & (bx,by,bz) perpendicular to listener->source axis
        float ax = Math.abs(ux) < 0.9f ? 1f : 0f;
        float ay = Math.abs(ux) < 0.9f ? 0f : 1f;
        float az = 0f;
        float tx = uy * az - uz * ay;
        float ty = uz * ax - ux * az;
        float tz = ux * ay - uy * ax;
        float tLen = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (tLen > 1e-5f) {
            tx /= tLen;
            ty /= tLen;
            tz /= tLen;
        }
        float bx = uy * tz - uz * ty;
        float by = uz * tx - ux * tz;
        float bz = ux * ty - uy * tx;

        float lx = (float) (worldListenerX - scene.anchorX);
        float ly = (float) (worldListenerY - scene.anchorY);
        float lz = (float) (worldListenerZ - scene.anchorZ);
        float sx = (float) (worldSourceX - scene.anchorX);
        float sy = (float) (worldSourceY - scene.anchorY);
        float sz = (float) (worldSourceZ - scene.anchorZ);

        // Fresnel aperture radius (small when close, max 0.32m so thin doorways blend smoothly)
        float spread = Math.min(0.32f, distance * 0.05f);
        float[] probeWeight = {0.40f, 0.15f, 0.15f, 0.15f, 0.15f};
        float[] offT = {0.0f, spread, -spread, 0.0f, 0.0f};
        float[] offB = {0.0f, 0.0f, 0.0f, spread, -spread};

        double accumGain = 0.0;
        double accumCutoff = 0.0;
        double accumOcc = 0.0;
        double accumThick = 0.0;

        float[] boxBuf = new float[6];
        EmbreeWorldAccelerator.RayHitResult hit = new EmbreeWorldAccelerator.RayHitResult();
        for (int p = 0; p < 5; p++) {
            float psx = sx + tx * offT[p] + bx * offB[p];
            float psy = sy + ty * offT[p] + by * offB[p];
            float psz = sz + tz * offT[p] + bz * offB[p];

            float pvx = psx - lx;
            float pvy = psy - ly;
            float pvz = psz - lz;
            float pDist = (float) Math.sqrt(pvx * pvx + pvy * pvy + pvz * pvz);
            if (pDist < 0.05f) {
                accumGain += probeWeight[p];
                accumCutoff += probeWeight[p] * maxOpenCutoff;
                continue;
            }
            float pdx = pvx / pDist;
            float pdy = pvy / pDist;
            float pdz = pvz / pDist;

            // Stop just short of source block center so wall-mounted sounds (chests/noteblocks/levers) aren't self-occluded
            float tLimit = Math.max(0.05f, pDist - 0.30f);

            double rayGain = 1.0;
            double hfAbsSum = 0.0;
            double solidThick = 0.0;

            float tCur = 0.02f;
            float lastProcessedT = 0.0f;
            float pendingEnterT = -1.0f;
            int pendingEnterBox = -1;
            AcousticCategory pendingMat = AcousticCategory.STONE;

            for (int step = 0; step < 48 && tCur < tLimit; step++) {
                scene.rayScene.intersectRay(lx, ly, lz, pdx, pdy, pdz, tCur, tLimit, hit);
                if (!hit.hit) {
                    if (pendingEnterBox >= 0) {
                        // Source stopped inside a solid block after entry
                        float chord = Math.max(0.05f, tLimit - Math.max(lastProcessedT, pendingEnterT));
                        solidThick += chord;
                        double trans = Math.pow(pendingMat.transmission, chord * occlusionStrength);
                        rayGain *= trans;
                        hfAbsSum += chord * (1.85 * (1.0 - pendingMat.transmission) + 1.40 * pendingMat.absHigh);
                        pendingEnterBox = -1;
                    }
                    break;
                }

                float dot = pdx * hit.ngX + pdy * hit.ngY + pdz * hit.ngZ;
                AcousticCategory cat = scene.getMaterial(hit.primIndex, uniformMaterial);

                if (dot <= 0.0f) {
                    // Entry face of a block/collider
                    if (pendingEnterBox >= 0 && pendingEnterBox != hit.primIndex) {
                        float chord = Math.max(0.02f, hit.t - Math.max(lastProcessedT, pendingEnterT));
                        solidThick += chord;
                        rayGain *= Math.pow(pendingMat.transmission, chord * occlusionStrength);
                        hfAbsSum += chord * (1.85 * (1.0 - pendingMat.transmission) + 1.40 * pendingMat.absHigh);
                        lastProcessedT = hit.t;
                    }
                    pendingEnterT = hit.t;
                    pendingEnterBox = hit.primIndex;
                    pendingMat = cat;
                } else {
                    // Exit face of a block/collider
                    float entryT;
                    if (pendingEnterBox == hit.primIndex && pendingEnterT >= 0.0f) {
                        entryT = Math.max(lastProcessedT, pendingEnterT);
                    } else if (scene.rayScene.getBoxBounds(hit.primIndex, boxBuf)) {
                        // Analytical entry into touching adjacent box (e.g. across section boundaries) or listener inside block
                        float analyticalEnter = computeRayBoxEntryT(lx, ly, lz, pdx, pdy, pdz, boxBuf);
                        entryT = Math.max(lastProcessedT, Math.max(0.0f, Math.min(hit.t, analyticalEnter)));
                    } else {
                        entryT = Math.max(lastProcessedT, hit.t - 0.5f);
                    }
                    float chord = Math.max(0.01f, hit.t - entryT);
                    solidThick += chord;
                    AcousticCategory mat = (pendingEnterBox == hit.primIndex) ? pendingMat : cat;
                    rayGain *= Math.pow(mat.transmission, chord * occlusionStrength);
                    hfAbsSum += chord * (1.85 * (1.0 - mat.transmission) + 1.40 * mat.absHigh);
                    lastProcessedT = hit.t;
                    pendingEnterBox = -1;
                    pendingEnterT = -1.0f;
                }

                tCur = hit.t + 0.002f;
                if (rayGain < 0.01) {
                    rayGain = 0.01;
                }
            }

            double scaledGain = clamp((float) rayGain, 0.06f, 1.0f);
            double cutoff = maxOpenCutoff * Math.exp(-hfAbsSum * 1.25 * occlusionStrength);
            cutoff = Math.max(MIN_CUTOFF_HZ, Math.min(maxOpenCutoff, cutoff));

            double occ = 1.0 - scaledGain;
            accumGain += probeWeight[p] * scaledGain;
            accumCutoff += probeWeight[p] * cutoff;
            accumOcc += probeWeight[p] * occ;
            accumThick += probeWeight[p] * solidThick;
        }

        float finalGain = clamp((float) accumGain, 0.08f, 1.0f);
        if (airAndFluidDamping) {
            if (listenerFluid == AcousticCategory.LIQUID_LAVA) finalGain *= 0.65f;
            else if (listenerFluid == AcousticCategory.LIQUID_WATER) finalGain *= 0.82f;
        }

        float finalCutoff = clamp((float) accumCutoff, MIN_CUTOFF_HZ, maxOpenCutoff);
        return new OcclusionMetrics(
                finalGain,
                finalCutoff,
                clamp((float) accumOcc, 0.0f, 1.0f),
                (float) accumThick
        );
    }

    private static float[][] buildFibonacciDirections(int count) {
        float[][] dirs = new float[count][3];
        double goldenAngle = Math.PI * (3.0 - Math.sqrt(5.0));
        for (int i = 0; i < count; i++) {
            double y = 1.0 - (2.0 * (i + 0.5)) / count;
            double radius = Math.sqrt(Math.max(0.0, 1.0 - y * y));
            double theta = goldenAngle * i;
            dirs[i][0] = (float) (Math.cos(theta) * radius);
            dirs[i][1] = (float) y;
            dirs[i][2] = (float) (Math.sin(theta) * radius);
        }
        return dirs;
    }

    // -------------------------------------------------------------------------
    // 1. MULTI-BOUNCE ENVIRONMENT SOLVER (SIMD AVX2/AVX-512 PACKETS ON CPU)
    // -------------------------------------------------------------------------

    private static float clamp(float val, float min, float max) {
        if (Float.isNaN(val)) return min;
        return Math.max(min, Math.min(max, val));
    }

    private static float computeRayBoxEntryT(
            float ox, float oy, float oz,
            float dx, float dy, float dz,
            float[] box6) {
        float tMin = -Float.MAX_VALUE;
        float tMax = Float.MAX_VALUE;

        if (Math.abs(dx) < 1e-8f) {
            if (ox < box6[0] || ox > box6[3]) return 0.0f;
        } else {
            float inv = 1.0f / dx;
            float t0 = (box6[0] - ox) * inv;
            float t1 = (box6[3] - ox) * inv;
            if (t0 > t1) {
                float tmp = t0;
                t0 = t1;
                t1 = tmp;
            }
            if (t0 > tMin) tMin = t0;
            if (t1 < tMax) tMax = t1;
        }
        if (Math.abs(dy) < 1e-8f) {
            if (oy < box6[1] || oy > box6[4]) return 0.0f;
        } else {
            float inv = 1.0f / dy;
            float t0 = (box6[1] - oy) * inv;
            float t1 = (box6[4] - oy) * inv;
            if (t0 > t1) {
                float tmp = t0;
                t0 = t1;
                t1 = tmp;
            }
            if (t0 > tMin) tMin = t0;
            if (t1 < tMax) tMax = t1;
        }
        if (Math.abs(dz) < 1e-8f) {
            if (oz < box6[2] || oz > box6[5]) return 0.0f;
        } else {
            float inv = 1.0f / dz;
            float t0 = (box6[2] - oz) * inv;
            float t1 = (box6[5] - oz) * inv;
            if (t0 > t1) {
                float tmp = t0;
                t0 = t1;
                t1 = tmp;
            }
            if (t0 > tMin) tMin = t0;
            if (t1 < tMax) tMax = t1;
        }
        return (tMin <= tMax) ? Math.max(0.0f, tMin) : 0.0f;
    }

    // -------------------------------------------------------------------------
    // 2. DIRECT OCCLUSION & CHORD-THICKNESS LPF SOLVER
    // -------------------------------------------------------------------------

    /**
     * Immutable CPU Embree 4 acoustic BVH snapshot anchored in listener-local coordinates.
     */
    public static final class AcousticScene implements AutoCloseable {
        public final double anchorX;
        public final double anchorY;
        public final double anchorZ;
        public final EmbreeWorldAccelerator.VoxelRayScene rayScene;
        public final byte[] boxMaterials; // AcousticCategory.ordinal() per box
        public final int boxCount;
        private volatile boolean closed = false;

        public AcousticScene(double anchorX, double anchorY, double anchorZ, float[] bounds, byte[] boxMaterials, int boxCount) {
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.anchorZ = anchorZ;
            int validCount = (bounds == null || boxMaterials == null || boxCount <= 0)
                    ? 0
                    : Math.min(boxCount, Math.min(bounds.length / 6, boxMaterials.length));
            this.boxCount = validCount;
            if (validCount > 0) {
                this.rayScene = new EmbreeWorldAccelerator.VoxelRayScene(bounds, validCount);
                this.boxMaterials = Arrays.copyOf(boxMaterials, validCount);
            } else {
                this.rayScene = null;
                this.boxMaterials = new byte[0];
            }
        }

        public AcousticCategory getMaterial(int boxIndex, boolean uniformGeometryOnly) {
            if (uniformGeometryOnly) return AcousticCategory.STONE;
            if (boxIndex < 0 || boxIndex >= boxCount) return AcousticCategory.DEFAULT_SOLID;
            return AcousticCategory.fromOrdinal(boxMaterials[boxIndex] & 0xFF);
        }

        public boolean isClosed() {
            return closed;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            if (rayScene != null) {
                rayScene.close();
            }
        }
    }

    // -------------------------------------------------------------------------
    // HELPERS
    // -------------------------------------------------------------------------

    /**
     * Listener environment acoustic response computed by multi-bounce Embree 4 CPU ray tracing.
     */
    public record EnvironmentMetrics(
            float enclosureFactor,
            float meanFreePathBlocks,
            float estimatedRt60Seconds,
            float earlyDelayMs,
            float earlyReflectionWet,
            float earlyReflectionDecay,
            float reverbRoomSize,
            float reverbDamping,
            float reverbWet,
            float reverbWidth,
            float meanAbsorption,
            AcousticCategory dominantSurface,
            boolean listenerUnderwater,
            boolean listenerUnderLava
    ) {
        public static final EnvironmentMetrics OPEN_AIR = new EnvironmentMetrics(
                0.06f, 24.0f, 0.14f, 18.0f, 0.02f, 0.10f,
                0.10f, 0.45f, 0.03f, 0.50f, 0.50f,
                AcousticCategory.AIR, false, false
        );
    }

    /**
     * Source-to-listener direct occlusion &amp; fluid/air attenuation result.
     */
    public record OcclusionMetrics(
            float directGain,
            float lowPassCutoffHz,
            float occlusionFraction,
            float traversedBlocks
    ) {
        public static final OcclusionMetrics CLEAR = new OcclusionMetrics(1.0f, MAX_CUTOFF_HZ, 0.0f, 0.0f);
    }
}
