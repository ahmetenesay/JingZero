package net.chiretallyn.jing_zero.video;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Lightweight zero-dependency ISO-BMFF (MP4) demuxer for H.265/HEVC video tracks.
 * Extracts Annex-B parameter sets (VPS/SPS/PPS), ordered video samples, and parsed H.265 SPS/PPS metadata
 * for Vulkan Video ({@code VK_KHR_video_decode_h265}).
 */
public final class Mp4H265AacDemuxer {

    public final byte[] mp4Bytes;
    public final byte[] vpsNalu;
    public final byte[] spsNalu;
    public final byte[] ppsNalu;
    public final H265SpsInfo spsInfo;
    public final H265PpsInfo ppsInfo;
    public final int nalLengthSize;
    public final List<VideoSample> videoSamples;
    public final double durationSec;
    private Mp4H265AacDemuxer(
            byte[] mp4Bytes,
            byte[] vpsNalu,
            byte[] spsNalu,
            byte[] ppsNalu,
            H265SpsInfo spsInfo,
            H265PpsInfo ppsInfo,
            int nalLengthSize,
            List<VideoSample> videoSamples,
            double durationSec) {
        this.mp4Bytes = mp4Bytes;
        this.vpsNalu = vpsNalu;
        this.spsNalu = spsNalu;
        this.ppsNalu = ppsNalu;
        this.spsInfo = spsInfo;
        this.ppsInfo = ppsInfo;
        this.nalLengthSize = nalLengthSize;
        this.videoSamples = videoSamples;
        this.durationSec = durationSec;
    }

    public static Mp4H265AacDemuxer load(InputStream is) throws IOException {
        byte[] data = is.readAllBytes();
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);

        int moovStart = -1, moovEnd = -1;
        int pos = 0;
        while (pos + 8 <= data.length) {
            long size = Integer.toUnsignedLong(buf.getInt(pos));
            String type = boxType(data, pos + 4);
            int hdr = 8;
            if (size == 1 && pos + 16 <= data.length) {
                size = buf.getLong(pos + 8);
                hdr = 16;
            } else if (size == 0) {
                size = data.length - pos;
            }
            if (size < hdr || pos + size > data.length) break;
            if ("moov".equals(type)) {
                moovStart = pos + hdr;
                moovEnd = (int) (pos + size);
                break;
            }
            pos += (int) size;
        }
        if (moovStart < 0) {
            throw new IOException("MP4 moov atom not found");
        }

        byte[] vps = null, sps = null, pps = null;
        int nalLenSize = 4;
        List<VideoSample> samples = new ArrayList<>();
        double durationSec = 0.0;

        int tPos = moovStart;
        while (tPos + 8 <= moovEnd) {
            long size = Integer.toUnsignedLong(buf.getInt(tPos));
            String type = boxType(data, tPos + 4);
            if (size < 8 || tPos + size > moovEnd) break;
            if ("trak".equals(type)) {
                TrackParseResult tr = parseTrack(data, buf, tPos + 8, (int) (tPos + size));
                if (tr != null && tr.isHevcVideo) {
                    vps = tr.vps;
                    sps = tr.sps;
                    pps = tr.pps;
                    nalLenSize = tr.nalLenSize;
                    samples = tr.samples;
                    durationSec = tr.durationSec;
                    break;
                }
            }
            tPos += (int) size;
        }

        if (sps == null || pps == null || samples.isEmpty()) {
            throw new IOException("HEVC video track not found in MP4");
        }

        H265SpsInfo spsInfo = parseH265Sps(stripEmulationPrevention(sps));
        if (vps != null && vps.length > 2) {
            parseH265Vps(stripEmulationPrevention(vps), spsInfo);
        }
        H265PpsInfo ppsInfo = parseH265Pps(stripEmulationPrevention(pps));
        return new Mp4H265AacDemuxer(data, vps, sps, pps, spsInfo, ppsInfo, nalLenSize, samples, durationSec);
    }

    private static TrackParseResult parseTrack(byte[] data, ByteBuffer buf, int start, int end) {
        int timescale = 15360;
        int[] stsz = null;
        long[] stco = null;
        int[] stscFirstChunk = null, stscSamplesPerChunk = null;
        int[] sttsCount = null, sttsDelta = null;
        Set<Integer> keyframes = new HashSet<>();
        byte[] vps = null, sps = null, pps = null;
        int nalLenSize = 4;
        boolean isHevc = false;

        List<int[]> stack = new ArrayList<>();
        stack.add(new int[]{start, end});
        while (!stack.isEmpty()) {
            int[] range = stack.remove(stack.size() - 1);
            int p = range[0], e = range[1];
            while (p + 8 <= e) {
                long sz = Integer.toUnsignedLong(buf.getInt(p));
                String t = boxType(data, p + 4);
                if (sz < 8 || p + sz > e) break;
                int body = p + 8;
                int boxEnd = (int) (p + sz);
                switch (t) {
                    case "mdia", "minf", "stbl" -> stack.add(new int[]{body, boxEnd});
                    case "mdhd" -> {
                        int ver = data[body] & 0xFF;
                        timescale = (ver == 1) ? buf.getInt(body + 20) : buf.getInt(body + 12);
                        if (timescale <= 0) timescale = 15360;
                    }
                    case "stsd" -> {
                        int entryCount = buf.getInt(body + 4);
                        int ep = body + 8;
                        for (int i = 0; i < entryCount && ep + 8 <= boxEnd; i++) {
                            long eSz = Integer.toUnsignedLong(buf.getInt(ep));
                            String eType = boxType(data, ep + 4);
                            if (eSz < 8 || ep + eSz > boxEnd) break;
                            if ("hvc1".equals(eType) || "hev1".equals(eType)) {
                                isHevc = true;
                                int sub = ep + 8 + 78; // VisualSampleEntry header = 78 bytes
                                while (sub + 8 <= ep + eSz) {
                                    long subSz = Integer.toUnsignedLong(buf.getInt(sub));
                                    String subType = boxType(data, sub + 4);
                                    if (subSz < 8 || sub + subSz > ep + eSz) break;
                                    if ("hvcC".equals(subType)) {
                                        int hPos = sub + 8;
                                        nalLenSize = (data[hPos + 21] & 0x03) + 1;
                                        int numArrays = data[hPos + 22] & 0xFF;
                                        int ap = hPos + 23;
                                        for (int a = 0; a < numArrays && ap + 3 <= sub + subSz; a++) {
                                            int naluType = data[ap] & 0x3F;
                                            int numNalus = ((data[ap + 1] & 0xFF) << 8) | (data[ap + 2] & 0xFF);
                                            ap += 3;
                                            for (int n = 0; n < numNalus && ap + 2 <= sub + subSz; n++) {
                                                int len = ((data[ap] & 0xFF) << 8) | (data[ap + 1] & 0xFF);
                                                ap += 2;
                                                if (ap + len <= sub + subSz) {
                                                    byte[] raw = Arrays.copyOfRange(data, ap, ap + len);
                                                    if (naluType == 32) vps = raw;
                                                    else if (naluType == 33) sps = raw;
                                                    else if (naluType == 34) pps = raw;
                                                }
                                                ap += len;
                                            }
                                        }
                                    }
                                    sub += (int) subSz;
                                }
                            }
                            ep += (int) eSz;
                        }
                    }
                    case "stsz" -> {
                        int defSize = buf.getInt(body + 4);
                        int count = buf.getInt(body + 8);
                        stsz = new int[count];
                        if (defSize != 0) {
                            Arrays.fill(stsz, defSize);
                        } else {
                            for (int i = 0; i < count; i++) stsz[i] = buf.getInt(body + 12 + i * 4);
                        }
                    }
                    case "stco" -> {
                        int count = buf.getInt(body + 4);
                        stco = new long[count];
                        for (int i = 0; i < count; i++) stco[i] = Integer.toUnsignedLong(buf.getInt(body + 8 + i * 4));
                    }
                    case "co64" -> {
                        int count = buf.getInt(body + 4);
                        stco = new long[count];
                        for (int i = 0; i < count; i++) stco[i] = buf.getLong(body + 8 + i * 8);
                    }
                    case "stsc" -> {
                        int count = buf.getInt(body + 4);
                        stscFirstChunk = new int[count];
                        stscSamplesPerChunk = new int[count];
                        for (int i = 0; i < count; i++) {
                            stscFirstChunk[i] = buf.getInt(body + 8 + i * 12);
                            stscSamplesPerChunk[i] = buf.getInt(body + 12 + i * 12);
                        }
                    }
                    case "stts" -> {
                        int count = buf.getInt(body + 4);
                        sttsCount = new int[count];
                        sttsDelta = new int[count];
                        for (int i = 0; i < count; i++) {
                            sttsCount[i] = buf.getInt(body + 8 + i * 8);
                            sttsDelta[i] = buf.getInt(body + 12 + i * 8);
                        }
                    }
                    case "stss" -> {
                        int count = buf.getInt(body + 4);
                        for (int i = 0; i < count; i++) {
                            keyframes.add(buf.getInt(body + 8 + i * 4) - 1);
                        }
                    }
                }
                p = boxEnd;
            }
        }

        if (!isHevc || stsz == null || stco == null || stscFirstChunk == null) return null;

        TrackParseResult res = new TrackParseResult();
        res.isHevcVideo = true;
        res.vps = vps;
        res.sps = sps;
        res.pps = pps;
        res.nalLenSize = nalLenSize;

        List<VideoSample> out = new ArrayList<>(stsz.length);
        int sampleIdx = 0;
        long ptsTicks = 0;
        int sttsIdx = 0, sttsRem = (sttsCount != null && sttsCount.length > 0) ? sttsCount[0] : 0;

        for (int c = 0; c < stco.length && sampleIdx < stsz.length; c++) {
            int chunkNum = c + 1;
            int spc = stscSamplesPerChunk[0];
            for (int r = 0; r < stscFirstChunk.length; r++) {
                if (chunkNum >= stscFirstChunk[r]) spc = stscSamplesPerChunk[r];
                else break;
            }
            long fileOff = stco[c];
            for (int s = 0; s < spc && sampleIdx < stsz.length; s++) {
                int sSize = stsz[sampleIdx];
                double ptsSec = (double) ptsTicks / (double) timescale;
                boolean key = keyframes.isEmpty() ? (sampleIdx == 0) : keyframes.contains(sampleIdx);
                out.add(new VideoSample((int) fileOff, sSize, ptsSec, key));
                fileOff += sSize;
                if (sttsDelta != null && sttsIdx < sttsDelta.length) {
                    ptsTicks += sttsDelta[sttsIdx];
                    if (--sttsRem <= 0 && ++sttsIdx < sttsCount.length) {
                        sttsRem = sttsCount[sttsIdx];
                    }
                }
                sampleIdx++;
            }
        }
        res.samples = out;
        res.durationSec = (double) ptsTicks / (double) timescale;
        return res;
    }

    private static String boxType(byte[] data, int off) {
        return new String(data, off, 4, StandardCharsets.US_ASCII);
    }

    private static byte[] stripEmulationPrevention(byte[] nalu) {
        byte[] tmp = new byte[nalu.length];
        int w = 0;
        int zeros = 0;
        for (int i = 2; i < nalu.length; i++) { // skip 2-byte HEVC NAL header
            int b = nalu[i] & 0xFF;
            if (zeros == 2 && b == 0x03) {
                zeros = 0;
                continue;
            }
            tmp[w++] = (byte) b;
            zeros = (b == 0) ? (zeros + 1) : 0;
        }
        return Arrays.copyOf(tmp, w);
    }

    private static void parseH265Vps(byte[] rbsp, H265SpsInfo info) {
        BitReader br = new BitReader(rbsp);
        br.readBits(4); // vps_video_parameter_set_id
        br.readBits(2); // base_layer flags
        br.readBits(6); // vps_max_layers_minus1
        int maxSub = br.readBits(3); // vps_max_sub_layers_minus1
        info.vpsTemporalIdNestingFlag = br.readBit() == 1;
        br.readBits(16); // vps_reserved_0xffff_16bits
        skipProfileTierLevel(br, maxSub, null);
        info.vpsSubLayerOrderingInfoPresentFlag = br.readBit() == 1;
    }

    private static H265SpsInfo parseH265Sps(byte[] rbsp) {
        BitReader br = new BitReader(rbsp);
        H265SpsInfo info = new H265SpsInfo();
        info.vpsId = br.readBits(4);
        info.maxSubLayersMinus1 = br.readBits(3);
        info.spsTemporalIdNestingFlag = br.readBit() == 1;
        skipProfileTierLevel(br, info.maxSubLayersMinus1, info);
        info.spsId = br.readUE();
        info.chromaFormatIdc = br.readUE();
        if (info.chromaFormatIdc == 3) {
            info.separateColourPlaneFlag = br.readBit() == 1;
        }
        info.picWidthInLumaSamples = br.readUE();
        info.picHeightInLumaSamples = br.readUE();
        info.conformanceWindowFlag = br.readBit() == 1;
        if (info.conformanceWindowFlag) {
            info.confWinLeftOffset = br.readUE();
            info.confWinRightOffset = br.readUE();
            info.confWinTopOffset = br.readUE();
            info.confWinBottomOffset = br.readUE();
        }
        info.bitDepthLumaMinus8 = br.readUE();
        info.bitDepthChromaMinus8 = br.readUE();
        info.log2MaxPicOrderCntLsbMinus4 = br.readUE();
        info.spsSubLayerOrderingInfoPresentFlag = br.readBit() == 1;
        int start = info.spsSubLayerOrderingInfoPresentFlag ? 0 : info.maxSubLayersMinus1;
        for (int i = start; i <= info.maxSubLayersMinus1; i++) {
            info.maxDecPicBufferingMinus1 = br.readUE();
            info.maxNumReorderPics = br.readUE();
            info.maxLatencyIncreasePlus1 = br.readUE();
        }
        info.log2MinLumaCodingBlockSizeMinus3 = br.readUE();
        info.log2DiffMaxMinLumaCodingBlockSize = br.readUE();
        info.log2MinLumaTransformBlockSizeMinus2 = br.readUE();
        info.log2DiffMaxMinLumaTransformBlockSize = br.readUE();
        info.maxTransformHierarchyDepthInter = br.readUE();
        info.maxTransformHierarchyDepthIntra = br.readUE();
        info.scalingListEnabledFlag = br.readBit() == 1;
        if (info.scalingListEnabledFlag && br.readBit() == 1) {
            // sps_scaling_list_data_present_flag (rarely used in Main profile 8-bit)
            info.spsScalingListDataPresentFlag = true;
            return info;
        }
        info.ampEnabledFlag = br.readBit() == 1;
        info.sampleAdaptiveOffsetEnabledFlag = br.readBit() == 1;
        info.pcmEnabledFlag = br.readBit() == 1;
        if (info.pcmEnabledFlag) {
            br.readBits(4);
            br.readBits(4);
            br.readUE();
            br.readUE();
            info.pcmLoopFilterDisabledFlag = br.readBit() == 1;
        }
        int numShortTermRefPicSets = br.readUE();
        info.shortTermRefPicSets = new ArrayList<>(numShortTermRefPicSets);
        for (int i = 0; i < numShortTermRefPicSets; i++) {
            ShortTermRps rps = new ShortTermRps();
            if (i != 0) {
                rps.interRefPicSetPredictionFlag = br.readBit() == 1;
            }
            if (rps.interRefPicSetPredictionFlag) {
                if (i == numShortTermRefPicSets) {
                    rps.deltaIdxMinus1 = br.readUE();
                }
                rps.deltaRpsSign = br.readBit() == 1;
                rps.absDeltaRpsMinus1 = br.readUE();
                int refIdx = i - (rps.deltaIdxMinus1 + 1);
                ShortTermRps ref = (refIdx >= 0 && refIdx < info.shortTermRefPicSets.size())
                        ? info.shortTermRefPicSets.get(refIdx) : new ShortTermRps();
                int numDeltaPocs = ref.numNegativePics + ref.numPositivePics;
                for (int j = 0; j <= numDeltaPocs; j++) {
                    int used = br.readBit();
                    if (used == 1) rps.usedByCurrPicFlag |= (1 << j);
                    int useDelta = (used == 1) ? 1 : br.readBit();
                    if (useDelta == 1) rps.useDeltaFlag |= (1 << j);
                }
            } else {
                rps.numNegativePics = br.readUE();
                rps.numPositivePics = br.readUE();
                rps.deltaPocS0Minus1 = new int[rps.numNegativePics];
                for (int j = 0; j < rps.numNegativePics; j++) {
                    rps.deltaPocS0Minus1[j] = br.readUE();
                    if (br.readBit() == 1) rps.usedByCurrPicS0Flag |= (1 << j);
                }
                rps.deltaPocS1Minus1 = new int[rps.numPositivePics];
                for (int j = 0; j < rps.numPositivePics; j++) {
                    rps.deltaPocS1Minus1[j] = br.readUE();
                    if (br.readBit() == 1) rps.usedByCurrPicS1Flag |= (1 << j);
                }
            }
            info.shortTermRefPicSets.add(rps);
        }
        info.longTermRefPicsPresentFlag = br.readBit() == 1;
        if (info.longTermRefPicsPresentFlag) {
            int n = br.readUE();
            int pocBits = info.log2MaxPicOrderCntLsbMinus4 + 4;
            for (int i = 0; i < n; i++) {
                br.readBits(pocBits);
                br.readBit();
            }
        }
        info.spsTemporalMvpEnabledFlag = br.readBit() == 1;
        info.strongIntraSmoothingEnabledFlag = br.readBit() == 1;
        info.vuiParametersPresentFlag = br.readBit() == 1;
        if (info.vuiParametersPresentFlag) {
            if (br.readBit() == 1) { // aspect_ratio_info_present_flag
                int ar = br.readBits(8);
                if (ar == 255) {
                    br.readBits(16);
                    br.readBits(16);
                }
            }
            if (br.readBit() == 1) br.readBit(); // overscan_info_present_flag
            if (br.readBit() == 1) { // video_signal_type_present_flag
                br.readBits(3);
                br.readBit();
                if (br.readBit() == 1) {
                    br.readBits(8);
                    br.readBits(8);
                    br.readBits(8);
                }
            }
            if (br.readBit() == 1) { // chroma_loc_info_present_flag
                br.readUE();
                br.readUE();
            }
            br.readBit(); // neutral_chroma_indication_flag
            br.readBit(); // field_seq_flag
            br.readBit(); // frame_field_info_present_flag
            if (br.readBit() == 1) { // default_display_window_flag
                br.readUE();
                br.readUE();
                br.readUE();
                br.readUE();
            }
            info.vuiTimingInfoPresentFlag = br.readBit() == 1;
            if (info.vuiTimingInfoPresentFlag) {
                info.vuiNumUnitsInTick = br.readBits(32);
                info.vuiTimeScale = br.readBits(32);
            }
        }
        return info;
    }

    private static H265PpsInfo parseH265Pps(byte[] rbsp) {
        BitReader br = new BitReader(rbsp);
        H265PpsInfo info = new H265PpsInfo();
        info.ppsId = br.readUE();
        info.spsId = br.readUE();
        info.dependentSliceSegmentsEnabledFlag = br.readBit() == 1;
        info.outputFlagPresentFlag = br.readBit() == 1;
        info.numExtraSliceHeaderBits = br.readBits(3);
        info.signDataHidingEnabledFlag = br.readBit() == 1;
        info.cabacInitPresentFlag = br.readBit() == 1;
        info.numRefIdxL0DefaultActiveMinus1 = br.readUE();
        info.numRefIdxL1DefaultActiveMinus1 = br.readUE();
        info.initQpMinus26 = br.readSE();
        info.constrainedIntraPredFlag = br.readBit() == 1;
        info.transformSkipEnabledFlag = br.readBit() == 1;
        info.cuQpDeltaEnabledFlag = br.readBit() == 1;
        if (info.cuQpDeltaEnabledFlag) {
            info.diffCuQpDeltaDepth = br.readUE();
        }
        info.ppsCbQpOffset = br.readSE();
        info.ppsCrQpOffset = br.readSE();
        info.ppsSliceChromaQpOffsetsPresentFlag = br.readBit() == 1;
        info.weightedPredFlag = br.readBit() == 1;
        info.weightedBipredFlag = br.readBit() == 1;
        info.transquantBypassEnabledFlag = br.readBit() == 1;
        info.tilesEnabledFlag = br.readBit() == 1;
        info.entropyCodingSyncEnabledFlag = br.readBit() == 1;
        if (info.tilesEnabledFlag) {
            int cols = br.readUE() + 1;
            int rows = br.readUE() + 1;
            if (br.readBit() == 0) {
                for (int i = 0; i < cols; i++) br.readUE();
                for (int i = 0; i < rows; i++) br.readUE();
            }
            br.readBit();
        }
        info.loopFilterAcrossSlicesEnabledFlag = br.readBit() == 1;
        info.deblockingFilterControlPresentFlag = br.readBit() == 1;
        if (info.deblockingFilterControlPresentFlag) {
            info.deblockingFilterOverrideEnabledFlag = br.readBit() == 1;
            info.ppsDeblockingFilterDisabledFlag = br.readBit() == 1;
            if (!info.ppsDeblockingFilterDisabledFlag) {
                info.ppsBetaOffsetDiv2 = br.readSE();
                info.ppsTcOffsetDiv2 = br.readSE();
            }
        }
        if (br.readBit() == 1) { // pps_scaling_list_data_present_flag
            // skipped
        }
        info.listsModificationPresentFlag = br.readBit() == 1;
        info.log2ParallelMergeLevelMinus2 = br.readUE();
        info.sliceSegmentHeaderExtensionPresentFlag = br.readBit() == 1;
        return info;
    }

    private static void skipProfileTierLevel(BitReader br, int maxSubLayersMinus1, H265SpsInfo info) {
        br.readBits(2); // profile_space
        int tier = br.readBits(1); // tier_flag
        br.readBits(5); // profile_idc
        br.readBits(32); // profile_compatibility_flags
        int prog = br.readBit();
        int inter = br.readBit();
        int nonPacked = br.readBit();
        int frameOnly = br.readBit();
        br.readBits(12);
        br.readBits(32); // remaining constraint flags
        int levelIdc = br.readBits(8); // level_idc
        if (info != null) {
            info.generalTierFlag = tier == 1;
            info.generalProgressiveSourceFlag = prog == 1;
            info.generalInterlacedSourceFlag = inter == 1;
            info.generalNonPackedConstraintFlag = nonPacked == 1;
            info.generalFrameOnlyConstraintFlag = frameOnly == 1;
            info.generalLevelIdc = levelIdc;
        }
        boolean[] subProfile = new boolean[maxSubLayersMinus1];
        boolean[] subLevel = new boolean[maxSubLayersMinus1];
        for (int i = 0; i < maxSubLayersMinus1; i++) {
            subProfile[i] = br.readBit() == 1;
            subLevel[i] = br.readBit() == 1;
        }
        if (maxSubLayersMinus1 > 0) {
            for (int i = maxSubLayersMinus1; i < 8; i++) br.readBits(2);
        }
        for (int i = 0; i < maxSubLayersMinus1; i++) {
            if (subProfile[i]) {
                br.readBits(32);
                br.readBits(32);
                br.readBits(24);
            }
            if (subLevel[i]) br.readBits(8);
        }
    }

    /**
     * Converts a single MP4 length-prefixed sample into Annex-B VCL slice NALUs and returns
     * their exact byte offsets for {@code VkVideoDecodeH265PictureInfoKHR::pSliceSegmentOffsets}.
     */
    public AnnexBSample extractSampleAnnexBWithSlices(VideoSample sample) {
        int end = sample.offset + sample.size;
        List<byte[]> nalus = new ArrayList<>(4);
        int total = 0;
        int p = sample.offset;
        while (p + nalLengthSize <= end) {
            int naluLen = 0;
            for (int k = 0; k < nalLengthSize; k++) {
                naluLen = (naluLen << 8) | (mp4Bytes[p + k] & 0xFF);
            }
            p += nalLengthSize;
            if (naluLen <= 0 || p + naluLen > end) break;
            int naluType = (mp4Bytes[p] >>> 1) & 0x3F;
            // Only keep VCL slice NALUs (types 0..31); skip AUD (35), VPS/SPS/PPS (32..34), SEI (39..40)
            if (naluType <= 31) {
                byte[] nalu = Arrays.copyOfRange(mp4Bytes, p, p + naluLen);
                nalus.add(nalu);
                total += 3 + naluLen;
            }
            p += naluLen;
        }
        byte[] out = new byte[total];
        int[] sliceOffsets = new int[nalus.size()];
        int w = 0;
        for (int i = 0; i < nalus.size(); i++) {
            byte[] n = nalus.get(i);
            sliceOffsets[i] = w;
            // 3-byte Annex-B start code (00 00 01): required by NVIDIA VK_KHR_video_decode_h265 at sliceOffsets[i]
            out[w++] = 0;
            out[w++] = 0;
            out[w++] = 1;
            System.arraycopy(n, 0, out, w, n.length);
            w += n.length;
        }
        return new AnnexBSample(out, sliceOffsets);
    }

    /**
     * Converts a single MP4 length-prefixed sample into an Annex-B byte array (prepending 0x00000001).
     */
    public byte[] extractSampleAnnexB(VideoSample sample) {
        return extractSampleAnnexBWithSlices(sample).data();
    }

    public record AnnexBSample(byte[] data, int[] sliceOffsets) {
    }

    public record VideoSample(int offset, int size, double ptsSec, boolean isKeyframe) {
    }

    public static final class ShortTermRps {
        public boolean interRefPicSetPredictionFlag;
        public boolean deltaRpsSign;
        public int deltaIdxMinus1;
        public int absDeltaRpsMinus1;
        public int useDeltaFlag;
        public int usedByCurrPicFlag;
        public int usedByCurrPicS0Flag;
        public int usedByCurrPicS1Flag;
        public int numNegativePics;
        public int numPositivePics;
        public int[] deltaPocS0Minus1 = new int[0];
        public int[] deltaPocS1Minus1 = new int[0];
    }

    public static final class H265SpsInfo {
        public int vpsId;
        public int spsId;
        public int maxSubLayersMinus1;
        public boolean vpsTemporalIdNestingFlag = true;
        public boolean vpsSubLayerOrderingInfoPresentFlag = true;
        public boolean spsTemporalIdNestingFlag = true;
        public boolean generalTierFlag;
        public boolean generalProgressiveSourceFlag = true;
        public boolean generalInterlacedSourceFlag;
        public boolean generalNonPackedConstraintFlag;
        public boolean generalFrameOnlyConstraintFlag = true;
        public int generalLevelIdc = 153;
        public int chromaFormatIdc = 1;
        public int picWidthInLumaSamples;
        public int picHeightInLumaSamples;
        public boolean conformanceWindowFlag;
        public int confWinLeftOffset;
        public int confWinRightOffset;
        public int confWinTopOffset;
        public int confWinBottomOffset;
        public int bitDepthLumaMinus8;
        public int bitDepthChromaMinus8;
        public int log2MaxPicOrderCntLsbMinus4;
        public boolean spsSubLayerOrderingInfoPresentFlag = true;
        public int maxDecPicBufferingMinus1 = 4;
        public int maxNumReorderPics = 0;
        public int maxLatencyIncreasePlus1 = 0;
        public int log2MinLumaCodingBlockSizeMinus3;
        public int log2DiffMaxMinLumaCodingBlockSize;
        public int log2MinLumaTransformBlockSizeMinus2;
        public int log2DiffMaxMinLumaTransformBlockSize;
        public int maxTransformHierarchyDepthInter;
        public int maxTransformHierarchyDepthIntra;
        public boolean scalingListEnabledFlag;
        public boolean spsScalingListDataPresentFlag;
        public boolean ampEnabledFlag;
        public boolean sampleAdaptiveOffsetEnabledFlag;
        public boolean pcmEnabledFlag;
        public boolean pcmLoopFilterDisabledFlag;
        public List<ShortTermRps> shortTermRefPicSets = List.of();
        public boolean longTermRefPicsPresentFlag;
        public boolean spsTemporalMvpEnabledFlag;
        public boolean strongIntraSmoothingEnabledFlag;
        public boolean vuiParametersPresentFlag;
        public boolean vuiTimingInfoPresentFlag;
        public int vuiNumUnitsInTick;
        public int vuiTimeScale;
        public boolean separateColourPlaneFlag;

        public int displayWidth() {
            if (!conformanceWindowFlag) return picWidthInLumaSamples;
            int subW = (chromaFormatIdc == 1 || chromaFormatIdc == 2) ? 2 : 1;
            return Math.max(1, picWidthInLumaSamples - subW * (confWinLeftOffset + confWinRightOffset));
        }

        public int displayHeight() {
            if (!conformanceWindowFlag) return picHeightInLumaSamples;
            int subH = (chromaFormatIdc == 1) ? 2 : 1;
            return Math.max(1, picHeightInLumaSamples - subH * (confWinTopOffset + confWinBottomOffset));
        }
    }

    public static final class H265PpsInfo {
        public int ppsId;
        public int spsId;
        public boolean dependentSliceSegmentsEnabledFlag;
        public boolean outputFlagPresentFlag;
        public int numExtraSliceHeaderBits;
        public boolean signDataHidingEnabledFlag;
        public boolean cabacInitPresentFlag;
        public int numRefIdxL0DefaultActiveMinus1;
        public int numRefIdxL1DefaultActiveMinus1;
        public int initQpMinus26;
        public boolean constrainedIntraPredFlag;
        public boolean transformSkipEnabledFlag;
        public boolean cuQpDeltaEnabledFlag;
        public int diffCuQpDeltaDepth;
        public int ppsCbQpOffset;
        public int ppsCrQpOffset;
        public boolean ppsSliceChromaQpOffsetsPresentFlag;
        public boolean weightedPredFlag;
        public boolean weightedBipredFlag;
        public boolean transquantBypassEnabledFlag;
        public boolean tilesEnabledFlag;
        public boolean entropyCodingSyncEnabledFlag;
        public boolean loopFilterAcrossSlicesEnabledFlag;
        public boolean deblockingFilterControlPresentFlag;
        public boolean deblockingFilterOverrideEnabledFlag;
        public boolean ppsDeblockingFilterDisabledFlag;
        public int ppsBetaOffsetDiv2;
        public int ppsTcOffsetDiv2;
        public boolean listsModificationPresentFlag;
        public int log2ParallelMergeLevelMinus2;
        public boolean sliceSegmentHeaderExtensionPresentFlag;
    }

    private static final class TrackParseResult {
        boolean isHevcVideo;
        byte[] vps, sps, pps;
        int nalLenSize = 4;
        List<VideoSample> samples = List.of();
        double durationSec;
    }

    private static final class BitReader {
        private final byte[] data;
        private int bitPos = 0;

        BitReader(byte[] data) {
            this.data = data;
        }

        int readBit() {
            int byteIdx = bitPos >>> 3;
            if (byteIdx >= data.length) return 0;
            int bit = (data[byteIdx] >>> (7 - (bitPos & 7))) & 1;
            bitPos++;
            return bit;
        }

        int readBits(int n) {
            int v = 0;
            for (int i = 0; i < n; i++) v = (v << 1) | readBit();
            return v;
        }

        int readUE() {
            int zeros = 0;
            while (readBit() == 0 && zeros < 31) zeros++;
            if (zeros == 0) return 0;
            return ((1 << zeros) - 1) + readBits(zeros);
        }

        int readSE() {
            int ue = readUE();
            int val = (ue + 1) >>> 1;
            return (ue & 1) == 0 ? -val : val;
        }
    }
}
