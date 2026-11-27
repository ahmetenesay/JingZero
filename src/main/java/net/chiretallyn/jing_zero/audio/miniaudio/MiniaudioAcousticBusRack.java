package net.chiretallyn.jing_zero.audio.miniaudio;

import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.config.ma_delay_config;
import net.chiretallyn.miniaudio.config.ma_delay_node_config;
import net.chiretallyn.miniaudio.config.ma_splitter_node_config;
import net.chiretallyn.miniaudio.dsp.ma_channel_combiner_node;
import net.chiretallyn.miniaudio.dsp.ma_channel_separator_node;
import net.chiretallyn.miniaudio.dsp.ma_delay_node;
import net.chiretallyn.miniaudio.dsp.ma_lpf_node;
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
 * Bare-metal Miniaudio multichannel DSP graph rack providing:
 * <ul>
 *   <li><b>3-Tap Multichannel Early Reflections Bank:</b> 16 ms / 38 ms / 75 ms parallel native
 *       {@code ma_delay_node}s operating across the full channel layout (2.0 / 4.0 / 5.1 Z906 / 7.1).</li>
 *   <li><b>Discrete Multichannel {@code verblib} Reverb Matrix:</b> Uses {@code ma_channel_separator_node}
 *       + {@code ma_channel_combiner_node} when {@code channels >= 3} so front L/R, center, rear L/R,
 *       and side L/R preserve surround localization in the reverb tail while keeping LFE clean.</li>
 * </ul>
 */
public final class MiniaudioAcousticBusRack implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-AcousticBusRack");
    private static final float[] TAP_DELAYS_MS = {16.0f, 38.0f, 75.0f};

    private final Arena arena;
    private final int channels;
    private final int sampleRate;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    // Early reflections rack
    private MemorySegment earlyInputSplitter;
    private final MemorySegment[] delayNodes = new MemorySegment[3];

    // Reverb rack
    private MemorySegment reverbInputNode;
    private MemorySegment dryOutputTarget;
    private final List<MemorySegment> reverbNodes = new ArrayList<>(4);
    private final List<MemorySegment> helperSeparators = new ArrayList<>(6);
    private final List<MemorySegment> helperCombiners = new ArrayList<>(6);
    private MemorySegment lfeCrossoverLpf;
    // Current smoothed parameters
    private float curRoomSize = 0.35f;
    private float curDamping = 0.45f;
    private float curWidth = 0.80f;
    private float curEarlyDelayMs = 24.0f;
    private float curEarlyDecay = 0.18f;

    public MiniaudioAcousticBusRack(MemorySegment nodeGraph, MemorySegment endpoint, int channels, int sampleRate) {
        this.channels = Math.max(1, channels);
        this.sampleRate = Math.max(8000, sampleRate);
        this.arena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();

        try {
            // 0. Build THX-style 80 Hz 4th-order LFE crossover guard for 5.1 (Z906) / 7.1 systems
            // Prevents Miniaudio's spatializer from sending full-band mid/high frequencies to subwoofer ch 3
            if (this.channels >= 6) {
                MemorySegment masterSep = arena.allocate(ma_channel_separator_node.layout());
                checkRc(Miniaudio.ma_channel_separator_node_init(
                                nodeGraph, Miniaudio.ma_channel_separator_node_config_init(arena, this.channels), MemorySegment.NULL, masterSep),
                        "masterSepInit");
                helperSeparators.add(masterSep);

                MemorySegment masterComb = arena.allocate(ma_channel_combiner_node.layout());
                checkRc(Miniaudio.ma_channel_combiner_node_init(
                                nodeGraph, Miniaudio.ma_channel_combiner_node_config_init(arena, this.channels), MemorySegment.NULL, masterComb),
                        "masterCombInit");
                helperCombiners.add(masterComb);

                MemorySegment lfeCfg = Miniaudio.ma_lpf_node_config_init(arena, 1, this.sampleRate, 80.0, 4);
                MemorySegment lfeLpf = arena.allocate(ma_lpf_node.layout());
                checkRc(Miniaudio.ma_lpf_node_init(nodeGraph, lfeCfg, MemorySegment.NULL, lfeLpf), "lfeLpfInit");
                this.lfeCrossoverLpf = lfeLpf;

                for (int c = 0; c < this.channels; c++) {
                    if (c == 3) {
                        checkRc(Miniaudio.ma_node_attach_output_bus(masterSep, 3, lfeLpf, 0), "masterSep->lfeLpf");
                        checkRc(Miniaudio.ma_node_attach_output_bus(lfeLpf, 0, masterComb, 3), "lfeLpf->masterComb");
                        Miniaudio.ma_node_set_output_bus_volume(lfeLpf, 0, 0.25f);
                    } else {
                        checkRc(Miniaudio.ma_node_attach_output_bus(masterSep, c, masterComb, c), "masterSep->comb" + c);
                    }
                }
                checkRc(Miniaudio.ma_node_attach_output_bus(masterComb, 0, endpoint, 0), "masterComb->endpoint");
                this.dryOutputTarget = masterSep;
            } else {
                this.dryOutputTarget = endpoint;
            }

            // 1. Build 3-tap Early Reflections delay bank at full output channel count
            MemorySegment splitCfg = Miniaudio.ma_splitter_node_config_init(arena, this.channels);
            ma_splitter_node_config.outputBusCount(splitCfg, 3);
            MemorySegment earlySplit = arena.allocate(ma_splitter_node.layout());
            checkRc(Miniaudio.ma_splitter_node_init(nodeGraph, splitCfg, MemorySegment.NULL, earlySplit),
                    "ma_splitter_node_init(earlyInputSplitter)");
            this.earlyInputSplitter = earlySplit;

            for (int i = 0; i < 3; i++) {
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
                checkRc(Miniaudio.ma_node_attach_output_bus(dNode, 0, dryOutputTarget, 0),
                        "attach delay" + i + " -> dryTarget");
            }

            // 2. Build discrete multichannel verblib matrix
            if (this.channels <= 2) {
                MemorySegment rNode = initReverbNode(nodeGraph, this.channels, this.sampleRate);
                reverbNodes.add(rNode);
                checkRc(Miniaudio.ma_node_attach_output_bus(rNode, 0, endpoint, 0),
                        "attach reverb(" + this.channels + "ch) -> endpoint");
                this.reverbInputNode = rNode;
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
                    // Quad: (FL, FR) and (BL, BR)
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 0, 1);
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 2, 3);
                } else if (this.channels == 5) {
                    // 5.0 Surround without LFE: (FL, FR), FC, (BL, BR)
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 0, 1);
                    wireMonoReverbChannel(nodeGraph, sepIn, combOut, 2);
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 3, 4);
                } else {
                    // 5.1 / 7.1 Surround SMPTE order: 0=FL, 1=FR, 2=FC, 3=LFE, 4=BL, 5=BR, 6=SL, 7=SR
                    wireStereoReverbPair(nodeGraph, sepIn, combOut, 0, 1);
                    wireMonoReverbChannel(nodeGraph, sepIn, combOut, 2);
                    // Bypass & mute LFE subwoofer channel so reverb tails stay clean on 5.1 Z906 systems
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
                this.reverbInputNode = sepIn;
            }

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

    /**
     * Smoothly updates Early Reflections tap crossfade + decay and multichannel {@code verblib} room/damping/width.
     */
    public void updateSmooth(float targetDelayMs, float targetDecay, float targetRoomSize, float targetDamping, float targetWidth, float alpha) {
        if (closed.get()) return;
        float k = Math.max(0.02f, Math.min(1.0f, alpha));
        curEarlyDelayMs += (clamp(targetDelayMs, 14.0f, 75.0f) - curEarlyDelayMs) * k;
        curEarlyDecay += (clamp(targetDecay, 0.02f, 0.45f) - curEarlyDecay) * k;
        curRoomSize += (clamp(targetRoomSize, 0.05f, 0.96f) - curRoomSize) * k;
        curDamping += (clamp(targetDamping, 0.02f, 0.96f) - curDamping) * k;
        curWidth += (clamp(targetWidth, 0.10f, 1.0f) - curWidth) * k;
        applyImmediately(curEarlyDelayMs, curEarlyDecay, curRoomSize, curDamping, curWidth);
    }

    public void applyImmediately(float delayMs, float decay, float roomSize, float damping, float width) {
        if (closed.get()) return;
        curEarlyDelayMs = clamp(delayMs, 14.0f, 75.0f);
        curEarlyDecay = clamp(decay, 0.02f, 0.45f);
        curRoomSize = clamp(roomSize, 0.05f, 0.96f);
        curDamping = clamp(damping, 0.02f, 0.96f);
        curWidth = clamp(width, 0.10f, 1.0f);

        // Crossfade between [16ms, 38ms, 75ms] early delay taps
        float w0 = 0f, w1 = 0f, w2 = 0f;
        if (curEarlyDelayMs <= TAP_DELAYS_MS[0]) {
            w0 = 1.0f;
        } else if (curEarlyDelayMs <= TAP_DELAYS_MS[1]) {
            float t = (curEarlyDelayMs - TAP_DELAYS_MS[0]) / (TAP_DELAYS_MS[1] - TAP_DELAYS_MS[0]);
            w0 = 1.0f - t;
            w1 = t;
        } else if (curEarlyDelayMs <= TAP_DELAYS_MS[2]) {
            float t = (curEarlyDelayMs - TAP_DELAYS_MS[1]) / (TAP_DELAYS_MS[2] - TAP_DELAYS_MS[1]);
            w1 = 1.0f - t;
            w2 = t;
        } else {
            w2 = 1.0f;
        }
        Miniaudio.ma_node_set_output_bus_volume(earlyInputSplitter, 0, w0);
        Miniaudio.ma_node_set_output_bus_volume(earlyInputSplitter, 1, w1);
        Miniaudio.ma_node_set_output_bus_volume(earlyInputSplitter, 2, w2);
        for (int i = 0; i < 3; i++) {
            Miniaudio.ma_delay_node_set_decay(delayNodes[i], curEarlyDecay);
        }

        // miniaudio.dll embeds verblib internally without exporting verblib_set_* C symbols;
        // mirror verblib_update() directly onto the aligned struct fields and comb[0..7] filters.
        float mappedRoom = Miniaudio.verblib_offsetroom() + curRoomSize * Miniaudio.verblib_scaleroom();
        float mappedDamp = curDamping * Miniaudio.verblib_scaledamp();
        float mappedDamp2 = 1.0f - mappedDamp;
        float wet = 1.0f; // verblib_set_wet(1/3) * verblib_scalewet(3.0) == 1.0 unity wet gain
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

    public MemorySegment getDryOutputTarget() {
        return dryOutputTarget;
    }

    public int getReverbNodeCount() {
        return reverbNodes.size();
    }

    public int getChannels() {
        return channels;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            if (earlyInputSplitter != null) Miniaudio.ma_node_detach_all_output_buses(earlyInputSplitter);
            for (MemorySegment d : delayNodes) {
                if (d != null) Miniaudio.ma_node_detach_all_output_buses(d);
            }
            if (lfeCrossoverLpf != null) Miniaudio.ma_node_detach_all_output_buses(lfeCrossoverLpf);
            for (MemorySegment n : helperSeparators) Miniaudio.ma_node_detach_all_output_buses(n);
            for (MemorySegment n : helperCombiners) Miniaudio.ma_node_detach_all_output_buses(n);
            for (MemorySegment n : reverbNodes) Miniaudio.ma_node_detach_all_output_buses(n);

            if (earlyInputSplitter != null) Miniaudio.ma_splitter_node_uninit(earlyInputSplitter, MemorySegment.NULL);
            for (MemorySegment d : delayNodes) {
                if (d != null) Miniaudio.ma_delay_node_uninit(d, MemorySegment.NULL);
            }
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
