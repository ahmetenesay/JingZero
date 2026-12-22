package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.config.ma_delay_config;
import net.chiretallyn.miniaudio.config.ma_delay_node_config;
import net.chiretallyn.miniaudio.config.ma_splitter_node_config;
import net.chiretallyn.miniaudio.dsp.ma_bpf_node;
import net.chiretallyn.miniaudio.dsp.ma_channel_combiner_node;
import net.chiretallyn.miniaudio.dsp.ma_channel_separator_node;
import net.chiretallyn.miniaudio.dsp.ma_delay_node;
import net.chiretallyn.miniaudio.dsp.ma_hishelf_node;
import net.chiretallyn.miniaudio.dsp.ma_hpf_node;
import net.chiretallyn.miniaudio.dsp.ma_loshelf_node;
import net.chiretallyn.miniaudio.dsp.ma_lpf_node;
import net.chiretallyn.miniaudio.dsp.ma_notch_node;
import net.chiretallyn.miniaudio.dsp.ma_peak_node;
import net.chiretallyn.miniaudio.dsp.ma_reverb_node;
import net.chiretallyn.miniaudio.dsp.ma_splitter_node;
import net.chiretallyn.miniaudio.types.verblib;
import net.chiretallyn.miniaudio.types.verblib_comb;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bare-metal Miniaudio Multichannel Full-DSP Graph Rack utilizing EVERY native Miniaudio filter node:
 * <ul>
 *   <li><b>Master Conditioning &amp; 3-Band Parametric EQ:</b> {@code ma_hpf_node} + {@code ma_loshelf_node}
 *       + {@code ma_peak_node} + {@code ma_hishelf_node} + THX 80 Hz 4th-order LFE {@code ma_lpf_node} crossover
 *       on 5.1 (Logitech Z906) / 7.1 layouts.</li>
 *   <li><b>5-Tap Multichannel Early Reflections &amp; Canyon Echo Bank:</b> 16 ms / 38 ms / 75 ms / 180 ms / 420 ms
 *       parallel {@code ma_delay_node}s feeding a material-colored {@code ma_peak_node} (supports small rooms up to
 *       10,000-block valley echoes).</li>
 *   <li><b>Spectrally Conditioned Discrete Multichannel {@code verblib} Reverb Matrix:</b> {@code ma_hpf_node} (110 Hz
 *       mud cleanup) -> {@code ma_notch_node} (tunnel standing-wave suppression) -> {@code ma_peak_node} (surface
 *       material resonance) -> {@code ma_hishelf_node} (3-band Embree HF rolloff) -> discrete surround {@code verblib}.</li>
 *   <li><b>Fluid Immersion Cavity Resonance Bus:</b> {@code ma_bpf_node} tuned live to 420 Hz (Underwater) or 210 Hz (Lava).</li>
 * </ul>
 */
public final class MiniaudioAcousticBusRack implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-AcousticBusRack");
    private static final float[] TAP_DELAYS_MS = {16.0f, 38.0f, 75.0f, 180.0f, 420.0f};
    private static final int TAP_COUNT = TAP_DELAYS_MS.length;

    private final Arena arena;
    private final int channels;
    private final int eqChannels;
    private final int sampleRate;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final MemorySegment[] delayNodes = new MemorySegment[TAP_COUNT];
    // Master EQ & HPF chain (dry voices enter here -> LFE crossover -> endpoint)
    private final MemorySegment masterHpfNode;
    private final MemorySegment masterLowShelfNode;
    private final MemorySegment masterPeakNode;
    private final MemorySegment masterHighShelfNode;
    private final MemorySegment masterHfsLpfNode;
    private MemorySegment lfeCrossoverLpf;
    private final MemorySegment dryOutputTarget;
    // Early reflections rack (5-tap delay -> material color peak -> 140 Hz sub-bass cleanup HPF -> dryOutputTarget)
    private final MemorySegment earlyInputSplitter;
    private final MemorySegment earlyColorPeakNode;
    private final MemorySegment earlyHpfNode;

    // Reverb rack (HPF -> Notch -> Material LoShelf -> Material Peak -> Material HiShelf -> Multichannel verblib -> endpoint)
    private final MemorySegment reverbInputNode;
    private final MemorySegment reverbHpfNode;
    private final MemorySegment reverbNotchNode;
    private final MemorySegment reverbColorLoShelfNode;
    private final MemorySegment reverbColorPeakNode;
    private final MemorySegment reverbColorHiShelfNode;
    private final List<MemorySegment> reverbNodes = new ArrayList<>(4);
    private final List<MemorySegment> helperSeparators = new ArrayList<>(6);
    private final List<MemorySegment> helperCombiners = new ArrayList<>(6);

    // Fluid immersion resonance bus (ma_bpf_node -> dryOutputTarget)
    private final MemorySegment fluidResonanceBpfNode;

    // Smoothed DSP parameters
    private float curRoomSize = 0.35f;
    private float curDamping = 0.45f;
    private float curWidth = 0.80f;
    private float curEarlyDelayMs = 24.0f;
    private float curEarlyDecay = 0.18f;

    // Applied filter states to avoid unnecessary reinit churn
    private float appliedMasterHpfHz = 20.0f;
    private float appliedEqLowDb = 0.0f;
    private float appliedEqMidDb = 0.0f;
    private float appliedEqHighDb = 0.0f;
    private float appliedMatLoShelfDb = 0.0f;
    private float appliedMatPeakFreqHz = 1200.0f;
    private float appliedMatPeakGainDb = 0.0f;
    private float appliedMatHiShelfDb = 0.0f;
    private float appliedNotchFreqHz = 620.0f;
    private double appliedNotchQ = 12.0;
    private float appliedFluidBpfFreqHz = 420.0f;
    private float appliedFluidGain = 0.0f;
    private float appliedHfsCutoffHz;
    private boolean appliedLfsEnabled = true;

    public MiniaudioAcousticBusRack(MemorySegment nodeGraph, MemorySegment endpoint, int channels, int sampleRate) {
        this.channels = Math.max(1, channels);
        this.eqChannels = (this.channels >= 6) ? (this.channels - 1) : this.channels;
        this.sampleRate = Math.max(8000, sampleRate);
        this.arena = TbbArena.ofShared();

        try {
            // 0 & 1. Build Master HPF + 3-Band Parametric EQ Chain + THX 80 Hz 4th-order LFE Crossover Guard.
            // On 5.1 (Logitech Z906) / 7.1 systems, ch 3 (LFE) bypasses the Master HPF & EQ completely
            // so the subwoofer never receives subsonic HPF ringing or full-band bleed!
            MemorySegment hpfNode = arena.allocate(ma_hpf_node.layout());
            checkRc(Miniaudio.ma_hpf_node_init(
                    nodeGraph, Miniaudio.ma_hpf_node_config_init(arena, this.eqChannels, this.sampleRate, 20.0, 2),
                    MemorySegment.NULL, hpfNode), "masterHpfInit");
            this.masterHpfNode = hpfNode;

            MemorySegment loNode = arena.allocate(ma_loshelf_node.layout());
            checkRc(Miniaudio.ma_loshelf_node_init(
                    nodeGraph, Miniaudio.ma_loshelf_node_config_init(arena, this.eqChannels, this.sampleRate, 0.0, 0.75, 180.0),
                    MemorySegment.NULL, loNode), "masterLowShelfInit");
            this.masterLowShelfNode = loNode;

            MemorySegment midNode = arena.allocate(ma_peak_node.layout());
            checkRc(Miniaudio.ma_peak_node_init(
                    nodeGraph, Miniaudio.ma_peak_node_config_init(arena, this.eqChannels, this.sampleRate, 0.0, 1.0, 1000.0),
                    MemorySegment.NULL, midNode), "masterPeakInit");
            this.masterPeakNode = midNode;

            MemorySegment hiNode = arena.allocate(ma_hishelf_node.layout());
            checkRc(Miniaudio.ma_hishelf_node_init(
                    nodeGraph, Miniaudio.ma_hishelf_node_config_init(arena, this.eqChannels, this.sampleRate, 0.0, 0.75, 5500.0),
                    MemorySegment.NULL, hiNode), "masterHighShelfInit");
            this.masterHighShelfNode = hiNode;

            double initHfsCutoff = Math.min(20000.0, this.sampleRate * 0.45);
            this.appliedHfsCutoffHz = (float) initHfsCutoff;
            MemorySegment hfsLpf = arena.allocate(ma_lpf_node.layout());
            checkRc(Miniaudio.ma_lpf_node_init(
                    nodeGraph, Miniaudio.ma_lpf_node_config_init(arena, this.eqChannels, this.sampleRate, initHfsCutoff, 2),
                    MemorySegment.NULL, hfsLpf), "masterHfsLpfInit");
            this.masterHfsLpfNode = hfsLpf;

            checkRc(Miniaudio.ma_node_attach_output_bus(hpfNode, 0, loNode, 0), "masterHpf->loShelf");
            checkRc(Miniaudio.ma_node_attach_output_bus(loNode, 0, midNode, 0), "loShelf->midPeak");
            checkRc(Miniaudio.ma_node_attach_output_bus(midNode, 0, hiNode, 0), "midPeak->hiShelf");
            checkRc(Miniaudio.ma_node_attach_output_bus(hiNode, 0, hfsLpf, 0), "hiShelf->hfsLpf");

            if (this.channels >= 6) {
                MemorySegment masterSep = arena.allocate(ma_channel_separator_node.layout());
                checkRc(Miniaudio.ma_channel_separator_node_init(
                                nodeGraph, Miniaudio.ma_channel_separator_node_config_init(arena, this.channels), MemorySegment.NULL, masterSep),
                        "masterSepInit");
                helperSeparators.add(masterSep);

                MemorySegment mainComb = arena.allocate(ma_channel_combiner_node.layout());
                checkRc(Miniaudio.ma_channel_combiner_node_init(
                                nodeGraph, Miniaudio.ma_channel_combiner_node_config_init(arena, this.eqChannels), MemorySegment.NULL, mainComb),
                        "mainCombInit");
                helperCombiners.add(mainComb);

                MemorySegment mainSep = arena.allocate(ma_channel_separator_node.layout());
                checkRc(Miniaudio.ma_channel_separator_node_init(
                                nodeGraph, Miniaudio.ma_channel_separator_node_config_init(arena, this.eqChannels), MemorySegment.NULL, mainSep),
                        "mainSepInit");
                helperSeparators.add(mainSep);

                MemorySegment masterComb = arena.allocate(ma_channel_combiner_node.layout());
                checkRc(Miniaudio.ma_channel_combiner_node_init(
                                nodeGraph, Miniaudio.ma_channel_combiner_node_config_init(arena, this.channels), MemorySegment.NULL, masterComb),
                        "masterCombInit");
                helperCombiners.add(masterComb);

                MemorySegment lfeCfg = Miniaudio.ma_lpf_node_config_init(arena, 1, this.sampleRate, 80.0, 4);
                MemorySegment lfeLpf = arena.allocate(ma_lpf_node.layout());
                checkRc(Miniaudio.ma_lpf_node_init(nodeGraph, lfeCfg, MemorySegment.NULL, lfeLpf), "lfeLpfInit");
                this.lfeCrossoverLpf = lfeLpf;

                int eqBus = 0;
                for (int c = 0; c < this.channels; c++) {
                    if (c == 3) {
                        checkRc(Miniaudio.ma_node_attach_output_bus(masterSep, 3, lfeLpf, 0), "masterSep->lfeLpf");
                        checkRc(Miniaudio.ma_node_attach_output_bus(lfeLpf, 0, masterComb, 3), "lfeLpf->masterComb");
                        Miniaudio.ma_node_set_output_bus_volume(lfeLpf, 0, 0.25f);
                    } else {
                        checkRc(Miniaudio.ma_node_attach_output_bus(masterSep, c, mainComb, eqBus), "masterSep->mainComb" + c);
                        checkRc(Miniaudio.ma_node_attach_output_bus(mainSep, eqBus, masterComb, c), "mainSep->masterComb" + c);
                        eqBus++;
                    }
                }
                checkRc(Miniaudio.ma_node_attach_output_bus(mainComb, 0, hpfNode, 0), "mainComb->masterHpf");
                checkRc(Miniaudio.ma_node_attach_output_bus(hfsLpf, 0, mainSep, 0), "hfsLpf->mainSep");
                checkRc(Miniaudio.ma_node_attach_output_bus(masterComb, 0, endpoint, 0), "masterComb->endpoint");
                this.dryOutputTarget = masterSep;
            } else {
                checkRc(Miniaudio.ma_node_attach_output_bus(hfsLpf, 0, endpoint, 0), "hfsLpf->endpoint");
                this.dryOutputTarget = hpfNode;
            }

            // 2. Build 5-tap Early Reflections & Canyon Echo Delay Bank -> Material Color Peak -> 140 Hz HPF -> dryOutputTarget
            // Sub-bass (<140 Hz) bypasses discrete 16..420 ms delay taps so thunder & explosions keep punchy LFE weight with zero comb mud!
            MemorySegment eHpf = arena.allocate(ma_hpf_node.layout());
            checkRc(Miniaudio.ma_hpf_node_init(
                    nodeGraph, Miniaudio.ma_hpf_node_config_init(arena, this.channels, this.sampleRate, 140.0, 2),
                    MemorySegment.NULL, eHpf), "earlyHpfInit");
            this.earlyHpfNode = eHpf;
            checkRc(Miniaudio.ma_node_attach_output_bus(eHpf, 0, dryOutputTarget, 0), "earlyHpf->dryTarget");

            MemorySegment earlyPeak = arena.allocate(ma_peak_node.layout());
            checkRc(Miniaudio.ma_peak_node_init(
                    nodeGraph, Miniaudio.ma_peak_node_config_init(arena, this.channels, this.sampleRate, 0.0, 1.2, 1200.0),
                    MemorySegment.NULL, earlyPeak), "earlyColorPeakInit");
            this.earlyColorPeakNode = earlyPeak;
            checkRc(Miniaudio.ma_node_attach_output_bus(earlyPeak, 0, eHpf, 0), "earlyPeak->earlyHpf");

            MemorySegment splitCfg = Miniaudio.ma_splitter_node_config_init(arena, this.channels);
            ma_splitter_node_config.outputBusCount(splitCfg, TAP_COUNT);
            MemorySegment earlySplit = arena.allocate(ma_splitter_node.layout());
            checkRc(Miniaudio.ma_splitter_node_init(nodeGraph, splitCfg, MemorySegment.NULL, earlySplit),
                    "ma_splitter_node_init(earlyInputSplitter)");
            this.earlyInputSplitter = earlySplit;

            for (int i = 0; i < TAP_COUNT; i++) {
                int delayFrames = Math.max(1, Math.round((TAP_DELAYS_MS[i] / 1000.0f) * this.sampleRate));
                MemorySegment dCfg = Miniaudio.ma_delay_node_config_init(arena, this.channels, this.sampleRate, delayFrames, 0.22f);
                MemorySegment dInner = ma_delay_node_config.delay(dCfg);
                ma_delay_config.delayStart(dInner, 1);
                ma_delay_config.wet(dInner, 1.0f);
                ma_delay_config.dry(dInner, 0.0f);

                MemorySegment dNode = arena.allocate(ma_delay_node.layout());
                checkRc(Miniaudio.ma_delay_node_init(nodeGraph, dCfg, MemorySegment.NULL, dNode),
                        "ma_delay_node_init(tap" + i + ")");
                delayNodes[i] = dNode;
                Miniaudio.ma_delay_node_set_dry(dNode, 0.0f);
                Miniaudio.ma_delay_node_set_wet(dNode, 1.0f);

                checkRc(Miniaudio.ma_node_attach_output_bus(earlyInputSplitter, i, dNode, 0),
                        "attach earlySplitter -> delay" + i);
                checkRc(Miniaudio.ma_node_attach_output_bus(dNode, 0, earlyPeak, 0),
                        "attach delay" + i + " -> earlyColorPeak");
            }

            // 3. Build Fluid Immersion Cavity Resonance BPF Bus (ma_bpf_node -> dryOutputTarget)
            MemorySegment fluidBpf = arena.allocate(ma_bpf_node.layout());
            checkRc(Miniaudio.ma_bpf_node_init(
                    nodeGraph, Miniaudio.ma_bpf_node_config_init(arena, this.channels, this.sampleRate, 420.0, 2),
                    MemorySegment.NULL, fluidBpf), "fluidResonanceBpfInit");
            this.fluidResonanceBpfNode = fluidBpf;
            checkRc(Miniaudio.ma_node_attach_output_bus(fluidBpf, 0, dryOutputTarget, 0), "fluidBpf->dryTarget");
            Miniaudio.ma_node_set_output_bus_volume(fluidBpf, 0, 0.0f);

            // 4. Build Discrete Multichannel verblib Matrix
            MemorySegment verblibEntry;
            if (this.channels <= 2) {
                MemorySegment rNode = initReverbNode(nodeGraph, this.channels, this.sampleRate);
                reverbNodes.add(rNode);
                checkRc(Miniaudio.ma_node_attach_output_bus(rNode, 0, endpoint, 0),
                        "attach reverb(" + this.channels + "ch) -> endpoint");
                verblibEntry = rNode;
            } else {
                MemorySegment sepIn = arena.allocate(ma_channel_separator_node.layout());
                checkRc(Miniaudio.ma_channel_separator_node_init(
                                nodeGraph, Miniaudio.ma_channel_separator_node_config_init(arena, this.channels), MemorySegment.NULL, sepIn),
                        "ma_channel_separator_node_init(in)");
                helperSeparators.add(sepIn);

                MemorySegment combOut = arena.allocate(ma_channel_combiner_node.layout());
                checkRc(Miniaudio.ma_channel_combiner_node_init(
                                nodeGraph, Miniaudio.ma_channel_combiner_node_config_init(arena, this.channels), MemorySegment.NULL, combOut),
                        "ma_channel_combiner_node_init(out)");
                helperCombiners.add(combOut);

                if (this.channels == 4) {
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 0, 1);
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 2, 3);
                } else if (this.channels == 5) {
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 0, 1);
                    wireMonoReverbChannel(nodeGraph, sepIn, combOut, 2);
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 3, 4);
                } else {
                    // 5.1 / 7.1 Surround SMPTE order: 0=FL, 1=FR, 2=FC, 3=LFE, 4=BL, 5=BR, 6=SL, 7=SR
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 0, 1);
                    wireMonoReverbChannel(nodeGraph, sepIn, combOut, 2);
                    // Bypass & mute LFE subwoofer channel so reverb tails stay 100% clean on 5.1 Z906 systems
                    checkRc(Miniaudio.ma_node_attach_output_bus(sepIn, 3, combOut, 3), "attach LFE bypass");
                    Miniaudio.ma_node_set_output_bus_volume(sepIn, 3, 0.0f);
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 4, 5);
                    if (this.channels >= 8) {
                        wireStereoReverbPair(nodeGraph, sepIn, combOut, 6, 7);
                    } else {
                        for (int c = 6; c < this.channels; c++) {
                            wireMonoReverbChannel(nodeGraph, sepIn, combOut, c);
                        }
                    }
                    for (int c = 8; c < this.channels; c++) {
                        wireMonoReverbChannel(nodeGraph, sepIn, combOut, c);
                    }
                }

                checkRc(Miniaudio.ma_node_attach_output_bus(combOut, 0, endpoint, 0),
                        "attach combOut(" + this.channels + "ch) -> endpoint");
                verblibEntry = sepIn;
            }

            // 5. Pre-Reverb 3-Band Spectral Conditioning Chain:
            //    HPF(110Hz) -> Tunnel Notch -> Material LoShelf(240Hz) -> Material Peak -> Material HiShelf(4.2kHz) -> verblibEntry
            MemorySegment rHpf = arena.allocate(ma_hpf_node.layout());
            checkRc(Miniaudio.ma_hpf_node_init(
                    nodeGraph, Miniaudio.ma_hpf_node_config_init(arena, this.channels, this.sampleRate, 110.0, 2),
                    MemorySegment.NULL, rHpf), "reverbHpfInit");
            this.reverbHpfNode = rHpf;

            MemorySegment rNotch = arena.allocate(ma_notch_node.layout());
            checkRc(Miniaudio.ma_notch_node_init(
                    nodeGraph, Miniaudio.ma_notch_node_config_init(arena, this.channels, this.sampleRate, 12.0, 620.0),
                    MemorySegment.NULL, rNotch), "reverbNotchInit");
            this.reverbNotchNode = rNotch;

            MemorySegment rLo = arena.allocate(ma_loshelf_node.layout());
            checkRc(Miniaudio.ma_loshelf_node_init(
                    nodeGraph, Miniaudio.ma_loshelf_node_config_init(arena, this.channels, this.sampleRate, 0.0, 0.75, 240.0),
                    MemorySegment.NULL, rLo), "reverbColorLoShelfInit");
            this.reverbColorLoShelfNode = rLo;

            MemorySegment rPeak = arena.allocate(ma_peak_node.layout());
            checkRc(Miniaudio.ma_peak_node_init(
                    nodeGraph, Miniaudio.ma_peak_node_config_init(arena, this.channels, this.sampleRate, 0.0, 1.25, 1200.0),
                    MemorySegment.NULL, rPeak), "reverbColorPeakInit");
            this.reverbColorPeakNode = rPeak;

            MemorySegment rHi = arena.allocate(ma_hishelf_node.layout());
            checkRc(Miniaudio.ma_hishelf_node_init(
                    nodeGraph, Miniaudio.ma_hishelf_node_config_init(arena, this.channels, this.sampleRate, 0.0, 0.75, 4200.0),
                    MemorySegment.NULL, rHi), "reverbColorHiShelfInit");
            this.reverbColorHiShelfNode = rHi;

            checkRc(Miniaudio.ma_node_attach_output_bus(rHpf, 0, rNotch, 0), "revHpf->revNotch");
            checkRc(Miniaudio.ma_node_attach_output_bus(rNotch, 0, rLo, 0), "revNotch->revLoShelf");
            checkRc(Miniaudio.ma_node_attach_output_bus(rLo, 0, rPeak, 0), "revLoShelf->revPeak");
            checkRc(Miniaudio.ma_node_attach_output_bus(rPeak, 0, rHi, 0), "revPeak->revHiShelf");
            checkRc(Miniaudio.ma_node_attach_output_bus(rHi, 0, verblibEntry, 0), "revHiShelf->verblibEntry");
            this.reverbInputNode = rHpf;

            applyImmediately(curEarlyDelayMs, curEarlyDecay, curRoomSize, curDamping, curWidth);
        } catch (Throwable t) {
            close();
            throw t;
        }
    }

    private static void checkRc(int rc, String op) {
        if (rc != Miniaudio.MA_SUCCESS()) {
            throw new IllegalStateException(op + " failed with Miniaudio code " + rc);
        }
    }

    private static float clamp(float v, float min, float max) {
        if (Float.isNaN(v)) return min;
        return Math.max(min, Math.min(max, v));
    }

    private MemorySegment initReverbNode(MemorySegment nodeGraph, int ch, int sr) {
        MemorySegment rCfg = Miniaudio.ma_reverb_node_config_init(arena, ch, sr);
        MemorySegment rNode = arena.allocate(ma_reverb_node.layout());
        checkRc(Miniaudio.ma_reverb_node_init(nodeGraph, rCfg, MemorySegment.NULL, rNode),
                "ma_reverb_node_init(" + ch + "ch)");
        return rNode;
    }

    private void wireStereoReverbPair(
            MemorySegment nodeGraph,
            MemorySegment sepIn,
            MemorySegment combOut,
            int chA, int chB) {
        MemorySegment combPair = arena.allocate(ma_channel_combiner_node.layout());
        checkRc(Miniaudio.ma_channel_combiner_node_init(
                        nodeGraph, Miniaudio.ma_channel_combiner_node_config_init(arena, 2), MemorySegment.NULL, combPair),
                "combPair(" + chA + "," + chB + ")");
        helperCombiners.add(combPair);

        MemorySegment rev = initReverbNode(nodeGraph, 2, this.sampleRate);
        reverbNodes.add(rev);

        MemorySegment sepPair = arena.allocate(ma_channel_separator_node.layout());
        checkRc(Miniaudio.ma_channel_separator_node_init(
                        nodeGraph, Miniaudio.ma_channel_separator_node_config_init(arena, 2), MemorySegment.NULL, sepPair),
                "sepPair(" + chA + "," + chB + ")");
        helperSeparators.add(sepPair);

        checkRc(Miniaudio.ma_node_attach_output_bus(sepIn, chA, combPair, 0), "sepIn->comb0");
        checkRc(Miniaudio.ma_node_attach_output_bus(sepIn, chB, combPair, 1), "sepIn->comb1");
        checkRc(Miniaudio.ma_node_attach_output_bus(combPair, 0, rev, 0), "combPair->rev");
        checkRc(Miniaudio.ma_node_attach_output_bus(rev, 0, sepPair, 0), "rev->sepPair");
        checkRc(Miniaudio.ma_node_attach_output_bus(sepPair, 0, combOut, chA), "sepPair0->combOut");
        checkRc(Miniaudio.ma_node_attach_output_bus(sepPair, 1, combOut, chB), "sepPair1->combOut");
    }

    private void wireMonoReverbChannel(MemorySegment nodeGraph, MemorySegment sepIn, MemorySegment combOut, int ch) {
        MemorySegment rev = initReverbNode(nodeGraph, 1, this.sampleRate);
        reverbNodes.add(rev);
        checkRc(Miniaudio.ma_node_attach_output_bus(sepIn, ch, rev, 0), "sepIn->monoRev" + ch);
        checkRc(Miniaudio.ma_node_attach_output_bus(rev, 0, combOut, ch), "monoRev" + ch + "->combOut");
    }

    public MemorySegment getEarlyInputNode() {
        return earlyInputSplitter;
    }

    public MemorySegment getReverbInputNode() {
        return reverbInputNode;
    }

    public MemorySegment getFluidResonanceInputNode() {
        return fluidResonanceBpfNode;
    }

    public MemorySegment getDryOutputTarget() {
        return dryOutputTarget;
    }

    /**
     * Smoothly updates 5-tap Early Reflections crossfade + decay and multichannel {@code verblib} room/damping/width.
     */
    public void updateSmooth(float targetDelayMs, float targetDecay, float targetRoomSize, float targetDamping, float targetWidth, float alpha) {
        if (closed.get()) return;
        float k = Math.max(0.02f, Math.min(1.0f, alpha));
        curEarlyDelayMs += (clamp(targetDelayMs, 14.0f, 420.0f) - curEarlyDelayMs) * k;
        curEarlyDecay += (clamp(targetDecay, 0.02f, 0.45f) - curEarlyDecay) * k;
        curRoomSize += (clamp(targetRoomSize, 0.05f, 0.96f) - curRoomSize) * k;
        curDamping += (clamp(targetDamping, 0.02f, 0.96f) - curDamping) * k;
        curWidth += (clamp(targetWidth, 0.10f, 1.0f) - curWidth) * k;
        applyImmediately(curEarlyDelayMs, curEarlyDecay, curRoomSize, curDamping, curWidth);
    }

    /**
     * Updates Master 3-Band EQ, Master HPF, 3-Band Material Reflection Coloring (LoShelf/Peak/HiShelf),
     * Tunnel Standing-Wave Notch, and Fluid BPF Resonance via click-free Miniaudio {@code *_node_reinit} downcalls.
     */
    public void updateSpectralFilters(
            float masterHpfHz,
            float eqLowDb, float eqMidDb, float eqHighDb,
            float matLoShelfDb, float matMidDb,
            float matPeakFreqHz, float matPeakGainDb, float matHiShelfDb,
            float meanFreePathBlocks,
            boolean underwater, boolean underLava,
            boolean enableMaterialEq) {
        updateSpectralFilters(
                masterHpfHz, eqLowDb, eqMidDb, eqHighDb,
                matLoShelfDb, matMidDb, matPeakFreqHz, matPeakGainDb, matHiShelfDb,
                meanFreePathBlocks, underwater, underLava, enableMaterialEq,
                true, true);
    }

    /**
     * Updates Master 3-Band EQ, Master HPF/LFS, Master HFS LPF, 3-Band Material Reflection Coloring
     * (LoShelf/Peak/HiShelf), Tunnel Standing-Wave Notch, and Fluid BPF Resonance via click-free
     * Miniaudio {@code *_node_reinit} downcalls.
     */
    public void updateSpectralFilters(
            float masterHpfHz,
            float eqLowDb, float eqMidDb, float eqHighDb,
            float matLoShelfDb, float matMidDb,
            float matPeakFreqHz, float matPeakGainDb, float matHiShelfDb,
            float meanFreePathBlocks,
            boolean underwater, boolean underLava,
            boolean enableMaterialEq,
            boolean lfsEnabled, boolean hfsEnabled) {
        if (closed.get()) return;

        float lfsFloorHz = lfsEnabled ? 15.0f : 65.0f;
        float safeHpf = clamp(Math.max(masterHpfHz, lfsFloorHz), lfsFloorHz, Math.min(1200.0f, sampleRate * 0.25f));
        float targetHfsHz = hfsEnabled
                ? Math.min(20000.0f, sampleRate * 0.45f)
                : Math.min(11500.0f, sampleRate * 0.40f);
        float safeLo = enableMaterialEq ? clamp(eqLowDb, -12.0f, 12.0f) : 0.0f;
        float safeMid = enableMaterialEq ? clamp(eqMidDb, -12.0f, 12.0f) : 0.0f;
        float safeHi = enableMaterialEq ? clamp(eqHighDb, -12.0f, 12.0f) : 0.0f;
        float safeMatLo = enableMaterialEq ? clamp(matLoShelfDb, -6.0f, 6.0f) : 0.0f;
        float safeMatFreq = clamp(matPeakFreqHz, 120.0f, Math.min(8000.0f, sampleRate * 0.40f));
        float safeMatGain = enableMaterialEq ? clamp(matPeakGainDb + matMidDb * 0.45f, -8.0f, 8.0f) : 0.0f;
        float safeMatHi = enableMaterialEq ? clamp(matHiShelfDb, -10.0f, 6.0f) : 0.0f;

        // Standing-wave room notch targeting 2nd/3rd harmonic tunnel mode (140..1200 Hz) for tight caves (< 5m)
        float notchFreq = (meanFreePathBlocks > 0.5f && meanFreePathBlocks < 5.0f)
                ? clamp(514.5f / meanFreePathBlocks, 140.0f, 1200.0f)
                : 620.0f;
        double notchQ = (meanFreePathBlocks < 5.0f && enableMaterialEq) ? 3.5 : 16.0;

        float fluidFreq = underLava ? 210.0f : 420.0f;
        float fluidGain = underLava ? 0.34f : (underwater ? 0.26f : 0.0f);

        try (Arena tmp = TbbArena.ofConfined()) {
            if (Math.abs(safeHpf - appliedMasterHpfHz) / Math.max(20.0f, appliedMasterHpfHz) > 0.05f) {
                MemorySegment c = Miniaudio.ma_hpf_config_init(tmp, Miniaudio.ma_format_f32(), eqChannels, sampleRate, safeHpf, 2);
                if (Miniaudio.ma_hpf_node_reinit(c, masterHpfNode) == Miniaudio.MA_SUCCESS()) {
                    appliedMasterHpfHz = safeHpf;
                }
            }
            if (lfsEnabled != appliedLfsEnabled) {
                if (lfeCrossoverLpf != null) {
                    Miniaudio.ma_node_set_output_bus_volume(lfeCrossoverLpf, 0, lfsEnabled ? 0.25f : 0.0f);
                }
                appliedLfsEnabled = lfsEnabled;
            }
            if (Math.abs(targetHfsHz - appliedHfsCutoffHz) / Math.max(1000.0f, appliedHfsCutoffHz) > 0.05f) {
                MemorySegment c = Miniaudio.ma_lpf_config_init(tmp, Miniaudio.ma_format_f32(), eqChannels, sampleRate, targetHfsHz, 2);
                if (Miniaudio.ma_lpf_node_reinit(c, masterHfsLpfNode) == Miniaudio.MA_SUCCESS()) {
                    appliedHfsCutoffHz = targetHfsHz;
                }
            }
            if (Math.abs(safeLo - appliedEqLowDb) > 0.25f) {
                MemorySegment c = Miniaudio.ma_loshelf2_config_init(tmp, Miniaudio.ma_format_f32(), eqChannels, sampleRate, safeLo, 0.75, 180.0);
                if (Miniaudio.ma_loshelf_node_reinit(c, masterLowShelfNode) == Miniaudio.MA_SUCCESS()) {
                    appliedEqLowDb = safeLo;
                }
            }
            if (Math.abs(safeMid - appliedEqMidDb) > 0.25f) {
                MemorySegment c = Miniaudio.ma_peak2_config_init(tmp, Miniaudio.ma_format_f32(), eqChannels, sampleRate, safeMid, 1.0, 1000.0);
                if (Miniaudio.ma_peak_node_reinit(c, masterPeakNode) == Miniaudio.MA_SUCCESS()) {
                    appliedEqMidDb = safeMid;
                }
            }
            if (Math.abs(safeHi - appliedEqHighDb) > 0.25f) {
                MemorySegment c = Miniaudio.ma_hishelf2_config_init(tmp, Miniaudio.ma_format_f32(), eqChannels, sampleRate, safeHi, 0.75, 5500.0);
                if (Miniaudio.ma_hishelf_node_reinit(c, masterHighShelfNode) == Miniaudio.MA_SUCCESS()) {
                    appliedEqHighDb = safeHi;
                }
            }
            if (Math.abs(safeMatLo - appliedMatLoShelfDb) > 0.25f) {
                MemorySegment c = Miniaudio.ma_loshelf2_config_init(tmp, Miniaudio.ma_format_f32(), channels, sampleRate, safeMatLo, 0.75, 240.0);
                if (Miniaudio.ma_loshelf_node_reinit(c, reverbColorLoShelfNode) == Miniaudio.MA_SUCCESS()) {
                    appliedMatLoShelfDb = safeMatLo;
                }
            }
            if (Math.abs(safeMatFreq - appliedMatPeakFreqHz) > 35.0f || Math.abs(safeMatGain - appliedMatPeakGainDb) > 0.25f) {
                MemorySegment c = Miniaudio.ma_peak2_config_init(tmp, Miniaudio.ma_format_f32(), channels, sampleRate, safeMatGain, 1.25, safeMatFreq);
                Miniaudio.ma_peak_node_reinit(c, earlyColorPeakNode);
                if (Miniaudio.ma_peak_node_reinit(c, reverbColorPeakNode) == Miniaudio.MA_SUCCESS()) {
                    appliedMatPeakFreqHz = safeMatFreq;
                    appliedMatPeakGainDb = safeMatGain;
                }
            }
            if (Math.abs(safeMatHi - appliedMatHiShelfDb) > 0.25f) {
                MemorySegment c = Miniaudio.ma_hishelf2_config_init(tmp, Miniaudio.ma_format_f32(), channels, sampleRate, safeMatHi, 0.75, 4200.0);
                if (Miniaudio.ma_hishelf_node_reinit(c, reverbColorHiShelfNode) == Miniaudio.MA_SUCCESS()) {
                    appliedMatHiShelfDb = safeMatHi;
                }
            }
            if (Math.abs(notchFreq - appliedNotchFreqHz) > 25.0f || Math.abs(notchQ - appliedNotchQ) > 1.0) {
                MemorySegment c = Miniaudio.ma_notch2_config_init(tmp, Miniaudio.ma_format_f32(), channels, sampleRate, notchQ, notchFreq);
                if (Miniaudio.ma_notch_node_reinit(c, reverbNotchNode) == Miniaudio.MA_SUCCESS()) {
                    appliedNotchFreqHz = notchFreq;
                    appliedNotchQ = notchQ;
                }
            }
            if (Math.abs(fluidFreq - appliedFluidBpfFreqHz) > 15.0f) {
                MemorySegment c = Miniaudio.ma_bpf_config_init(tmp, Miniaudio.ma_format_f32(), channels, sampleRate, fluidFreq, 2);
                if (Miniaudio.ma_bpf_node_reinit(c, fluidResonanceBpfNode) == Miniaudio.MA_SUCCESS()) {
                    appliedFluidBpfFreqHz = fluidFreq;
                }
            }
            if (Math.abs(fluidGain - appliedFluidGain) > 0.01f) {
                Miniaudio.ma_node_set_output_bus_volume(fluidResonanceBpfNode, 0, fluidGain);
                appliedFluidGain = fluidGain;
            }
        }
    }

    public void applyImmediately(float delayMs, float decay, float roomSize, float damping, float width) {
        if (closed.get()) return;
        curEarlyDelayMs = clamp(delayMs, 14.0f, 420.0f);
        curEarlyDecay = clamp(decay, 0.02f, 0.45f);
        curRoomSize = clamp(roomSize, 0.05f, 0.96f);
        curDamping = clamp(damping, 0.02f, 0.96f);
        curWidth = clamp(width, 0.10f, 1.0f);

        // Piecewise linear crossfade across 5 early reflection & canyon echo taps: [16, 38, 75, 180, 420] ms
        float[] weights = new float[TAP_COUNT];
        if (curEarlyDelayMs <= TAP_DELAYS_MS[0]) {
            weights[0] = 1.0f;
        } else if (curEarlyDelayMs >= TAP_DELAYS_MS[TAP_COUNT - 1]) {
            weights[TAP_COUNT - 1] = 1.0f;
        } else {
            for (int i = 0; i < TAP_COUNT - 1; i++) {
                if (curEarlyDelayMs >= TAP_DELAYS_MS[i] && curEarlyDelayMs <= TAP_DELAYS_MS[i + 1]) {
                    float t = (curEarlyDelayMs - TAP_DELAYS_MS[i]) / (TAP_DELAYS_MS[i + 1] - TAP_DELAYS_MS[i]);
                    weights[i] = 1.0f - t;
                    weights[i + 1] = t;
                    break;
                }
            }
        }
        for (int i = 0; i < TAP_COUNT; i++) {
            Miniaudio.ma_node_set_output_bus_volume(earlyInputSplitter, i, weights[i]);
            Miniaudio.ma_delay_node_set_decay(delayNodes[i], curEarlyDecay);
        }

        // Mirror verblib_update() onto aligned struct fields & comb[0..7] filters
        float mappedRoom = Miniaudio.verblib_offsetroom() + curRoomSize * Miniaudio.verblib_scaleroom();
        float mappedDamp = curDamping * Miniaudio.verblib_scaledamp();
        float mappedDamp2 = 1.0f - mappedDamp;
        float wet = 1.0f;
        float wet1 = wet * (curWidth * 0.5f + 0.5f);
        float wet2 = wet * ((1.0f - curWidth) * 0.5f);

        for (MemorySegment revNode : reverbNodes) {
            MemorySegment v = ma_reverb_node.reverb(revNode);
            verblib.roomsize(v, mappedRoom);
            verblib.roomsize1(v, mappedRoom);
            verblib.damp(v, mappedDamp);
            verblib.damp1(v, mappedDamp);
            verblib.dry(v, 0.0f);
            verblib.wet(v, wet);
            verblib.wet1(v, wet1);
            verblib.wet2(v, wet2);
            verblib.width(v, curWidth);

            boolean stereoReverb = verblib.channels(v) >= 2;
            for (int c = 0; c < 8; c++) {
                MemorySegment combL = verblib.combL(v, c);
                verblib_comb.feedback(combL, mappedRoom);
                verblib_comb.damp1(combL, mappedDamp);
                verblib_comb.damp2(combL, mappedDamp2);
                if (stereoReverb) {
                    MemorySegment combR = verblib.combR(v, c);
                    verblib_comb.feedback(combR, mappedRoom);
                    verblib_comb.damp1(combR, mappedDamp);
                    verblib_comb.damp2(combR, mappedDamp2);
                }
            }
        }
    }

    public int getReverbNodeCount() {
        return reverbNodes.size();
    }

    public int getDelayTapCount() {
        return TAP_COUNT;
    }

    public int getChannels() {
        return channels;
    }

    public float getAppliedMasterHpfHz() {
        return appliedMasterHpfHz;
    }

    public float getAppliedEqLowDb() {
        return appliedEqLowDb;
    }

    public float getAppliedEqHighDb() {
        return appliedEqHighDb;
    }

    public float getAppliedFluidBpfFreqHz() {
        return appliedFluidBpfFreqHz;
    }

    public float getAppliedFluidGain() {
        return appliedFluidGain;
    }

    public float getAppliedHfsCutoffHz() {
        return appliedHfsCutoffHz;
    }

    public boolean isLfsActive() {
        return appliedLfsEnabled;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            if (earlyInputSplitter != null) Miniaudio.ma_node_detach_all_output_buses(earlyInputSplitter);
            for (MemorySegment d : delayNodes) {
                if (d != null) Miniaudio.ma_node_detach_all_output_buses(d);
            }
            if (earlyColorPeakNode != null) Miniaudio.ma_node_detach_all_output_buses(earlyColorPeakNode);
            if (earlyHpfNode != null) Miniaudio.ma_node_detach_all_output_buses(earlyHpfNode);
            if (fluidResonanceBpfNode != null) Miniaudio.ma_node_detach_all_output_buses(fluidResonanceBpfNode);
            if (reverbHpfNode != null) Miniaudio.ma_node_detach_all_output_buses(reverbHpfNode);
            if (reverbNotchNode != null) Miniaudio.ma_node_detach_all_output_buses(reverbNotchNode);
            if (reverbColorLoShelfNode != null) Miniaudio.ma_node_detach_all_output_buses(reverbColorLoShelfNode);
            if (reverbColorPeakNode != null) Miniaudio.ma_node_detach_all_output_buses(reverbColorPeakNode);
            if (reverbColorHiShelfNode != null) Miniaudio.ma_node_detach_all_output_buses(reverbColorHiShelfNode);
            if (masterHpfNode != null) Miniaudio.ma_node_detach_all_output_buses(masterHpfNode);
            if (masterLowShelfNode != null) Miniaudio.ma_node_detach_all_output_buses(masterLowShelfNode);
            if (masterPeakNode != null) Miniaudio.ma_node_detach_all_output_buses(masterPeakNode);
            if (masterHighShelfNode != null) Miniaudio.ma_node_detach_all_output_buses(masterHighShelfNode);
            if (masterHfsLpfNode != null) Miniaudio.ma_node_detach_all_output_buses(masterHfsLpfNode);
            if (lfeCrossoverLpf != null) Miniaudio.ma_node_detach_all_output_buses(lfeCrossoverLpf);
            for (MemorySegment n : helperSeparators) Miniaudio.ma_node_detach_all_output_buses(n);
            for (MemorySegment n : helperCombiners) Miniaudio.ma_node_detach_all_output_buses(n);
            for (MemorySegment n : reverbNodes) Miniaudio.ma_node_detach_all_output_buses(n);

            if (earlyInputSplitter != null) Miniaudio.ma_splitter_node_uninit(earlyInputSplitter, MemorySegment.NULL);
            for (MemorySegment d : delayNodes) {
                if (d != null) Miniaudio.ma_delay_node_uninit(d, MemorySegment.NULL);
            }
            if (earlyColorPeakNode != null) Miniaudio.ma_peak_node_uninit(earlyColorPeakNode, MemorySegment.NULL);
            if (earlyHpfNode != null) Miniaudio.ma_hpf_node_uninit(earlyHpfNode, MemorySegment.NULL);
            if (fluidResonanceBpfNode != null) Miniaudio.ma_bpf_node_uninit(fluidResonanceBpfNode, MemorySegment.NULL);
            if (reverbHpfNode != null) Miniaudio.ma_hpf_node_uninit(reverbHpfNode, MemorySegment.NULL);
            if (reverbNotchNode != null) Miniaudio.ma_notch_node_uninit(reverbNotchNode, MemorySegment.NULL);
            if (reverbColorLoShelfNode != null) Miniaudio.ma_loshelf_node_uninit(reverbColorLoShelfNode, MemorySegment.NULL);
            if (reverbColorPeakNode != null) Miniaudio.ma_peak_node_uninit(reverbColorPeakNode, MemorySegment.NULL);
            if (reverbColorHiShelfNode != null) Miniaudio.ma_hishelf_node_uninit(reverbColorHiShelfNode, MemorySegment.NULL);
            if (masterHpfNode != null) Miniaudio.ma_hpf_node_uninit(masterHpfNode, MemorySegment.NULL);
            if (masterLowShelfNode != null) Miniaudio.ma_loshelf_node_uninit(masterLowShelfNode, MemorySegment.NULL);
            if (masterPeakNode != null) Miniaudio.ma_peak_node_uninit(masterPeakNode, MemorySegment.NULL);
            if (masterHighShelfNode != null) Miniaudio.ma_hishelf_node_uninit(masterHighShelfNode, MemorySegment.NULL);
            if (masterHfsLpfNode != null) Miniaudio.ma_lpf_node_uninit(masterHfsLpfNode, MemorySegment.NULL);
            if (lfeCrossoverLpf != null) Miniaudio.ma_lpf_node_uninit(lfeCrossoverLpf, MemorySegment.NULL);
            for (MemorySegment n : reverbNodes) Miniaudio.ma_reverb_node_uninit(n, MemorySegment.NULL);
            for (MemorySegment n : helperCombiners) Miniaudio.ma_channel_combiner_node_uninit(n, MemorySegment.NULL);
            for (MemorySegment n : helperSeparators) Miniaudio.ma_channel_separator_node_uninit(n, MemorySegment.NULL);
        } catch (Throwable t) {
            LOGGER.debug("[MiniaudioAcousticBusRack] Cleanup warning: {}", t.getMessage());
        } finally {
            try {
                arena.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
