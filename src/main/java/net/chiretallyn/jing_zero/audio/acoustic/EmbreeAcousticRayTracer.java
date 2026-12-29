package net.chiretallyn.jing_zero.audio.acoustic;

import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

import java.util.Arrays;

/**
 * Strictly CPU Intel Embree 4 Acoustic Ray Tracing (ART) Solver + Intel oneMKL VML Attenuation.
 * <p>
 * Peak acoustic capabilities:
 * <ul>
 *   <li>Ray distance up to <b>10,000 blocks</b> with ISO 9613-1 atmospheric 3-band absorption.</li>
 *   <li>Multi-bounce tracing up to <b>16 bounces</b> with 3-band spectral energy (Low/Mid/High),
 *       Embree 4 {@code RTC_RAY_QUERY_FLAG_COHERENT} / {@code INCOHERENT} traversal, and {@code rtcJoinCommitScene}.</li>
 *   <li>Up to <b>7 primary/Fresnel rays</b> (peak config budget fitting a single 8-wide AVX2 {@code rtcIntersect8} packet)
 *       with exact Fibonacci sphere LUTs (and full compatibility for arbitrary 1..64 callers).</li>
 *   <li>7-ray hexagonal Fresnel-disk direct occlusion &amp; acoustic edge diffraction solver.</li>
 * </ul>
 */
public final class EmbreeAcousticRayTracer {

    private static final float SPEED_OF_SOUND_MPS = 343.0f;
    private static final float MAX_CUTOFF_HZ = 20000.0f;
    private static final float MIN_CUTOFF_HZ = 280.0f;
    private static final float MAX_EARLY_DELAY_MS = 420.0f;

    // 6 box face normals matching EmbreeWorldAccelerator.VoxelRayScene quad ordering:
    // 0=-Z, 1=+Z, 2=-Y, 3=+Y, 4=-X, 5=+X
    private static final float[] FACE_NX = {0f, 0f, 0f, 0f, -1f, 1f};
    private static final float[] FACE_NY = {0f, 0f, -1f, 1f, 0f, 0f};
    private static final float[] FACE_NZ = {-1f, 1f, 0f, 0f, 0f, 0f};

    // Cached Fibonacci unit sphere LUTs for counts 1..64 (1..7 peak config + legacy 16/32/64)
    private static final float[][][] FIB_CACHE = new float[65][][];

    // 7-ray hexagonal Fresnel aperture unit offsets (center + 6-point ring)
    private static final float[] HEX_OFF_T = {
            0.0f, 1.0f, 0.5f, -0.5f, -1.0f, -0.5f, 0.5f
    };
    private static final float[] HEX_OFF_B = {
            0.0f, 0.0f, 0.8660254f, 0.8660254f, 0.0f, -0.8660254f, -0.8660254f
    };

    static {
        for (int n = 1; n <= JZAudioConfig.MAX_ART_RAYS; n++) {
            FIB_CACHE[n] = buildFibonacciDirections(n);
        }
        FIB_CACHE[16] = buildFibonacciDirections(16);
        FIB_CACHE[32] = buildFibonacciDirections(32);
        FIB_CACHE[64] = buildFibonacciDirections(64);
    }

    private EmbreeAcousticRayTracer() {
    }

    private static float[][] getFibonacciDirections(int count) {
        int clamped = Math.max(1, Math.min(64, count));
        float[][] cached = FIB_CACHE[clamped];
        if (cached == null) {
            cached = buildFibonacciDirections(clamped);
            FIB_CACHE[clamped] = cached;
        }
        return cached;
    }

    // -------------------------------------------------------------------------
    // 1. MULTI-BOUNCE 3-BAND ENVIRONMENT SOLVER (UP TO 16 BOUNCES, 10,000 BLOCKS)
    // -------------------------------------------------------------------------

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
                    underLava,
                    underwater ? 2.5f : (underLava ? 4.0f : 0.0f),
                    underwater ? -2.0f : (underLava ? -3.5f : 0.0f),
                    underwater ? -6.0f : (underLava ? -9.0f : 0.0f),
                    underwater ? 420.0f : (underLava ? 210.0f : 1200.0f),
                    0.0f,
                    0,
                    0
            );
        }

        float[][] dirs = getFibonacciDirections(rayBudget);
        int N = dirs.length;
        int bounces = Math.max(JZAudioConfig.MIN_ART_BOUNCES, Math.min(JZAudioConfig.MAX_ART_BOUNCES, maxBounces));
        float range = Math.max(8.0f, Math.min(JZAudioConfig.MAX_ART_RANGE, maxRange));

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
        float[] energyLow = new float[N];
        float[] energyMid = new float[N];
        float[] energyHigh = new float[N];
        float[] cumDist = new float[N];
        int[] origIdx = new int[N];

        float[] outT = new float[N];
        int[] outBox = new int[N];
        int[] outFace = new int[N];

        float[] airLow = new float[N];
        float[] airMid = new float[N];
        float[] airHigh = new float[N];

        for (int i = 0; i < N; i++) {
            ox[i] = lx;
            oy[i] = ly;
            oz[i] = lz;
            dx[i] = dirs[i][0];
            dy[i] = dirs[i][1];
            dz[i] = dirs[i][2];
            tNear[i] = 0.03f;
            tFar[i] = range;
            energyLow[i] = 1.0f;
            energyMid[i] = 1.0f;
            energyHigh[i] = 1.0f;
            cumDist[i] = 0.0f;
            origIdx[i] = i;
        }

        int activeCount = N;
        int maxBounceReached = 0;
        int totalRaySegments = 0;

        int primaryHits = 0;
        int upperRays = 0;
        int upperHits = 0;
        double primaryHitDistSum = 0.0;
        double primaryReflWeightSum = 0.0;
        double weightedEarlyDistSum = 0.0;

        double totalPathWeight = 0.0;
        double weightedPathDist = 0.0;
        double absSum = 0.0;
        double absLowSum = 0.0;
        double absMidSum = 0.0;
        double absHighSum = 0.0;
        double hfBiasSum = 0.0;
        double reflSum = 0.0;
        double surfaceWeightSum = 0.0;
        double bandEnergyLowAccum = 0.0;
        double bandEnergyMidAccum = 0.0;
        double bandEnergyHighAccum = 0.0;

        double[] categoryScores = new double[AcousticCategory.values().length];
        boolean useMkl = JZAudioConfig.getInstance().maMklConvolutionEnabled;

        // Multi-bounce arrival tap timeline (up to N * bounces <= 112 taps) for live MKL DFTI RIR synthesis
        int maxTaps = Math.min(256, N * bounces);
        float[] tapDelaysSec = new float[maxTaps];
        float[] tapELow = new float[maxTaps];
        float[] tapEMid = new float[maxTaps];
        float[] tapEHigh = new float[maxTaps];
        int tapCount = 0;

        for (int b = 0; b < bounces && activeCount > 0; b++) {
            // Embree 4 coherence optimization: primary burst is coherent, diffuse secondary bounces are incoherent
            boolean coherent = (b == 0);
            scene.rayScene.intersectBatchWithFaces(
                    ox, oy, oz, dx, dy, dz, tNear, tFar, outT, outBox, outFace, activeCount, coherent);
            totalRaySegments += activeCount;

            if (useMkl) {
                MklAcousticDsp.computeAirAbsorptionBatch(outT, airLow, airMid, airHigh, activeCount);
            } else {
                for (int i = 0; i < activeCount; i++) {
                    float d = Math.max(0.0f, outT[i]);
                    airLow[i] = (float) Math.exp(-0.00012 * d);
                    airMid[i] = (float) Math.exp(-0.00085 * d);
                    airHigh[i] = (float) Math.exp(-0.00420 * d);
                }
            }

            int nextActive = 0;
            for (int i = 0; i < activeCount; i++) {
                int box = outBox[i];
                int face = outFace[i];
                float t = outT[i];

                if (b == 0 && dirs[origIdx[i]][1] >= -0.05f) {
                    upperRays++;
                }

                if (box < 0 || face < 0 || face > 5) {
                    // Sky escape: weight by pre-miss ray energy so setting artMaxRange=10000 does NOT decay sky weight
                    float preW = energyLow[i] * 0.25f + energyMid[i] * 0.45f + energyHigh[i] * 0.30f;
                    double seg = Math.min(64.0, Math.min(range, t));
                    weightedPathDist += seg * preW * 0.35;
                    totalPathWeight += preW * 0.35;
                    continue;
                }

                if (b == 0 && dirs[origIdx[i]][1] >= -0.05f) {
                    upperHits++;
                }

                float eLow = energyLow[i] * airLow[i];
                float eMid = energyMid[i] * airMid[i];
                float eHigh = energyHigh[i] * airHigh[i];
                float w = eLow * 0.25f + eMid * 0.45f + eHigh * 0.30f;

                maxBounceReached = Math.max(maxBounceReached, b + 1);
                AcousticCategory cat = scene.getMaterial(box, uniformMaterial);
                double absAvg = cat.averageAbsorption();
                double refl = Math.max(0.05, Math.min(0.98, cat.reflectivity));

                weightedPathDist += t * w;
                totalPathWeight += w;

                absSum += absAvg * w;
                absLowSum += cat.absLow * w;
                absMidSum += cat.absMid * w;
                absHighSum += cat.absHigh * w;
                hfBiasSum += cat.hfDampingBias() * w;
                reflSum += refl * w;
                surfaceWeightSum += w;
                categoryScores[cat.ordinal()] += w;

                float postLow = eLow * (1.0f - cat.absLow);
                float postMid = eMid * (1.0f - cat.absMid);
                float postHigh = eHigh * (1.0f - cat.absHigh);
                bandEnergyLowAccum += postLow;
                bandEnergyMidAccum += postMid;
                bandEnergyHighAccum += postHigh;

                float hitCumDist = cumDist[i] + t;
                if (tapCount < maxTaps) {
                    tapDelaysSec[tapCount] = hitCumDist / SPEED_OF_SOUND_MPS;
                    tapELow[tapCount] = postLow;
                    tapEMid[tapCount] = postMid;
                    tapEHigh[tapCount] = postHigh;
                    tapCount++;
                }

                if (b == 0) {
                    primaryHits++;
                    primaryHitDistSum += t;
                    double eRefl = refl * (1.0 / (1.0 + 0.045 * t));
                    primaryReflWeightSum += eRefl;
                    weightedEarlyDistSum += t * eRefl;
                }

                if (b + 1 < bounces) {
                    float nextAvg = postLow * 0.25f + postMid * 0.45f + postHigh * 0.30f;
                    // Low Russian-roulette threshold (0.008) so reflective Stone/Metal/Crystal cavities trace cleanly to 16 bounces
                    if (nextAvg < 0.008f) {
                        continue;
                    }
                    float remainingRange = range - hitCumDist;
                    if (remainingRange <= 0.05f) {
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
                    tFar[nextActive] = remainingRange;
                    energyLow[nextActive] = postLow;
                    energyMid[nextActive] = postMid;
                    energyHigh[nextActive] = postHigh;
                    cumDist[nextActive] = hitCumDist;
                    origIdx[nextActive] = origIdx[i];
                    nextActive++;
                }
            }
            activeCount = nextActive;
        }

        // Compute aggregate acoustic metrics: distinguish open-sky ground hits from true enclosed ceilings/walls
        float rawPrimaryEnclosure = (float) primaryHits / (float) N;
        float upperEnclosure = (upperRays > 0) ? ((float) upperHits / (float) upperRays) : rawPrimaryEnclosure;
        float enclosure = clamp(rawPrimaryEnclosure * (0.20f + 0.80f * upperEnclosure), 0.04f, 1.0f);
        float meanFreePath = (totalPathWeight > 1e-5)
                ? (float) Math.max(1.5, Math.min(range, weightedPathDist / totalPathWeight))
                : Math.min(64.0f, range);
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
        float rawRt60 = (0.161f * Math.min(meanFreePath, 240.0f)) / (4.0f * lnTerm);
        float enclosedWeight = clamp(enclosure * 1.18f, 0.05f, 1.0f);
        float effectiveRt60 = clamp(rawRt60 * (0.12f + 0.88f * enclosedWeight * enclosedWeight), 0.12f, 5.5f);

        // Dominant hit material for telemetry & coloration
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

        // 3-band spectral reflection EQ coloring (dB) derived from Embree 3-band absorption & bounce energy
        float eqLowDb = 0.0f;
        float eqMidDb = 0.0f;
        float eqHighDb = 0.0f;
        float colorPeakFreqHz = 1200.0f;
        float colorPeakGainDb = 0.0f;
        if (surfaceWeightSum > 1e-5) {
            double avgE = Math.max(1e-5, (bandEnergyLowAccum + bandEnergyMidAccum + bandEnergyHighAccum) / 3.0);
            eqLowDb = clamp((float) (6.0 * Math.log10(Math.max(0.15, bandEnergyLowAccum / avgE))), -6.0f, 5.0f);
            eqMidDb = clamp((float) (6.0 * Math.log10(Math.max(0.15, bandEnergyMidAccum / avgE))), -5.0f, 5.0f);
            eqHighDb = clamp((float) (6.0 * Math.log10(Math.max(0.10, bandEnergyHighAccum / avgE))), -8.0f, 5.0f);

            // Surface-specific signature timbre peak for ma_peak_node
            switch (dominant) {
                case METAL -> {
                    colorPeakFreqHz = 3600.0f;
                    colorPeakGainDb = 3.8f * enclosedWeight;
                }
                case CRYSTAL -> {
                    colorPeakFreqHz = 4400.0f;
                    colorPeakGainDb = 4.2f * enclosedWeight;
                }
                case STONE -> {
                    colorPeakFreqHz = 480.0f;
                    colorPeakGainDb = 2.6f * enclosedWeight;
                }
                case WOOD -> {
                    colorPeakFreqHz = 310.0f;
                    colorPeakGainDb = 2.4f * enclosedWeight;
                }
                case GLASS -> {
                    colorPeakFreqHz = 5000.0f;
                    colorPeakGainDb = 2.8f * enclosedWeight;
                }
                case WOOL_SOFT, FOLIAGE_ORGANIC -> {
                    colorPeakFreqHz = 2600.0f;
                    colorPeakGainDb = -3.8f * enclosedWeight;
                }
                case SCULK_ORGANIC -> {
                    colorPeakFreqHz = 220.0f;
                    colorPeakGainDb = 3.2f * enclosedWeight;
                }
                case LIQUID_WATER -> {
                    colorPeakFreqHz = 420.0f;
                    colorPeakGainDb = 4.5f;
                }
                case LIQUID_LAVA -> {
                    colorPeakFreqHz = 210.0f;
                    colorPeakGainDb = 5.5f;
                }
                default -> {
                    colorPeakFreqHz = 1200.0f;
                    colorPeakGainDb = 0.0f;
                }
            }

            // Live Intel oneMKL DFTI 1D FFT spectral analysis of the Embree 16-bounce Room Impulse Response
            if (useMkl && tapCount > 0) {
                float[] liveRir = MklAcousticDsp.synthesizeRoomImpulseResponse(
                        tapDelaysSec, tapELow, tapEMid, tapEHigh, tapCount,
                        effectiveRt60, meanHfDamp, 8000, 512);
                MklAcousticDsp.RirSpectralSummary rirSpec = MklAcousticDsp.analyzeRirSpectrum(liveRir, 8000);
                // Blend FFT-derived room spectral balance (35%) with 3-band ray absorption energy (65%)
                eqLowDb = clamp(eqLowDb * 0.65f + rirSpec.lowBandDb() * 0.35f, -6.0f, 5.0f);
                eqMidDb = clamp(eqMidDb * 0.65f + rirSpec.midBandDb() * 0.35f, -5.0f, 5.0f);
                eqHighDb = clamp(eqHighDb * 0.65f + rirSpec.highBandDb() * 0.35f, -8.0f, 5.0f);
            }
        }
        if (underwater) {
            eqLowDb = Math.max(eqLowDb, 3.0f);
            eqHighDb = Math.min(eqHighDb, -6.5f);
        } else if (underLava) {
            eqLowDb = Math.max(eqLowDb, 4.5f);
            eqHighDb = Math.min(eqHighDb, -8.0f);
        }

        // Map to 5-Tap Early Reflection Delay Bank (4..420 ms) with physical Haas-fusion small-cavity suppression:
        // Inside tiny 2x2x2 holes (meanPrimaryDist ~ 1.0-1.5m), reflections fuse inside ~6 ms and must NEVER sound like a cavern!
        float meanPrimaryDist = (primaryHits > 0) ? (float) (primaryHitDistSum / primaryHits) : 12.0f;
        float earlyDist = (primaryReflWeightSum > 1e-5)
                ? (float) (weightedEarlyDistSum / primaryReflWeightSum)
                : meanPrimaryDist;
        float roomSpaceScale = clamp((meanPrimaryDist - 1.75f) / 3.25f, 0.0f, 1.0f);
        if (!underwater && !underLava) {
            effectiveRt60 *= (0.16f + 0.84f * roomSpaceScale);
        }
        float earlyDelayMs = clamp((2.0f * earlyDist / SPEED_OF_SOUND_MPS) * 1000.0f, 4.0f, MAX_EARLY_DELAY_MS);
        float earlyEnergy = (primaryHits > 0) ? (float) (primaryReflWeightSum / N) : 0.0f;
        float earlyWet = clamp(earlyEnergy * 0.42f * (0.25f + 0.75f * enclosedWeight) * (0.08f + 0.92f * roomSpaceScale), 0.0f, 0.40f);
        float earlyDecay = clamp(meanRefl * 0.34f * enclosedWeight * (0.15f + 0.85f * roomSpaceScale), 0.04f, 0.42f);

        // Map to Miniaudio verblib roomSize, damping, width, wet
        float roomSize = clamp((0.12f + effectiveRt60 * 0.22f) * (0.30f + 0.70f * enclosedWeight) * (0.22f + 0.78f * roomSpaceScale), 0.05f, 0.95f);
        float damping = meanHfDamp;
        if (underwater) damping = Math.max(damping, 0.78f);
        if (underLava) damping = Math.max(damping, 0.88f);

        float reverbWidth = clamp(0.45f + 0.55f * enclosedWeight, 0.35f, 1.0f);
        float rawReverbWet = clamp(enclosedWeight * enclosedWeight * meanRefl * (0.22f + 0.14f * Math.min(2.8f, effectiveRt60)), 0.01f, 0.66f);
        float reverbWet = (underwater || underLava)
                ? Math.max(rawReverbWet, 0.22f)
                : (rawReverbWet * (0.05f + 0.95f * roomSpaceScale * roomSpaceScale));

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
                underLava,
                eqLowDb,
                eqMidDb,
                eqHighDb,
                colorPeakFreqHz,
                colorPeakGainDb,
                maxBounceReached,
                totalRaySegments
        );
    }

    // -------------------------------------------------------------------------
    // 2. 7-RAY HEXAGONAL FRESNEL DIRECT OCCLUSION & DIFFRACTION SOLVER
    // -------------------------------------------------------------------------

    /**
     * Traces up to a 7-ray hexagonal Fresnel-disk bundle (1 center + 6 outer ring) between listener
     * and source on CPU via Embree 4, integrating exact traversed block thicknesses, material
     * transmission coefficients, acoustic edge diffraction, and ISO 9613-1 air absorption up to 10,000 blocks.
     */
    public static OcclusionMetrics traceDirectOcclusion(
            AcousticScene scene,
            double worldListenerX, double worldListenerY, double worldListenerZ,
            double worldSourceX, double worldSourceY, double worldSourceZ,
            float occlusionStrength,
            boolean uniformMaterial,
            boolean airAndFluidDamping,
            AcousticCategory listenerFluid) {
        return traceDirectOcclusion(
                scene, worldListenerX, worldListenerY, worldListenerZ,
                worldSourceX, worldSourceY, worldSourceZ,
                occlusionStrength, uniformMaterial, airAndFluidDamping, listenerFluid,
                JZAudioConfig.getInstance().resolveRayCount()
        );
    }

    public static OcclusionMetrics traceDirectOcclusion(
            AcousticScene scene,
            double worldListenerX, double worldListenerY, double worldListenerZ,
            double worldSourceX, double worldSourceY, double worldSourceZ,
            float occlusionStrength,
            boolean uniformMaterial,
            boolean airAndFluidDamping,
            AcousticCategory listenerFluid,
            int probeRayBudget) {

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
            } else if (distance > 6.0f) {
                maxOpenCutoff = MklAcousticDsp.computeAirCutoffHz(distance);
            }
        }

        if (distance < 0.35f || scene == null || scene.isClosed() || scene.rayScene == null || scene.boxCount == 0) {
            float direct = (airAndFluidDamping && listenerFluid == AcousticCategory.LIQUID_LAVA) ? 0.65f
                    : ((airAndFluidDamping && listenerFluid == AcousticCategory.LIQUID_WATER) ? 0.80f : 1.0f);
            return new OcclusionMetrics(direct, maxOpenCutoff, 0.0f, 0.0f, 0.0f);
        }

        float ux = (float) (dx / distance);
        float uy = (float) (dy / distance);
        float uz = (float) (dz / distance);

        // Orthonormal basis perpendicular to listener->source axis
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

        // Peak 7-ray hexagonal Fresnel aperture (fits inside ONE 8-wide AVX2 rtcIntersect8 call!)
        int probeCount = Math.max(1, Math.min(JZAudioConfig.MAX_ART_RAYS, probeRayBudget));
        float spread = Math.min(0.36f, distance * 0.055f);

        float[] pOx = new float[probeCount];
        float[] pOy = new float[probeCount];
        float[] pOz = new float[probeCount];
        float[] pDx = new float[probeCount];
        float[] pDy = new float[probeCount];
        float[] pDz = new float[probeCount];
        float[] pNear = new float[probeCount];
        float[] pFar = new float[probeCount];
        float[] pWeight = new float[probeCount];
        boolean[] pSkip = new boolean[probeCount];

        float centerW = (probeCount == 1) ? 1.0f : 0.34f;
        float ringW = (probeCount > 1) ? (1.0f - centerW) / (probeCount - 1) : 0.0f;

        for (int p = 0; p < probeCount; p++) {
            pWeight[p] = (p == 0) ? centerW : ringW;
            float psx = sx + (tx * HEX_OFF_T[p] + bx * HEX_OFF_B[p]) * spread;
            float psy = sy + (ty * HEX_OFF_T[p] + by * HEX_OFF_B[p]) * spread;
            float psz = sz + (tz * HEX_OFF_T[p] + bz * HEX_OFF_B[p]) * spread;

            float pvx = psx - lx;
            float pvy = psy - ly;
            float pvz = psz - lz;
            float pDist = (float) Math.sqrt(pvx * pvx + pvy * pvy + pvz * pvz);
            if (pDist < 0.05f) {
                pSkip[p] = true;
                pOx[p] = lx;
                pOy[p] = ly;
                pOz[p] = lz;
                pDx[p] = ux;
                pDy[p] = uy;
                pDz[p] = uz;
                pNear[p] = 0.02f;
                pFar[p] = 0.05f;
            } else {
                pOx[p] = lx;
                pOy[p] = ly;
                pOz[p] = lz;
                pDx[p] = pvx / pDist;
                pDy[p] = pvy / pDist;
                pDz[p] = pvz / pDist;
                pNear[p] = 0.02f;
                pFar[p] = Math.max(0.05f, pDist - 0.30f);
            }
        }

        // Single coherent AVX2 8-wide SIMD probe to quickly detect completely unoccluded paths!
        float[] firstT = new float[probeCount];
        int[] firstBox = new int[probeCount];
        int[] firstFace = new int[probeCount];
        scene.rayScene.intersectBatchWithFaces(
                pOx, pOy, pOz, pDx, pDy, pDz, pNear, pFar, firstT, firstBox, firstFace, probeCount, true);

        double accumGain = 0.0;
        double accumCutoff = 0.0;
        double accumOcc = 0.0;
        double accumThick = 0.0;
        int clearOuterProbes = 0;
        boolean centerBlocked = false;

        int maxSteps = Math.min(256, Math.max(48, (int) (distance * 2.0f)));
        float[] boxBuf = new float[6];
        EmbreeWorldAccelerator.RayHitResult hit = new EmbreeWorldAccelerator.RayHitResult();

        for (int p = 0; p < probeCount; p++) {
            if (pSkip[p] || firstBox[p] < 0) {
                // Fast-path: zero hits along this probe ray
                accumGain += pWeight[p];
                accumCutoff += pWeight[p] * maxOpenCutoff;
                if (p > 0) clearOuterProbes++;
                continue;
            }

            if (p == 0) centerBlocked = true;

            float pdx = pDx[p];
            float pdy = pDy[p];
            float pdz = pDz[p];
            float tLimit = pFar[p];

            double rayGain = 1.0;
            double hfAbsSum = 0.0;
            double solidThick = 0.0;

            // Fast-forward directly to just before the coherent rtcIntersect8 pre-probe first hit!
            float tCur = Math.max(0.02f, firstT[p] - 0.002f);
            float lastProcessedT = 0.0f;
            float pendingEnterT = -1.0f;
            int pendingEnterBox = -1;
            AcousticCategory pendingMat = AcousticCategory.STONE;

            for (int step = 0; step < maxSteps && tCur < tLimit; step++) {
                scene.rayScene.intersectRay(lx, ly, lz, pdx, pdy, pdz, tCur, tLimit, hit);
                if (!hit.hit) {
                    if (pendingEnterBox >= 0) {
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
                    float entryT;
                    if (pendingEnterBox == hit.primIndex && pendingEnterT >= 0.0f) {
                        entryT = Math.max(lastProcessedT, pendingEnterT);
                    } else if (scene.rayScene.getBoxBounds(hit.primIndex, boxBuf)) {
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
            accumGain += pWeight[p] * scaledGain;
            accumCutoff += pWeight[p] * cutoff;
            accumOcc += pWeight[p] * occ;
            accumThick += pWeight[p] * solidThick;
        }

        // Acoustic edge diffraction factor: center blocked while flanking Fresnel rays pass open around corner/doorway
        float diffractionFactor = (centerBlocked && probeCount > 1 && clearOuterProbes > 0)
                ? (float) clearOuterProbes / (float) (probeCount - 1)
                : 0.0f;

        // 2-Segment Over-Rim / Around-Corner Open-Air Kirchhoff-Fresnel Diffraction:
        // Fixes overly muffled mobs inside open-top pits (e.g. 2x2x3 Iron Golem pit) or behind low walls/doorways
        // where straight-line rays clip the stone rim even though open air sits 1-3m above!
        if (centerBlocked && accumGain < 0.75 && distance < 22.0f) {
            float midX = 0.5f * (lx + sx);
            float midY = 0.5f * (ly + sy);
            float midZ = 0.5f * (lz + sz);
            float rimY = Math.max(ly, sy);
            float[][] apexCandidates = new float[][]{
                    {midX, rimY + 1.65f, midZ},            // Over-rim open top (low walls & 2x2x2 pits)
                    {sx, rimY + 2.85f, sz},              // Straight up out of deep 2x2x3 open pit!
                    {midX + tx * 1.55f, midY + 0.35f, midZ + tz * 1.55f}, // Lateral left doorway/corner
                    {midX - tx * 1.55f, midY + 0.35f, midZ - tz * 1.55f}  // Lateral right doorway/corner
            };
            double bestDiffGain = 0.0;
            double bestDiffCutoff = 0.0;
            for (float[] apex : apexCandidates) {
                float ax1 = apex[0] - lx, ay1 = apex[1] - ly, az1 = apex[2] - lz;
                float d1 = (float) Math.sqrt(ax1 * ax1 + ay1 * ay1 + az1 * az1);
                float ax2 = sx - apex[0], ay2 = sy - apex[1], az2 = sz - apex[2];
                float d2 = (float) Math.sqrt(ax2 * ax2 + ay2 * ay2 + az2 * az2);
                if (d1 < 0.15f || d2 < 0.15f) continue;

                scene.rayScene.intersectRay(lx, ly, lz, ax1 / d1, ay1 / d1, az1 / d1, 0.03f, Math.max(0.05f, d1 - 0.10f), hit);
                if (hit.hit) continue;
                scene.rayScene.intersectRay(apex[0], apex[1], apex[2], ax2 / d2, ay2 / d2, az2 / d2, 0.03f, Math.max(0.05f, d2 - 0.28f), hit);
                if (hit.hit) continue;

                // Both segments are completely open air! Apply Kirchhoff-Fresnel path-detour attenuation
                float deltaD = Math.max(0.0f, (d1 + d2) - distance);
                double candGain = 1.0 / (1.0 + 0.32 * deltaD);
                double candCutoff = maxOpenCutoff * Math.exp(-0.16 * deltaD);
                if (candGain > bestDiffGain) {
                    bestDiffGain = candGain;
                    bestDiffCutoff = candCutoff;
                }
            }
            if (bestDiffGain > accumGain) {
                accumGain = bestDiffGain;
                accumCutoff = Math.max(accumCutoff, bestDiffCutoff);
                accumOcc = Math.min(accumOcc, 1.0 - bestDiffGain);
                diffractionFactor = Math.max(diffractionFactor, clamp((float) bestDiffGain, 0.25f, 1.0f));
            }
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
                (float) accumThick,
                diffractionFactor
        );
    }

    private static float[][] buildFibonacciDirections(int count) {
        float[][] dirs = new float[count][3];
        if (count == 1) {
            dirs[0][0] = 0.0f;
            dirs[0][1] = 0.0f;
            dirs[0][2] = -1.0f;
            return dirs;
        }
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

    /**
     * Immutable CPU Embree 4 acoustic BVH snapshot anchored in listener-local coordinates,
     * built with {@code RTC_BUILD_QUALITY_MEDIUM} and TBB-joined {@code rtcJoinCommitScene}.
     */
    public static final class AcousticScene implements AutoCloseable {
        public final double anchorX;
        public final double anchorY;
        public final double anchorZ;
        public final EmbreeWorldAccelerator.VoxelRayScene rayScene;
        public final byte[] boxMaterials;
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
                this.rayScene = new EmbreeWorldAccelerator.VoxelRayScene(bounds, validCount, true);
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

    /**
     * Listener environment acoustic response computed by up-to-16-bounce Embree 4 CPU ray tracing
     * with 3-band spectral EQ coloring and long-range (up to 10,000-block) echo analysis.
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
            boolean listenerUnderLava,
            float materialEqLowDb,
            float materialEqMidDb,
            float materialEqHighDb,
            float materialPeakFreqHz,
            float materialPeakGainDb,
            int maxBounceReached,
            int totalRaySegments
    ) {
        public static final EnvironmentMetrics OPEN_AIR = new EnvironmentMetrics(
                0.06f, 24.0f, 0.14f, 18.0f, 0.02f, 0.10f,
                0.10f, 0.45f, 0.03f, 0.50f, 0.50f,
                AcousticCategory.AIR, false, false,
                0.0f, 0.0f, 0.0f, 1200.0f, 0.0f, 0, 0
        );
    }

    /**
     * Source-to-listener direct occlusion, diffraction &amp; fluid/air attenuation result.
     */
    public record OcclusionMetrics(
            float directGain,
            float lowPassCutoffHz,
            float occlusionFraction,
            float traversedBlocks,
            float diffractionFactor
    ) {
        public static final OcclusionMetrics CLEAR = new OcclusionMetrics(1.0f, MAX_CUTOFF_HZ, 0.0f, 0.0f, 0.0f);
    }
}
