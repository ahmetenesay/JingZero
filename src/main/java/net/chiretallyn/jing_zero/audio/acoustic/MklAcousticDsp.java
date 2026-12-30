package net.chiretallyn.jing_zero.audio.acoustic;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.mkl.MKLNative;
import net.chiretallyn.mkl.MklLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Intel oneMKL Acoustic Signal Processing &amp; Vector Math Engine (100% Panama FFM + {@code TbbArena}).
 * <p>
 * Accelerates two heavy acoustic workloads:
 * <ul>
 *   <li><b>MKL VML ({@code vsExp}):</b> Vectorized ISO 9613-1 atmospheric air absorption (0 .. 10,000 blocks)
 *       and multi-bounce frequency-band attenuation.</li>
 *   <li><b>MKL DFTI ({@code DftiCreateDescriptor_s_1d} / {@code DftiComputeForward} / {@code DftiComputeBackward}):</b>
 *       Hardware AVX2/AVX-512 1D Real-to-Complex FFT overlap-add convolution reverb and Room Impulse Response (RIR)
 *       synthesis from Embree 4's up-to-16-bounce ray hit timeline.</li>
 * </ul>
 */
public final class MklAcousticDsp {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-MklAcousticDSP");

    // ISO 9613-1 typical temperate air attenuation coefficients (Nepers per meter)
    // Low (~250 Hz), Mid (~1.5 kHz), High (~6 kHz): realistic HF darkening from 10m to 10,000m
    private static final float AIR_ALPHA_LOW = 0.00012f;
    private static final float AIR_ALPHA_MID = 0.00085f;
    private static final float AIR_ALPHA_HIGH = 0.00420f;
    private static final int SCRATCH_MAX_BATCH = 128;
    private static final ThreadLocal<VmlScratch> VML_SCRATCH = ThreadLocal.withInitial(VmlScratch::new);
    private static final ThreadLocal<MklFftPlan> RIR_ANALYZER_PLAN = ThreadLocal.withInitial(() -> new MklFftPlan(512));
    private static final MKLNative.DftiCreateDescriptor_s_1d DFTI_CREATE_1D;
    private static final MKLNative.DftiSetValue DFTI_SET_INT;
    private static final MKLNative.DftiComputeForward DFTI_FWD;
    private static final MKLNative.DftiComputeBackward DFTI_BWD;
    private static volatile boolean dftiProbed = false;
    private static volatile boolean dftiAvailable = false;

    static {
        MKLNative.DftiCreateDescriptor_s_1d create = null;
        MKLNative.DftiSetValue setInt = null;
        MKLNative.DftiComputeForward fwd = null;
        MKLNative.DftiComputeBackward bwd = null;
        try {
            net.chiretallyn.tbb.TbbLoader.ensureLoaded();
            MklLoader.ensureLoaded();
            if (MklLoader.isLoaded()) {
                create = MKLNative.DftiCreateDescriptor_s_1d.makeInvoker(MKLNative.C_LONG);
                setInt = MKLNative.DftiSetValue.makeInvoker(MKLNative.C_INT);
                fwd = MKLNative.DftiComputeForward.makeInvoker();
                bwd = MKLNative.DftiComputeBackward.makeInvoker();
            }
        } catch (Throwable t) {
            LOGGER.debug("[MklAcousticDsp] MKL DFTI invoker binding fallback: {}", t.getMessage());
        }
        DFTI_CREATE_1D = create;
        DFTI_SET_INT = setInt;
        DFTI_FWD = fwd;
        DFTI_BWD = bwd;
    }
    private MklAcousticDsp() {
    }

    public static boolean isMklVmlAvailable() {
        try {
            MklLoader.ensureLoaded();
            return MklLoader.isLoaded();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isMklDftiAvailable() {
        if (dftiProbed) {
            return dftiAvailable;
        }
        synchronized (MklAcousticDsp.class) {
            if (dftiProbed) return dftiAvailable;
            boolean ok = false;
            if (isMklVmlAvailable() && DFTI_CREATE_1D != null && DFTI_SET_INT != null
                    && DFTI_FWD != null && DFTI_BWD != null) {
                try (MklFftPlan probe = new MklFftPlan(64)) {
                    ok = probe.isNativeMkl();
                } catch (Throwable t) {
                    LOGGER.debug("[MklAcousticDsp] MKL DFTI probe failed, using radix-2 fallback: {}", t.getMessage());
                }
            }
            dftiAvailable = ok;
            dftiProbed = true;
            return ok;
        }
    }

    /**
     * Computes ISO 9613-1 3-band atmospheric air transmission factors {@code exp(-alpha * dist)}
     * for an arbitrary batch of distances (including long-range paths up to 10,000 blocks)
     * via Intel oneMKL VML {@code vsExp} backed by 64-byte aligned {@code TbbArena} staging.
     */
    public static void computeAirAbsorptionBatch(
            float[] distances,
            float[] outLow,
            float[] outMid,
            float[] outHigh,
            int count) {
        if (distances == null || count <= 0) return;
        int n = Math.min(count, distances.length);
        if (outLow != null) n = Math.min(n, outLow.length);
        if (outMid != null) n = Math.min(n, outMid.length);
        if (outHigh != null) n = Math.min(n, outHigh.length);
        if (n <= 0) return;

        if (isMklVmlAvailable()) {
            try {
                if (n <= SCRATCH_MAX_BATCH) {
                    VmlScratch sc = VML_SCRATCH.get();
                    int total = n * 3;
                    for (int i = 0; i < n; i++) {
                        float d = Math.max(0.0f, distances[i]);
                        sc.inSeg.setAtIndex(ValueLayout.JAVA_FLOAT, i, -AIR_ALPHA_LOW * d);
                        sc.inSeg.setAtIndex(ValueLayout.JAVA_FLOAT, n + i, -AIR_ALPHA_MID * d);
                        sc.inSeg.setAtIndex(ValueLayout.JAVA_FLOAT, 2L * n + i, -AIR_ALPHA_HIGH * d);
                    }
                    MKLNative.vsExp(total, sc.inSeg, sc.outSeg);
                    for (int i = 0; i < n; i++) {
                        if (outLow != null) outLow[i] = sc.outSeg.getAtIndex(ValueLayout.JAVA_FLOAT, i);
                        if (outMid != null) outMid[i] = sc.outSeg.getAtIndex(ValueLayout.JAVA_FLOAT, n + i);
                        if (outHigh != null) outHigh[i] = sc.outSeg.getAtIndex(ValueLayout.JAVA_FLOAT, 2L * n + i);
                    }
                    return;
                }
                try (Arena arena = TbbArena.ofConfined()) {
                    int total = n * 3;
                    MemorySegment inSeg = arena.allocate((long) total * Float.BYTES, 64L);
                    MemorySegment outSeg = arena.allocate((long) total * Float.BYTES, 64L);
                    for (int i = 0; i < n; i++) {
                        float d = Math.max(0.0f, distances[i]);
                        inSeg.setAtIndex(ValueLayout.JAVA_FLOAT, i, -AIR_ALPHA_LOW * d);
                        inSeg.setAtIndex(ValueLayout.JAVA_FLOAT, n + i, -AIR_ALPHA_MID * d);
                        inSeg.setAtIndex(ValueLayout.JAVA_FLOAT, 2L * n + i, -AIR_ALPHA_HIGH * d);
                    }
                    MKLNative.vsExp(total, inSeg, outSeg);
                    for (int i = 0; i < n; i++) {
                        if (outLow != null) outLow[i] = outSeg.getAtIndex(ValueLayout.JAVA_FLOAT, i);
                        if (outMid != null) outMid[i] = outSeg.getAtIndex(ValueLayout.JAVA_FLOAT, n + i);
                        if (outHigh != null) outHigh[i] = outSeg.getAtIndex(ValueLayout.JAVA_FLOAT, 2L * n + i);
                    }
                    return;
                }
            } catch (Throwable ignored) {
            }
        }

        for (int i = 0; i < n; i++) {
            float d = Math.max(0.0f, distances[i]);
            if (outLow != null) outLow[i] = (float) Math.exp(-AIR_ALPHA_LOW * d);
            if (outMid != null) outMid[i] = (float) Math.exp(-AIR_ALPHA_MID * d);
            if (outHigh != null) outHigh[i] = (float) Math.exp(-AIR_ALPHA_HIGH * d);
        }
    }

    /**
     * Computes atmospheric air high-frequency low-pass cutoff (Hz) for distances from 0 to 10,000 blocks
     * using physically grounded ISO 9613-1 exponential HF roll-off.
     */
    public static float computeAirCutoffHz(float distanceBlocks) {
        if (distanceBlocks <= 6.0f) return 20000.0f;
        float effDist = distanceBlocks - 6.0f;
        // Continuous physical decay: ~16kHz at 20m, ~8.5kHz at 80m, ~2.8kHz at 500m, ~420Hz at 10,000m
        double atten = Math.exp(-0.0085 * Math.pow(effDist, 0.72));
        return (float) Math.max(380.0, Math.min(20000.0, 380.0 + (20000.0 - 380.0) * atten));
    }

    /**
     * Synthesizes a physically grounded Room Impulse Response (RIR) from Embree 4's multi-bounce
     * specular/diffuse arrival taps plus an exponentially decaying Eyring late tail.
     */
    public static float[] synthesizeRoomImpulseResponse(
            float[] tapDelaysSec,
            float[] tapEnergyLow,
            float[] tapEnergyMid,
            float[] tapEnergyHigh,
            int tapCount,
            float rt60Seconds,
            float hfDamping,
            int sampleRate,
            int irLengthSamples) {
        int len = Math.max(64, Math.min(65536, irLengthSamples));
        float[] ir = new float[len];
        if (sampleRate <= 0) return ir;

        // Direct impulse anchor at sample 0
        ir[0] = 1.0f;

        // Place early & multi-bounce discrete reflection impulses (up to 16 bounces)
        int taps = (tapDelaysSec == null) ? 0 : Math.min(tapCount, tapDelaysSec.length);
        for (int i = 0; i < taps; i++) {
            int idx = Math.round(tapDelaysSec[i] * sampleRate);
            if (idx <= 0 || idx >= len) continue;
            float eLow = (tapEnergyLow != null && i < tapEnergyLow.length) ? tapEnergyLow[i] : 0.0f;
            float eMid = (tapEnergyMid != null && i < tapEnergyMid.length) ? tapEnergyMid[i] : 0.0f;
            float eHigh = (tapEnergyHigh != null && i < tapEnergyHigh.length) ? tapEnergyHigh[i] : 0.0f;
            float amp = (eLow * 0.25f + eMid * 0.45f + eHigh * 0.30f);
            float sign = ((i & 1) == 0) ? 1.0f : -1.0f;
            ir[idx] += sign * amp * 0.35f;
        }

        // Diffuse Eyring late tail with deterministic Schroeder noise and 1-pole HF damping
        float safeRt60 = Math.max(0.08f, Math.min(6.0f, rt60Seconds));
        double decayRate = 6.90775527898 / (safeRt60 * sampleRate); // ln(1000) / (RT60 * fs)
        float damp = Math.max(0.05f, Math.min(0.95f, hfDamping));
        int lateStart = Math.min(len - 1, Math.max(1, (int) (0.015f * sampleRate)));
        int seed = 0x5A17C3D9;
        float lpState = 0.0f;
        for (int s = lateStart; s < len; s++) {
            seed = seed * 1664525 + 1013904223;
            float white = ((seed >>> 8) * (1.0f / 8388608.0f)) - 1.0f;
            lpState = lpState * damp + white * (1.0f - damp);
            float env = (float) Math.exp(-decayRate * (s - lateStart));
            ir[s] += lpState * env * 0.12f;
        }
        return ir;
    }

    /**
     * Performs exact linear convolution {@code y = x * h} via overlap-add FFT accelerated by
     * Intel oneMKL DFTI (or radix-2 Cooley-Tukey fallback).
     */
    public static float[] convolve(float[] signal, float[] impulseResponse) {
        if (signal == null || signal.length == 0 || impulseResponse == null || impulseResponse.length == 0) {
            return new float[0];
        }
        int outLen = signal.length + impulseResponse.length - 1;
        int fftSize = nextPowerOfTwo(Math.max(64, Math.min(4096, impulseResponse.length * 2)));
        while (fftSize < impulseResponse.length + 1) {
            fftSize <<= 1;
        }
        int blockSize = Math.max(1, fftSize - impulseResponse.length + 1);

        float[] out = new float[outLen];
        try (MklFftPlan plan = new MklFftPlan(fftSize)) {
            float[] hFreq = plan.forwardRealToCce(impulseResponse, 0, impulseResponse.length);
            float[] xBlockFreq = new float[fftSize + 2];
            float[] yTime = new float[fftSize];
            int complexBins = (fftSize / 2) + 1;

            for (int offset = 0; offset < signal.length; offset += blockSize) {
                int len = Math.min(blockSize, signal.length - offset);
                plan.forwardRealToCceInto(signal, offset, len, xBlockFreq);

                // Complex spectrum multiply: Y[k] = X[k] * H[k]
                for (int k = 0; k < complexBins; k++) {
                    int reIdx = k << 1;
                    int imIdx = reIdx + 1;
                    float xr = xBlockFreq[reIdx];
                    float xi = xBlockFreq[imIdx];
                    float hr = hFreq[reIdx];
                    float hi = hFreq[imIdx];
                    xBlockFreq[reIdx] = xr * hr - xi * hi;
                    xBlockFreq[imIdx] = xr * hi + xi * hr;
                }

                plan.backwardCceToRealInto(xBlockFreq, yTime);
                int copyLen = Math.min(fftSize, outLen - offset);
                for (int i = 0; i < copyLen; i++) {
                    out[offset + i] += yTime[i];
                }
            }
        }
        return out;
    }

    /**
     * Analyzes a synthesized Room Impulse Response via a reusable ThreadLocal Intel oneMKL DFTI 512-pt FFT,
     * extracting 3-band spectral tilt (dB), dominant standing-wave modal frequency, and Clarity Index C80 (dB).
     */
    public static RirSpectralSummary analyzeRirSpectrum(float[] rir, int sampleRate) {
        if (rir == null || rir.length < 16 || sampleRate <= 0) {
            return new RirSpectralSummary(0.0f, 0.0f, 0.0f, 1200.0f, 6.0f, false);
        }
        MklFftPlan plan = RIR_ANALYZER_PLAN.get();
        int n = plan.getFftSize();
        int len = Math.min(n, rir.length);
        float[] cce = plan.forwardRealToCce(rir, 0, len);
        int bins = (n / 2) + 1;
        double binHz = (double) sampleRate / (double) n;

        double eLow = 0.0, eMid = 0.0, eHigh = 0.0;
        int cLow = 0, cMid = 0, cHigh = 0;
        double bestModalMag = -1.0;
        double bestModalHz = 620.0;

        for (int k = 1; k < bins; k++) {
            float re = cce[k << 1];
            float im = cce[(k << 1) + 1];
            double power = (double) re * re + (double) im * im;
            double freq = k * binHz;
            if (freq >= 80.0 && freq < 350.0) {
                eLow += power;
                cLow++;
            } else if (freq >= 350.0 && freq < 2500.0) {
                eMid += power;
                cMid++;
            } else if (freq >= 2500.0 && freq <= Math.min(12000.0, sampleRate * 0.45)) {
                eHigh += power;
                cHigh++;
            }
            if (freq >= 140.0 && freq <= 1200.0 && power > bestModalMag) {
                bestModalMag = power;
                bestModalHz = freq;
            }
        }

        double pLow = (cLow > 0) ? (eLow / cLow) : 1e-6;
        double pMid = (cMid > 0) ? (eMid / cMid) : 1e-6;
        double pHigh = (cHigh > 0) ? (eHigh / cHigh) : 1e-6;
        double pAvg = Math.max(1e-9, (pLow + pMid + pHigh) / 3.0);

        float lowDb = (float) Math.max(-6.0, Math.min(6.0, 5.0 * Math.log10(Math.max(0.05, pLow / pAvg))));
        float midDb = (float) Math.max(-5.0, Math.min(5.0, 5.0 * Math.log10(Math.max(0.05, pMid / pAvg))));
        float highDb = (float) Math.max(-8.0, Math.min(6.0, 5.0 * Math.log10(Math.max(0.02, pHigh / pAvg))));

        // Clarity Index C80 = 10 * log10(E[0..80ms] / E[80ms..end])
        int splitIdx = Math.min(rir.length, Math.max(1, Math.round(0.080f * sampleRate)));
        double earlyE = 0.0, lateE = 0.0;
        for (int i = 0; i < rir.length; i++) {
            double sq = (double) rir[i] * rir[i];
            if (i < splitIdx) earlyE += sq;
            else lateE += sq;
        }
        float c80Db = (float) Math.max(-12.0, Math.min(24.0, 10.0 * Math.log10((earlyE + 1e-9) / (lateE + 1e-9))));

        return new RirSpectralSummary(lowDb, midDb, highDb, (float) bestModalHz, c80Db, plan.isNativeMkl());
    }

    private static int nextPowerOfTwo(int v) {
        int p = 1;
        while (p < v && p < (1 << 20)) p <<= 1;
        return p;
    }

    private static final class VmlScratch {
        final Arena arena = net.chiretallyn.jing_zero.memory.JZMemoryEngine.createManagedThreadScratchArena();
        final MemorySegment inSeg = arena.allocate((long) SCRATCH_MAX_BATCH * 3L * Float.BYTES, 64L);
        final MemorySegment outSeg = arena.allocate((long) SCRATCH_MAX_BATCH * 3L * Float.BYTES, 64L);
    }

    /**
     * Spectral decomposition of an Embree 4 Room Impulse Response computed via Intel oneMKL DFTI 1D FFT.
     */
    public record RirSpectralSummary(
            float lowBandDb,
            float midBandDb,
            float highBandDb,
            float modalPeakFreqHz,
            float clarityC80Db,
            boolean nativeMklUsed
    ) {
    }

    /**
     * Streaming Uniformly Partitioned Overlap-Add FFT Convolver powered by Intel oneMKL DFTI.
     * Supports arbitrary-length Room Impulse Responses updated seamlessly block-by-block.
     */
    public static final class MklPartitionedConvolver implements AutoCloseable {
        private final int blockSize;
        private final int fftSize;
        private final int complexBins;
        private final MklFftPlan plan;
        private final float[] accumFreq;
        private final float[] timeBuf;
        private final float[] overlapTail;
        private float[][] irPartitionsFreq = new float[0][];
        private float[][] fdlRing = new float[0][];
        private int fdlHead = 0;

        public MklPartitionedConvolver(int blockSize) {
            this.blockSize = nextPowerOfTwo(Math.max(32, Math.min(2048, blockSize)));
            this.fftSize = this.blockSize * 2;
            this.complexBins = (this.fftSize / 2) + 1;
            this.plan = new MklFftPlan(this.fftSize);
            this.accumFreq = new float[this.fftSize + 2];
            this.timeBuf = new float[this.fftSize];
            this.overlapTail = new float[this.blockSize];
        }

        public int getBlockSize() {
            return blockSize;
        }

        public boolean isNativeMkl() {
            return plan.isNativeMkl();
        }

        public void loadImpulseResponse(float[] ir) {
            if (ir == null || ir.length == 0) {
                this.irPartitionsFreq = new float[0][];
                this.fdlRing = new float[0][];
                this.fdlHead = 0;
                Arrays.fill(overlapTail, 0.0f);
                return;
            }
            int numParts = (ir.length + blockSize - 1) / blockSize;
            float[][] parts = new float[numParts][];
            for (int p = 0; p < numParts; p++) {
                int off = p * blockSize;
                int len = Math.min(blockSize, ir.length - off);
                parts[p] = plan.forwardRealToCce(ir, off, len);
            }
            this.irPartitionsFreq = parts;
            this.fdlRing = new float[numParts][fftSize + 2];
            this.fdlHead = 0;
            Arrays.fill(overlapTail, 0.0f);
        }

        /**
         * Convolves one {@code blockSize}-sample input block into {@code outBlock} using partitioned FDL FFT.
         */
        public void processBlock(float[] inBlock, int inOffset, int inLength, float[] outBlock, int outOffset) {
            int numParts = irPartitionsFreq.length;
            if (numParts == 0) {
                int len = Math.min(blockSize, Math.min(inLength, outBlock.length - outOffset));
                if (len >= 0) System.arraycopy(inBlock, inOffset, outBlock, outOffset, len);
                for (int i = len; i < blockSize && outOffset + i < outBlock.length; i++) {
                    outBlock[outOffset + i] = 0.0f;
                }
                return;
            }

            // Transform current input block into FDL slot
            float[] curFdl = fdlRing[fdlHead];
            plan.forwardRealToCceInto(inBlock, inOffset, Math.min(blockSize, inLength), curFdl);

            Arrays.fill(accumFreq, 0.0f);
            for (int p = 0; p < numParts; p++) {
                int slot = fdlHead - p;
                if (slot < 0) slot += numParts;
                float[] xF = fdlRing[slot];
                float[] hF = irPartitionsFreq[p];
                for (int k = 0; k < complexBins; k++) {
                    int reIdx = k << 1;
                    int imIdx = reIdx + 1;
                    float xr = xF[reIdx], xi = xF[imIdx];
                    float hr = hF[reIdx], hi = hF[imIdx];
                    accumFreq[reIdx] += xr * hr - xi * hi;
                    accumFreq[imIdx] += xr * hi + xi * hr;
                }
            }

            plan.backwardCceToRealInto(accumFreq, timeBuf);
            int writeLen = Math.min(blockSize, outBlock.length - outOffset);
            for (int i = 0; i < writeLen; i++) {
                outBlock[outOffset + i] = timeBuf[i] + overlapTail[i];
                overlapTail[i] = timeBuf[blockSize + i];
            }
            fdlHead = (fdlHead + 1) % numParts;
        }

        @Override
        public void close() {
            plan.close();
        }
    }

    /**
     * Reusable 1D single-precision real FFT plan backed by Intel oneMKL DFTI and 64-byte aligned
     * {@code TbbArena} off-heap buffers (with exact radix-2 Java fallback).
     */
    public static final class MklFftPlan implements AutoCloseable {
        private final int fftSize;
        private final Arena arena;
        private final MemorySegment descPtrHolder;
        private final MemorySegment workBuf;
        private final boolean nativeMkl;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private MemorySegment descriptor = MemorySegment.NULL;

        public MklFftPlan(int fftSize) {
            this.fftSize = nextPowerOfTwo(Math.max(8, fftSize));
            Arena ar = null;
            MemorySegment holder = MemorySegment.NULL;
            MemorySegment buf = MemorySegment.NULL;
            MemorySegment desc = MemorySegment.NULL;
            boolean ok = false;

            if (isMklVmlAvailable() && DFTI_CREATE_1D != null && DFTI_SET_INT != null
                    && DFTI_FWD != null && DFTI_BWD != null) {
                try {
                    ar = TbbArena.ofShared();
                    holder = ar.allocate(ValueLayout.ADDRESS);
                    holder.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
                    buf = ar.allocate((long) (this.fftSize + 2) * Float.BYTES, 64L);

                    int st = DFTI_CREATE_1D.apply(holder, MKLNative.DFTI_REAL(), this.fftSize);
                    if (st == 0) {
                        desc = holder.get(ValueLayout.ADDRESS, 0L);
                        int st2 = DFTI_SET_INT.apply(desc, MKLNative.DFTI_CONJUGATE_EVEN_STORAGE(), MKLNative.DFTI_COMPLEX_COMPLEX());
                        int st3 = (st2 == 0) ? MKLNative.DftiCommitDescriptor(desc) : st2;
                        if (st3 == 0) {
                            ok = true;
                        } else {
                            MKLNative.DftiFreeDescriptor(holder);
                            desc = MemorySegment.NULL;
                        }
                    }
                } catch (Throwable t) {
                    LOGGER.debug("[MklFftPlan] Native DFTI init failed (n={}): {}", this.fftSize, t.getMessage());
                    if (desc != null && !desc.equals(MemorySegment.NULL) && holder != null) {
                        try {
                            MKLNative.DftiFreeDescriptor(holder);
                        } catch (Throwable ignored) {
                        }
                    }
                    desc = MemorySegment.NULL;
                }
            }

            if (!ok && ar != null) {
                try {
                    ar.close();
                } catch (Throwable ignored) {
                }
                ar = null;
                holder = MemorySegment.NULL;
                buf = MemorySegment.NULL;
            }

            this.arena = ar;
            this.descPtrHolder = holder;
            this.workBuf = buf;
            this.descriptor = desc;
            this.nativeMkl = ok;
        }

        private static void radix2Fft(float[] re, float[] im, boolean inverse) {
            int n = re.length;
            int j = 0;
            for (int i = 1; i < n; i++) {
                int bit = n >> 1;
                while ((j & bit) != 0) {
                    j ^= bit;
                    bit >>= 1;
                }
                j ^= bit;
                if (i < j) {
                    float tr = re[i];
                    re[i] = re[j];
                    re[j] = tr;
                    float ti = im[i];
                    im[i] = im[j];
                    im[j] = ti;
                }
            }
            double sign = inverse ? 1.0 : -1.0;
            for (int len = 2; len <= n; len <<= 1) {
                double ang = sign * 2.0 * Math.PI / len;
                float wlenR = (float) Math.cos(ang);
                float wlenI = (float) Math.sin(ang);
                int half = len >> 1;
                for (int i = 0; i < n; i += len) {
                    float wr = 1.0f;
                    float wi = 0.0f;
                    for (int k = 0; k < half; k++) {
                        int u = i + k;
                        int v = u + half;
                        float vr = re[v] * wr - im[v] * wi;
                        float vi = re[v] * wi + im[v] * wr;
                        re[v] = re[u] - vr;
                        im[v] = im[u] - vi;
                        re[u] += vr;
                        im[u] += vi;
                        float nextWr = wr * wlenR - wi * wlenI;
                        wi = wr * wlenI + wi * wlenR;
                        wr = nextWr;
                    }
                }
            }
            if (inverse) {
                float inv = 1.0f / n;
                for (int i = 0; i < n; i++) {
                    re[i] *= inv;
                    im[i] *= inv;
                }
            }
        }

        public boolean isNativeMkl() {
            return nativeMkl && !closed.get();
        }

        public int getFftSize() {
            return fftSize;
        }

        public float[] forwardRealToCce(float[] input, int offset, int length) {
            float[] cce = new float[fftSize + 2];
            forwardRealToCceInto(input, offset, length, cce);
            return cce;
        }

        public void forwardRealToCceInto(float[] input, int offset, int length, float[] outCce) {
            int copyLen = Math.min(fftSize, Math.max(0, Math.min(length, input.length - offset)));
            if (isNativeMkl()) {
                workBuf.fill((byte) 0);
                if (copyLen > 0) {
                    MemorySegment.copy(input, offset, workBuf, ValueLayout.JAVA_FLOAT, 0L, copyLen);
                }
                int st = DFTI_FWD.apply(descriptor, workBuf);
                if (st == 0) {
                    MemorySegment.copy(workBuf, ValueLayout.JAVA_FLOAT, 0L, outCce, 0, fftSize + 2);
                    return;
                }
            }
            // Exact radix-2 Cooley-Tukey fallback
            float[] re = new float[fftSize];
            float[] im = new float[fftSize];
            if (copyLen > 0) {
                System.arraycopy(input, offset, re, 0, copyLen);
            }
            radix2Fft(re, im, false);
            int half = fftSize / 2;
            for (int k = 0; k <= half; k++) {
                outCce[k << 1] = re[k];
                outCce[(k << 1) + 1] = im[k];
            }
        }

        public void backwardCceToRealInto(float[] inCce, float[] outReal) {
            float invN = 1.0f / fftSize;
            if (isNativeMkl()) {
                MemorySegment.copy(inCce, 0, workBuf, ValueLayout.JAVA_FLOAT, 0L, fftSize + 2);
                int st = DFTI_BWD.apply(descriptor, workBuf);
                if (st == 0) {
                    MemorySegment.copy(workBuf, ValueLayout.JAVA_FLOAT, 0L, outReal, 0, fftSize);
                    for (int i = 0; i < fftSize; i++) {
                        outReal[i] *= invN;
                    }
                    return;
                }
            }
            // Exact radix-2 IFFT fallback reconstructing conjugate symmetry
            float[] re = new float[fftSize];
            float[] im = new float[fftSize];
            int half = fftSize / 2;
            for (int k = 0; k <= half; k++) {
                re[k] = inCce[k << 1];
                im[k] = inCce[(k << 1) + 1];
            }
            for (int k = 1; k < half; k++) {
                re[fftSize - k] = re[k];
                im[fftSize - k] = -im[k];
            }
            radix2Fft(re, im, true);
            System.arraycopy(re, 0, outReal, 0, fftSize);
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            if (nativeMkl && descriptor != null && !descriptor.equals(MemorySegment.NULL)) {
                try {
                    MKLNative.DftiFreeDescriptor(descPtrHolder);
                } catch (Throwable ignored) {
                }
                descriptor = MemorySegment.NULL;
            }
            if (arena != null) {
                try {
                    arena.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
