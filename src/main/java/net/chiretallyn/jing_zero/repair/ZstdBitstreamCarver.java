package net.chiretallyn.jing_zero.repair;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.zstd.Zstd;
import net.chiretallyn.zstd.ZstdLoader;
import net.chiretallyn.zstd.types.ZSTD_inBuffer_s;
import net.chiretallyn.zstd.types.ZSTD_outBuffer_s;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Inflater;

/**
 * <h1>ZstdBitstreamCarver</h1>
 * Stage 1 &amp; 2 Forensic Bitstream Carver and Quarantine Manager for JingZero's Chunk &amp; Data Repair AI.
 * <p>
 * Capabilities:
 * <ul>
 *   <li><b>Non-Destructive Quarantine:</b> Preserves damaged payloads under {@code jingzero_quarantine/}
 *       with CRC32 and byte diagnostics before any repair mutates storage.</li>
 *   <li><b>Multi-Codec Signature Resynchronization:</b> Scans offset-shifted/corrupted SQLite blobs,
 *       {@code .jzpack} solid archives, and legacy {@code .mca} sectors for Zstd ({@code 0xFD2FB528}),
 *       Skippable Frames ({@code 0x184D2A5?}), GZip ({@code 0x1F8B}), and Zlib headers.</li>
 *   <li><b>Partial Streaming Zstd Salvage:</b> Uses native libzstd {@code ZSTD_DStream} ({@code ZSTD_decompressStream})
 *       with progressive adaptive block feeding to recover all intact prefix bytes prior to mid-frame
 *       bit flips or truncated stream endings instead of failing on one-shot {@code ZSTD_decompress}.</li>
 * </ul>
 */
public final class ZstdBitstreamCarver {

    public static final int ZSTD_MAGIC_LE_INT = 0xFD2FB528;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-RepairCarver");
    private static final int PACK_MAGIC = 0x4A5A504B; // "JZPK"
    private static final int MAX_SALVAGE_OUTPUT_BYTES = 16 * 1024 * 1024;
    private static final int STREAM_OUT_CHUNK = 16 * 1024;

    private ZstdBitstreamCarver() {
    }

    /**
     * Checks whether {@code data[offset..offset+3]} begins with standard Zstandard frame magic
     * ({@code 28 B5 2F FD} little-endian).
     */
    public static boolean hasZstdMagicAt(byte[] data, int offset) {
        if (data == null || offset < 0 || offset + 4 > data.length) {
            return false;
        }
        return (data[offset] & 0xFF) == 0x28
                && (data[offset + 1] & 0xFF) == 0xB5
                && (data[offset + 2] & 0xFF) == 0x2F
                && (data[offset + 3] & 0xFF) == 0xFD;
    }

    public static boolean hasGzipMagicAt(byte[] data, int offset) {
        if (data == null || offset < 0 || offset + 3 > data.length) {
            return false;
        }
        return (data[offset] & 0xFF) == 0x1F
                && (data[offset + 1] & 0xFF) == 0x8B
                && (data[offset + 2] & 0xFF) == 0x08;
    }

    public static boolean hasZlibMagicAt(byte[] data, int offset) {
        if (data == null || offset < 0 || offset + 2 > data.length) {
            return false;
        }
        int cmf = data[offset] & 0xFF;
        int flg = data[offset + 1] & 0xFF;
        return (cmf & 0x0F) == 8 && ((cmf * 256 + flg) % 31 == 0) && (cmf >>> 4) <= 7;
    }

    public static boolean looksLikeUncompressedCompoundNbt(byte[] data, int offset) {
        if (data == null || offset < 0 || offset + 3 > data.length) {
            return false;
        }
        if (data[offset] != 10) { // TAG_Compound
            return false;
        }
        int nameLen = ((data[offset + 1] & 0xFF) << 8) | (data[offset + 2] & 0xFF);
        return nameLen <= 128 && offset + 3 + nameLen <= data.length;
    }

    /**
     * Writes an immutable forensic quarantine snapshot before repair executes.
     */
    public static Path quarantineSnapshot(
            Path worldFolder,
            String label,
            int chunkX,
            int chunkZ,
            byte[] corruptedBytes,
            String reason) {
        if (worldFolder == null || corruptedBytes == null) {
            return null;
        }
        try {
            Path qDir = worldFolder.resolve("jingzero_quarantine");
            Files.createDirectories(qDir);
            long ts = System.currentTimeMillis();
            String safeLabel = (label == null ? "blob" : label).replaceAll("[^a-zA-Z0-9._-]", "_");
            String baseName = safeLabel + "_c_" + chunkX + "_" + chunkZ + "_" + ts;
            Path binPath = qDir.resolve(baseName + ".bin");
            Path metaPath = qDir.resolve(baseName + ".diag.txt");
            Files.write(binPath, corruptedBytes);
            CRC32 crc = new CRC32();
            crc.update(corruptedBytes);
            String diag = "label=" + safeLabel + "\n"
                    + "chunk=" + chunkX + "," + chunkZ + "\n"
                    + "timestamp_ms=" + ts + "\n"
                    + "byte_length=" + corruptedBytes.length + "\n"
                    + "raw_crc32=0x" + Long.toHexString(crc.getValue()) + "\n"
                    + "reason=" + reason + "\n";
            Files.writeString(metaPath, diag);
            return binPath;
        } catch (IOException e) {
            LOGGER.warn("[ZstdBitstreamCarver] Unable to persist quarantine snapshot: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Scans damaged bytes for Zstd / GZip / Zlib / raw NBT headers and recovers complete or partial
     * prefix streams using native {@code ZSTD_decompressStream} or Java Inflater carving.
     */
    public static CarveResult carveAndDecompress(byte[] damaged, int expectedLenHint) {
        if (damaged == null || damaged.length == 0) {
            return new CarveResult(false, false, CodecKind.UNKNOWN, -1, 0, null, "empty payload");
        }

        // 1. Direct Zstd at offset 0 (fast path)
        if (hasZstdMagicAt(damaged, 0)) {
            CarveResult direct = decompressZstdStreamAdaptive(damaged, 0, damaged.length, expectedLenHint);
            if (direct.hasUsableData()) {
                return direct;
            }
        }

        // 2. Direct GZip or Zlib at offset 0
        if (hasGzipMagicAt(damaged, 0)) {
            CarveResult gz = decompressGzipPartial(damaged, 0);
            if (gz.hasUsableData()) return gz;
        }
        if (hasZlibMagicAt(damaged, 0)) {
            CarveResult zl = decompressZlibPartial(damaged, 0);
            if (zl.hasUsableData()) return zl;
        }

        // 3. Raw uncompressed Compound NBT at offset 0?
        if (looksLikeUncompressedCompoundNbt(damaged, 0)) {
            return new CarveResult(false, true, CodecKind.RAW_NBT, 0, 1, damaged,
                    "uncompressed raw TAG_Compound at offset 0");
        }

        // 4. Exhaustive signature resynchronization scan across corrupted prefix/offset bytes
        CarveResult best = new CarveResult(false, false, CodecKind.UNKNOWN, -1, 0, null, "no valid frame carved");
        int maxScan = Math.min(damaged.length - 4, 256 * 1024);
        for (int off = 1; off <= maxScan; off++) {
            if (hasZstdMagicAt(damaged, off)) {
                CarveResult candidate = decompressZstdStreamAdaptive(damaged, off, damaged.length - off, expectedLenHint);
                if (isBetter(candidate, best)) {
                    best = candidate;
                    if (candidate.fullSuccess()) return best;
                }
            } else if (hasGzipMagicAt(damaged, off)) {
                CarveResult candidate = decompressGzipPartial(damaged, off);
                if (isBetter(candidate, best)) {
                    best = candidate;
                    if (candidate.fullSuccess()) return best;
                }
            } else if (off + 2 <= damaged.length && hasZlibMagicAt(damaged, off)) {
                CarveResult candidate = decompressZlibPartial(damaged, off);
                if (isBetter(candidate, best)) {
                    best = candidate;
                    if (candidate.fullSuccess()) return best;
                }
            } else if (looksLikeUncompressedCompoundNbt(damaged, off)) {
                byte[] slice = new byte[damaged.length - off];
                System.arraycopy(damaged, off, slice, 0, slice.length);
                CarveResult candidate = new CarveResult(false, true, CodecKind.RAW_NBT, off, 1, slice,
                        "carved raw TAG_Compound at offset=" + off);
                if (isBetter(candidate, best)) {
                    best = candidate;
                }
            }
        }
        return best;
    }

    private static boolean isBetter(CarveResult a, CarveResult b) {
        if (a == null || !a.hasUsableData()) return false;
        if (b == null || !b.hasUsableData()) return true;
        if (a.fullSuccess() != b.fullSuccess()) return a.fullSuccess();
        return a.data().length > b.data().length;
    }

    /**
     * Streams a potentially truncated or mid-frame-corrupted Zstd frame starting at {@code offset}
     * through native {@code libzstd} {@code ZSTD_DStream}, collecting every decompressed byte produced
     * before hitting truncation or bitstream error.
     */
    public static CarveResult decompressZstdStreamAdaptive(byte[] src, int offset, int length, int expectedLenHint) {
        if (!ZstdLoader.isAvailable()) {
            return new CarveResult(false, false, CodecKind.ZSTD, offset, 0, null, "Zstd native unavailable");
        }
        int safeLen = Math.min(length, src.length - offset);
        if (safeLen < 4) {
            return new CarveResult(false, false, CodecKind.ZSTD, offset, 0, null, "frame shorter than 4 bytes");
        }

        int capLimit = (expectedLenHint > 0)
                ? Math.min(MAX_SALVAGE_OUTPUT_BYTES, Math.max(expectedLenHint * 2, 256 * 1024))
                : MAX_SALVAGE_OUTPUT_BYTES;

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment srcSeg = arena.allocate(safeLen);
            MemorySegment.copy(MemorySegment.ofArray(src), offset, srcSeg, 0L, safeLen);

            // Validate plausibly formed Zstd header byte (FHD bit 3 reserved bit must be 0 in v1.5 spec)
            int fhd = src[offset + 4 < src.length ? offset + 4 : offset] & 0xFF;
            if (safeLen >= 5 && (fhd & 0x08) != 0) {
                return new CarveResult(false, false, CodecKind.ZSTD, offset, 0, null,
                        "invalid Zstd Frame_Header_Descriptor reserved bit");
            }

            MemorySegment dstream = Zstd.ZSTD_createDStream();
            if (dstream.equals(MemorySegment.NULL)) {
                return new CarveResult(false, false, CodecKind.ZSTD, offset, 0, null, "ZSTD_createDStream NULL");
            }

            ByteArrayOutputStream outAccum = new ByteArrayOutputStream(Math.max(4096, Math.min(capLimit, 65536)));
            try {
                long initRes = Zstd.ZSTD_initDStream(dstream);
                if (Zstd.ZSTD_isError(initRes) != 0) {
                    return new CarveResult(false, false, CodecKind.ZSTD, offset, 0, null, "ZSTD_initDStream error");
                }
                // Allow salvaging --long=29 (512 MB window) solid .jzpack frames cleanly
                Zstd.ZSTD_DCtx_setParameter(dstream, Zstd.ZSTD_d_windowLogMax(),
                        net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge.ZSTD_ULTRA_LONG_WINDOW_LOG);

                MemorySegment outChunkSeg = arena.allocate(STREAM_OUT_CHUNK);
                MemorySegment inBuf = ZSTD_inBuffer_s.allocate(arena);
                MemorySegment outBuf = ZSTD_outBuffer_s.allocate(arena);

                // First pass: feed progressive 64-byte slices (tighter than bulk feed so we harvest
                // decoded blocks right up to the corrupted byte instead of discarding a whole multi-KB step!)
                ZSTD_inBuffer_s.src(inBuf, srcSeg);
                ZSTD_inBuffer_s.pos(inBuf, 0L);

                boolean frameCompleted = false;
                String stopReason = "EOF";
                int stepBytes = Math.min(256, safeLen);
                long cursor = 0L;

                while (cursor < safeLen && outAccum.size() < capLimit) {
                    long windowEnd = Math.min(safeLen, cursor + stepBytes);
                    ZSTD_inBuffer_s.size(inBuf, windowEnd);

                    boolean keepDraining = true;
                    while (keepDraining && outAccum.size() < capLimit) {
                        ZSTD_outBuffer_s.dst(outBuf, outChunkSeg);
                        ZSTD_outBuffer_s.size(outBuf, STREAM_OUT_CHUNK);
                        ZSTD_outBuffer_s.pos(outBuf, 0L);

                        long ret = Zstd.ZSTD_decompressStream(dstream, outBuf, inBuf);
                        int produced = (int) ZSTD_outBuffer_s.pos(outBuf);
                        if (produced > 0) {
                            byte[] tmp = new byte[produced];
                            MemorySegment.copy(outChunkSeg, ValueLayout.JAVA_BYTE, 0L, tmp, 0, produced);
                            outAccum.write(tmp, 0, produced);
                        }
                        if (Zstd.ZSTD_isError(ret) != 0) {
                            stopReason = "stream error at inPos=" + ZSTD_inBuffer_s.pos(inBuf)
                                    + " salvaged=" + outAccum.size() + "B";
                            byte[] salvaged = outAccum.toByteArray();
                            return new CarveResult(false, salvaged.length > 0, CodecKind.ZSTD, offset,
                                    salvaged.length > 0 ? 1 : 0, salvaged, stopReason);
                        }
                        if (ret == 0L) {
                            frameCompleted = true;
                            stopReason = "complete Zstd frame recovered";
                            break;
                        }
                        keepDraining = (ZSTD_inBuffer_s.pos(inBuf) < windowEnd) || (produced == STREAM_OUT_CHUNK);
                    }
                    if (frameCompleted) {
                        break;
                    }
                    cursor = windowEnd;
                }

                // Flush any buffered bytes inside DStream if EOF hit mid-frame
                if (!frameCompleted && outAccum.size() > 0) {
                    stopReason = "truncated Zstd frame (salvaged " + outAccum.size() + " bytes)";
                }
                byte[] bytes = outAccum.toByteArray();
                return new CarveResult(frameCompleted, !frameCompleted && bytes.length > 0,
                        CodecKind.ZSTD, offset, bytes.length > 0 ? 1 : 0, bytes, stopReason);
            } finally {
                Zstd.ZSTD_freeDStream(dstream);
            }
        } catch (Throwable t) {
            return new CarveResult(false, false, CodecKind.ZSTD, offset, 0, null,
                    "exception carving Zstd stream: " + t.getMessage());
        }
    }

    public static CarveResult decompressGzipPartial(byte[] src, int offset) {
        if (src == null || offset < 0 || offset + 10 > src.length) {
            return new CarveResult(false, false, CodecKind.GZIP, offset, 0, null, "gzip header truncated");
        }
        int pos = offset + 3; // after ID1, ID2, CM
        int flg = src[pos++] & 0xFF;
        pos += 6; // skip MTIME(4), XFL(1), OS(1)
        if ((flg & 0x04) != 0) { // FEXTRA
            if (pos + 2 > src.length) {
                return new CarveResult(false, false, CodecKind.GZIP, offset, 0, null, "gzip FEXTRA truncated");
            }
            int xlen = (src[pos] & 0xFF) | ((src[pos + 1] & 0xFF) << 8);
            pos += 2 + xlen;
        }
        if ((flg & 0x08) != 0) { // FNAME
            while (pos < src.length && src[pos] != 0) pos++;
            pos++;
        }
        if ((flg & 0x10) != 0) { // FCOMMENT
            while (pos < src.length && src[pos] != 0) pos++;
            pos++;
        }
        if ((flg & 0x02) != 0) { // FHCRC
            pos += 2;
        }
        if (pos >= src.length) {
            return new CarveResult(false, false, CodecKind.GZIP, offset, 0, null, "gzip deflate body missing");
        }

        Inflater inf = new Inflater(true); // raw Deflate stream for maximum byte-level prefix salvage
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        byte[] outBuf = new byte[512];
        boolean fullOk = false;
        String note = "gzip deflate stream intact";
        try {
            inf.setInput(src, pos, src.length - pos);
            while (!inf.finished() && !inf.needsInput() && baos.size() < MAX_SALVAGE_OUTPUT_BYTES) {
                int produced = inf.inflate(outBuf);
                if (produced > 0) {
                    baos.write(outBuf, 0, produced);
                } else {
                    break;
                }
            }
            fullOk = inf.finished();
            if (!fullOk) {
                note = "gzip partial salvage up to " + baos.size() + "B (truncated deflate)";
            }
        } catch (Throwable t) {
            note = "gzip partial salvage up to " + baos.size() + "B (" + t.getMessage() + ")";
        } finally {
            inf.end();
        }
        byte[] out = baos.toByteArray();
        return new CarveResult(fullOk, !fullOk && out.length > 0, CodecKind.GZIP,
                offset, out.length > 0 ? 1 : 0, out.length > 0 ? out : null, note);
    }

    public static CarveResult decompressZlibPartial(byte[] src, int offset) {
        Inflater inf = new Inflater(false);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        byte[] outBuf = new byte[2048];
        boolean fullOk = false;
        String note = "zlib stream intact";
        try {
            inf.setInput(src, offset, src.length - offset);
            while (!inf.finished() && !inf.needsInput() && baos.size() < MAX_SALVAGE_OUTPUT_BYTES) {
                int produced = inf.inflate(outBuf);
                if (produced > 0) {
                    baos.write(outBuf, 0, produced);
                } else {
                    break;
                }
            }
            fullOk = inf.finished();
        } catch (Throwable t) {
            note = "zlib partial salvage up to " + baos.size() + "B (" + t.getMessage() + ")";
        } finally {
            inf.end();
        }
        byte[] out = baos.toByteArray();
        return new CarveResult(fullOk, !fullOk && out.length > 0, CodecKind.ZLIB,
                offset, out.length > 0 ? 1 : 0, out.length > 0 ? out : null, note);
    }

    /**
     * Forensically rescues individual chunk records from a damaged {@code chunks.jzpack} solid archive,
     * even if header metadata fields or trailing chunks are corrupted.
     */
    public static List<SalvagedPackRecord> salvageDamagedJzpackRecords(byte[] packFileBytes) {
        List<SalvagedPackRecord> out = new ArrayList<>();
        if (packFileBytes == null || packFileBytes.length < 16) {
            return out;
        }

        // First scan inside file for Zstd solid stream (standard offset is 24 after 6x int header).
        // Use outer header rawBundleLen if plausible (else 0 -> full MAX_SALVAGE_OUTPUT_BYTES) so high-ratio
        // Zstd L22 --long=29 solid archives (10:1..30:1) are never prematurely truncated at 4x compressed size!
        int expectedHint = 0;
        if (packFileBytes.length >= 24) {
            int hdrRawLen = ((packFileBytes[12] & 0xFF) << 24)
                    | ((packFileBytes[13] & 0xFF) << 16)
                    | ((packFileBytes[14] & 0xFF) << 8)
                    | (packFileBytes[15] & 0xFF);
            if (hdrRawLen > 0 && hdrRawLen <= MAX_SALVAGE_OUTPUT_BYTES) {
                expectedHint = hdrRawLen;
            }
        }
        int startOff = (packFileBytes.length > 24 && hasZstdMagicAt(packFileBytes, 24)) ? 24 : 0;
        CarveResult carved = (startOff == 24)
                ? decompressZstdStreamAdaptive(packFileBytes, 24, packFileBytes.length - 24, expectedHint)
                : carveAndDecompress(packFileBytes, expectedHint);
        if (!carved.hasUsableData()) {
            return out;
        }

        byte[] bundle = carved.data();
        if (bundle.length < 16) {
            return out;
        }

        boolean midStreamDesync = false;
        try (DataInputStream din = new DataInputStream(new ByteArrayInputStream(bundle))) {
            int innerMagic = din.readInt();
            int innerVer = din.readInt();
            int count = din.readInt();
            if (innerMagic != PACK_MAGIC || innerVer <= 0 || count < 0 || count > 2_000_000) {
                // Header corrupted: linear rescan for chunk record signatures
                return rescanBundleForChunkRecords(bundle);
            }
            boolean hasForensicFraming = (innerVer == 2);
            int minRecBytes = hasForensicFraming ? 24 : 16;
            for (int i = 0; i < count && din.available() >= minRecBytes; i++) {
                long headMarker = hasForensicFraming ? din.readLong() : 0L;
                long key = din.readLong();
                int rawLen = din.readInt();
                int expectedCrc = din.readInt();
                if (rawLen < 0 || rawLen > MAX_SALVAGE_OUTPUT_BYTES || rawLen > din.available()) {
                    midStreamDesync = true;
                    int remaining = Math.min(din.available(), MAX_SALVAGE_OUTPUT_BYTES);
                    if (remaining > 8) {
                        byte[] partial = din.readNBytes(remaining);
                        if (looksLikeUncompressedCompoundNbt(partial, 0)) {
                            out.add(new SalvagedPackRecord(key, partial, expectedCrc, false));
                        }
                    }
                    break;
                }
                byte[] payload = din.readNBytes(rawLen);
                long tailMarker = (hasForensicFraming && din.available() >= 8) ? din.readLong() : 0L;
                CRC32 crc = new CRC32();
                crc.update(payload);
                boolean crcOk = ((int) crc.getValue()) == expectedCrc;
                boolean markerOk = !hasForensicFraming
                        || (headMarker == net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage.computeForensicHead(key)
                        && tailMarker == net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage.computeForensicTail(key, expectedCrc));
                if (!markerOk) {
                    midStreamDesync = true;
                }
                out.add(new SalvagedPackRecord(key, payload, expectedCrc, crcOk && markerOk));
            }
        } catch (IOException ignored) {
            midStreamDesync = true;
        }
        // If a mid-stream record failed length or XOR Head/Tail integrity, run deterministic Option A XOR rescan
        // to recover any intact records located AFTER the corrupted region!
        if (midStreamDesync) {
            List<SalvagedPackRecord> rescanned = rescanBundleForChunkRecords(bundle);
            long validLinear = out.stream().filter(SalvagedPackRecord::crcValid).count();
            long validRescan = rescanned.stream().filter(SalvagedPackRecord::crcValid).count();
            if (validRescan > validLinear) {
                return rescanned;
            }
        }
        return out;
    }

    private static long readBigEndianLong(byte[] b, int off) {
        return (((long) b[off] & 0xFFL) << 56)
                | (((long) b[off + 1] & 0xFFL) << 48)
                | (((long) b[off + 2] & 0xFFL) << 40)
                | (((long) b[off + 3] & 0xFFL) << 32)
                | (((long) b[off + 4] & 0xFFL) << 24)
                | (((long) b[off + 5] & 0xFFL) << 16)
                | (((long) b[off + 6] & 0xFFL) << 8)
                | ((long) b[off + 7] & 0xFFL);
    }

    private static List<SalvagedPackRecord> rescanBundleForChunkRecords(byte[] bundle) {
        List<SalvagedPackRecord> found = new ArrayList<>();
        // Pass 1: Option A Forensic XOR Head/Tail deterministic signature scan (zero false positives)
        for (int off = 0; off + 32 <= bundle.length; off++) {
            long head = readBigEndianLong(bundle, off);
            long key = readBigEndianLong(bundle, off + 8);
            if ((head ^ key) == net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage.FORENSIC_HEAD_MAGIC) {
                int rawLen = ((bundle[off + 16] & 0xFF) << 24)
                        | ((bundle[off + 17] & 0xFF) << 16)
                        | ((bundle[off + 18] & 0xFF) << 8)
                        | (bundle[off + 19] & 0xFF);
                if (rawLen >= 1 && rawLen <= 4 * 1024 * 1024 && off + 24 + rawLen + 8 <= bundle.length) {
                    int expectedCrc = ((bundle[off + 20] & 0xFF) << 24)
                            | ((bundle[off + 21] & 0xFF) << 16)
                            | ((bundle[off + 22] & 0xFF) << 8)
                            | (bundle[off + 23] & 0xFF);
                    long tail = readBigEndianLong(bundle, off + 24 + rawLen);
                    if (tail == net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage.computeForensicTail(key, expectedCrc)) {
                        byte[] payload = new byte[rawLen];
                        System.arraycopy(bundle, off + 24, payload, 0, rawLen);
                        CRC32 crc = new CRC32();
                        crc.update(payload);
                        if (((int) crc.getValue()) == expectedCrc) {
                            found.add(new SalvagedPackRecord(key, payload, expectedCrc, true));
                            off += 23 + rawLen + 8;
                            continue;
                        }
                    }
                }
            }
        }
        if (!found.isEmpty()) {
            return found;
        }
        // Pass 2: Legacy v1 headerless NBT boundary scan
        for (int off = 0; off + 20 <= bundle.length; off++) {
            int rawLen = ((bundle[off + 8] & 0xFF) << 24)
                    | ((bundle[off + 9] & 0xFF) << 16)
                    | ((bundle[off + 10] & 0xFF) << 8)
                    | (bundle[off + 11] & 0xFF);
            if (rawLen >= 16 && rawLen <= 4 * 1024 * 1024 && off + 16 + rawLen <= bundle.length) {
                if (looksLikeUncompressedCompoundNbt(bundle, off + 16)) {
                    long key = (((long) bundle[off] & 0xFFL) << 56)
                            | (((long) bundle[off + 1] & 0xFFL) << 48)
                            | (((long) bundle[off + 2] & 0xFFL) << 40)
                            | (((long) bundle[off + 3] & 0xFFL) << 32)
                            | (((long) bundle[off + 4] & 0xFFL) << 24)
                            | (((long) bundle[off + 5] & 0xFFL) << 16)
                            | (((long) bundle[off + 6] & 0xFFL) << 8)
                            | ((long) bundle[off + 7] & 0xFFL);
                    int expectedCrc = ((bundle[off + 12] & 0xFF) << 24)
                            | ((bundle[off + 13] & 0xFF) << 16)
                            | ((bundle[off + 14] & 0xFF) << 8)
                            | (bundle[off + 15] & 0xFF);
                    byte[] payload = new byte[rawLen];
                    System.arraycopy(bundle, off + 16, payload, 0, rawLen);
                    CRC32 crc = new CRC32();
                    crc.update(payload);
                    boolean ok = ((int) crc.getValue()) == expectedCrc;
                    if (ok) {
                        found.add(new SalvagedPackRecord(key, payload, expectedCrc, true));
                        off += 15 + rawLen;
                    }
                }
            }
        }
        return found;
    }

    public enum CodecKind {
        ZSTD,
        ZLIB,
        GZIP,
        RAW_NBT,
        UNKNOWN
    }

    public record CarveResult(
            boolean fullSuccess,
            boolean partialSalvaged,
            CodecKind codec,
            int frameOffset,
            int framesRecovered,
            byte[] data,
            String diagnostics
    ) {
        public boolean hasUsableData() {
            return data != null && data.length > 0;
        }
    }

    public record SalvagedPackRecord(
            long chunkKey,
            byte[] payload,
            int expectedCrc,
            boolean crcValid
    ) {
    }
}
