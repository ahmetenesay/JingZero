package net.chiretallyn.jing_zero.world.storage;

import net.chiretallyn.jing_zero.core.annotations.CoreSubsystem;
import net.chiretallyn.jing_zero.core.annotations.WorkerThreadSafe;
import net.chiretallyn.jing_zero.core.exceptions.ChunkCorruptionException;
import net.chiretallyn.jing_zero.core.exceptions.ChunkStorageException;
import net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge;
import net.chiretallyn.jing_zero.repair.ChunkSpatialAiReconstructor;
import net.chiretallyn.jing_zero.repair.DataRepairAiCoordinator;
import net.chiretallyn.jing_zero.repair.ZstdBitstreamCarver;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig;
import net.chiretallyn.ktx.annotations.ZstdLevel;
import net.chiretallyn.zstd.Zstd;
import net.chiretallyn.zstd.ZstdLoader;
import net.chiretallyn.zstd.annotations.ZstdCompressionLevel;
import net.chiretallyn.zstd.annotations.ZstdSolidArchive;
import net.chiretallyn.zstd.exceptions.ZstdCompressionException;
import net.chiretallyn.zstd.exceptions.ZstdDecompressionException;
import net.chiretallyn.zstd.exceptions.ZstdException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.zip.CRC32;

/**
 * <h1>SqliteWalChunkStorage</h1>
 * High-Concurrency SQLite WAL + Zstandard (1..22) Chunk Storage Engine replacing legacy Anvil ({@code .mca}).
 * <p>
 * Architecture:
 * <ul>
 *   <li><b>Live Runtime Storage ({@code chunks.sqlite} + {@code -wal} + {@code -shm}):</b>
 *       Every chunk {@code (cx, cz)} is compressed independently via Zstd (level 1..22 from {@link JZVideoConfig})
 *       and stored as an independent CRC32-verified block row in a single {@code WITHOUT ROWID} SQLite WAL file.
 *       Eliminates Anvil's 32x32 region lock contention (Amdahl bottleneck), enables parallel compression/reads
 *       with sequential WAL I/O, and isolates corruption strictly to the single affected chunk.</li>
 *   <li><b>Bulk Final-Pack on Save &amp; Quit ({@link #close()}):</b>
 *       Checkpoints WAL, streams all independent chunk blocks into a single solid Zstd archive
 *       ({@code chunks.jzpack}) for maximum cross-chunk compression ratio, and cleans up working SQLite WAL files.</li>
 *   <li><b>Automatic Unpack on World Open:</b>
 *       When re-entering a world, unpacks {@code chunks.jzpack} back into live {@code chunks.sqlite} WAL so chunks
 *       are once again processed independently at full parallel speed.</li>
 * </ul>
 */
@CoreSubsystem("chunk-storage-sqlite-wal")
@ZstdSolidArchive(extension = ".jzpack")
@ZstdLevel(min = 1, max = 22, defaultLevel = 3)
public final class SqliteWalChunkStorage implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-ChunkStorage");

    public static final String SQLITE_FILE_NAME = "chunks.sqlite";
    public static final String FINAL_PACK_FILE_NAME = "chunks.jzpack";
    private static final int PACK_MAGIC = 0x4A5A504B; // "JZPK"
    public static final long FORENSIC_HEAD_MAGIC = 0x4A5A434800000000L; // "JZCH" << 32
    public static final long FORENSIC_TAIL_MAGIC = 0x4A5A435400000000L; // "JZCT" << 32
    private static final int PACK_VERSION_LEGACY = 1;
    private static final int PACK_VERSION = 2; // v2: Option A Solid L22 --ultra --long=29 + Forensic XOR Head/Tail markers

    public static long computeForensicHead(long chunkKey) {
        return FORENSIC_HEAD_MAGIC ^ chunkKey;
    }

    public static long computeForensicTail(long chunkKey, int crc32) {
        return FORENSIC_TAIL_MAGIC ^ chunkKey ^ (crc32 & 0xFFFFFFFFL);
    }

    static {
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            LOGGER.warn("[SqliteWalChunkStorage] SQLite JDBC driver class not preloaded: {}", e.getMessage());
        }
    }

    private final Path folder;
    private final Path sqlitePath;
    private final Path packPath;
    private final boolean syncMode;
    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock();

    private Connection connection;
    private PreparedStatement stmtRead;
    private PreparedStatement stmtUpsert;
    private PreparedStatement stmtDelete;
    private volatile boolean closed = false;

    // Lock-free SQLite WAL concurrent multi-reader pool (zero read contention across TBB IO workers!)
    private static final int PREFETCH_CACHE_MAX_ENTRIES = 512;
    private static final ThreadLocal<CRC32> TL_CRC32 = ThreadLocal.withInitial(CRC32::new);
    private final Set<ReadSession> activeReadSessions = ConcurrentHashMap.newKeySet();
    private final ThreadLocal<ReadSession> threadReadSession = new ThreadLocal<>();
    private final ConcurrentHashMap<Long, CompoundTag> prefetchCache = new ConcurrentHashMap<>(256);
    private final Set<Long> prefetchInFlight = ConcurrentHashMap.newKeySet();

    public static int computeCrc32(byte[] data) {
        CRC32 crc = TL_CRC32.get();
        crc.reset();
        crc.update(data);
        return (int) crc.getValue();
    }

    public SqliteWalChunkStorage(Path folder, boolean syncMode) throws IOException {
        this.folder = folder;
        this.syncMode = syncMode;
        this.sqlitePath = folder.resolve(SQLITE_FILE_NAME);
        this.packPath = folder.resolve(FINAL_PACK_FILE_NAME);

        Files.createDirectories(folder);
        openDatabase();

        if (Files.isRegularFile(packPath)) {
            try {
                unpackFinalArchiveIntoWal();
            } catch (Throwable t) {
                closed = true;
                closeJdbcQuietly();
                throw t;
            }
        }
    }

    private void openDatabase() throws IOException {
        try {
            String jdbcUrl = "jdbc:sqlite:" + sqlitePath.toAbsolutePath();
            this.connection = org.sqlite.JDBC.createConnection(jdbcUrl, new java.util.Properties());
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA page_size = 8192");
                st.execute("PRAGMA journal_mode = WAL");
                st.execute(syncMode ? "PRAGMA synchronous = FULL" : "PRAGMA synchronous = NORMAL");
                st.execute("PRAGMA temp_store = MEMORY");
                st.execute("PRAGMA cache_size = -16384");
                st.execute("PRAGMA mmap_size = 268435456");
                st.execute("PRAGMA busy_timeout = 5000");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS chunks (
                            chunk_key  INTEGER PRIMARY KEY NOT NULL,
                            payload    BLOB NOT NULL,
                            raw_len    INTEGER NOT NULL,
                            crc32      INTEGER NOT NULL,
                            zstd_lvl   INTEGER NOT NULL,
                            updated_ms INTEGER NOT NULL
                        ) WITHOUT ROWID
                        """);
            }
            this.stmtRead = connection.prepareStatement(
                    "SELECT payload, raw_len, crc32 FROM chunks WHERE chunk_key = ?");
            this.stmtUpsert = connection.prepareStatement(
                    "INSERT OR REPLACE INTO chunks(chunk_key, payload, raw_len, crc32, zstd_lvl, updated_ms) VALUES (?, ?, ?, ?, ?, ?)");
            this.stmtDelete = connection.prepareStatement(
                    "DELETE FROM chunks WHERE chunk_key = ?");
        } catch (SQLException e) {
            throw new IOException("Failed opening SQLite WAL chunk storage at " + sqlitePath,
                    new ChunkStorageException("SQLite WAL open failed", e));
        }
    }

    public static long packChunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public static int unpackChunkX(long key) {
        return (int) (key >> 32);
    }

    public static int unpackChunkZ(long key) {
        return (int) key;
    }

    public Path getSqlitePath() {
        return sqlitePath;
    }

    public Path getPackPath() {
        return packPath;
    }

    /**
     * Fast real-time Zstd level (capped at 3) for live SQLite WAL chunk writes &amp; world-open unpacking.
     * Prevents Zstd level-22 (--ultra) from burning 46s+ of CPU &amp; 140ms chunk-save stalls during gameplay,
     * while Save &amp; Quit {@link #closeAndFinalPack(int)} still packs the final archive at full configured level!
     */
    public static int getLiveWalZstdLevel() {
        return Math.min(3, getConfiguredZstdLevel());
    }

    @WorkerThreadSafe
    public void writeRawChunk(int chunkX, int chunkZ, byte[] rawNbtBytes, @ZstdCompressionLevel int zstdLevel) throws IOException {
        if (closed) {
            throw new IOException("SqliteWalChunkStorage already closed: " + sqlitePath);
        }
        long key = packChunkKey(chunkX, chunkZ);
        prefetchCache.remove(key);
        if (rawNbtBytes == null) {
            rwLock.writeLock().lock();
            try {
                stmtDelete.setLong(1, key);
                stmtDelete.executeUpdate();
            } catch (SQLException e) {
                throw new IOException("Failed deleting chunk (" + chunkX + "," + chunkZ + ")",
                        new ChunkStorageException("Chunk delete failed", e));
            } finally {
                rwLock.writeLock().unlock();
            }
            return;
        }

        // Compress & checksum OFF-LOCK (eliminates Amdahl serial bottleneck across parallel chunk worker threads)
        int lvl = clampZstdLevel(zstdLevel);
        int crc = computeCrc32(rawNbtBytes);
        byte[] compressed = zstdCompress(rawNbtBytes, lvl);
        long now = System.currentTimeMillis();

        rwLock.writeLock().lock();
        try {
            stmtUpsert.setLong(1, key);
            stmtUpsert.setBytes(2, compressed);
            stmtUpsert.setInt(3, rawNbtBytes.length);
            stmtUpsert.setInt(4, crc);
            stmtUpsert.setInt(5, lvl);
            stmtUpsert.setLong(6, now);
            stmtUpsert.executeUpdate();
        } catch (SQLException e) {
            throw new IOException("Failed writing chunk (" + chunkX + "," + chunkZ + ") to SQLite WAL",
                    new ChunkStorageException("Chunk write failed", e));
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * Acquires or opens a dedicated per-thread read-only SQLite WAL connection so TBB IO workers
     * read concurrently from memory-mapped WAL pages with zero cross-thread lock serialization.
     */
    private ReadSession getOrOpenReadSession() {
        ReadSession s = threadReadSession.get();
        if (s != null && !s.closed) {
            return s;
        }
        if (closed) {
            return null;
        }
        try {
            String jdbcUrl = "jdbc:sqlite:" + sqlitePath.toAbsolutePath();
            java.util.Properties props = new java.util.Properties();
            // SQLITE_OPEN_READONLY (1) enables concurrent non-blocking WAL snapshots
            props.setProperty("open_mode", "1");
            Connection rConn = org.sqlite.JDBC.createConnection(jdbcUrl, props);
            try (Statement st = rConn.createStatement()) {
                st.execute("PRAGMA query_only = ON");
                st.execute("PRAGMA temp_store = MEMORY");
                st.execute("PRAGMA cache_size = -8192");
                st.execute("PRAGMA mmap_size = 268435456");
                st.execute("PRAGMA busy_timeout = 5000");
            }
            PreparedStatement ps = rConn.prepareStatement(
                    "SELECT payload, raw_len, crc32 FROM chunks WHERE chunk_key = ?");
            ReadSession created = new ReadSession(rConn, ps);
            if (closed) {
                created.close();
                return null;
            }
            activeReadSessions.add(created);
            threadReadSession.set(created);
            return created;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Reads and decompresses a single independent chunk block from SQLite WAL, verifying its CRC32 checksum.
     * Uses per-thread read-only WAL connections for lock-free parallel TBB IO throughput.
     * If this single chunk is corrupted, throws {@link ChunkCorruptionException} without affecting any other chunk.
     *
     * @return raw uncompressed NBT bytes, or {@code null} if the chunk is absent
     */
    @WorkerThreadSafe
    public byte[] readRawChunk(int chunkX, int chunkZ) throws IOException {
        if (closed) {
            throw new IOException("SqliteWalChunkStorage already closed: " + sqlitePath);
        }
        long key = packChunkKey(chunkX, chunkZ);
        byte[] compressed;
        int rawLen;
        int expectedCrc;

        rwLock.readLock().lock();
        try {
            if (closed) {
                throw new IOException("SqliteWalChunkStorage already closed: " + sqlitePath);
            }
            ReadSession reader = getOrOpenReadSession();
            if (reader != null && !reader.closed) {
                reader.stmtRead.setLong(1, key);
                try (ResultSet rs = reader.stmtRead.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    compressed = rs.getBytes(1);
                    rawLen = rs.getInt(2);
                    expectedCrc = rs.getInt(3);
                }
            } else {
                synchronized (stmtRead) {
                    stmtRead.setLong(1, key);
                    try (ResultSet rs = stmtRead.executeQuery()) {
                        if (!rs.next()) {
                            return null;
                        }
                        compressed = rs.getBytes(1);
                        rawLen = rs.getInt(2);
                        expectedCrc = rs.getInt(3);
                    }
                }
            }
        } catch (SQLException e) {
            throw new IOException("Failed reading chunk (" + chunkX + "," + chunkZ + ") from SQLite WAL",
                    new ChunkStorageException("Chunk read failed", e));
        } finally {
            rwLock.readLock().unlock();
        }

        if (compressed == null || rawLen < 0) {
            throw new ChunkCorruptionException("Null/invalid chunk blob at (" + chunkX + "," + chunkZ + ")");
        }

        // Decompress & verify CRC32 OFF-LOCK — any frame/CRC failure is isolated to this single chunk
        final byte[] raw;
        try {
            raw = zstdDecompress(compressed, rawLen);
        } catch (RuntimeException ex) {
            throw new ChunkCorruptionException(
                    "Corrupted Zstd payload for isolated chunk (" + chunkX + "," + chunkZ + "): " + ex.getMessage(), ex);
        }
        int actualCrc = computeCrc32(raw);
        if (actualCrc != expectedCrc) {
            throw new ChunkCorruptionException(
                    "CRC32 mismatch for isolated chunk (" + chunkX + "," + chunkZ + "): expected="
                            + Integer.toHexString(expectedCrc) + " actual=" + Integer.toHexString(actualCrc));
        }
        return raw;
    }

    /**
     * Compresses {@code raw} using JingZero Panama FFM {@link UniversalNativeFastBridge} (reusable thread-local
     * {@code ZSTD_CCtx} with frame XXH32 checksum enabled &amp; Tier 6 critical fast-path for &le; 256 KB),
     * falling back to direct jextract {@link Zstd} binding if needed.
     */
    public static byte[] zstdCompress(byte[] raw, @ZstdCompressionLevel int level) {
        int lvl = clampZstdLevel(level);
        if (!ZstdLoader.isAvailable()) {
            throw new ZstdCompressionException("Zstd native library is not available for compression");
        }
        byte[] fastOut = UniversalNativeFastBridge.zstdCompressVerified(raw, lvl);
        if (fastOut != null) {
            return fastOut;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long bound = Zstd.ZSTD_compressBound(raw.length);
            MemorySegment srcSeg = arena.allocate(Math.max(1L, raw.length));
            if (raw.length > 0) {
                MemorySegment.copy(MemorySegment.ofArray(raw), 0L, srcSeg, 0L, raw.length);
            }
            MemorySegment dstSeg = arena.allocate(Math.max(16L, bound));
            long written = Zstd.ZSTD_compress(dstSeg, bound, srcSeg, raw.length, lvl);
            if (Zstd.ZSTD_isError(written) != 0) {
                ZstdException.checkNativeResult(written, "ZSTD_compress(level=" + lvl + ")");
                throw new ZstdCompressionException("Panama ZSTD_compress failed: code=" + written);
            }
            byte[] out = new byte[(int) written];
            MemorySegment.copy(dstSeg, ValueLayout.JAVA_BYTE, 0L, out, 0, (int) written);
            return out;
        }
    }

    /**
     * Decompresses {@code compressed} using JingZero Panama FFM {@link UniversalNativeFastBridge}
     * (reusable {@code ZSTD_DCtx}, frame magic validation, content-size check, and native XXH32 verification).
     */
    public static byte[] zstdDecompress(byte[] compressed, int expectedRawLen) {
        if (expectedRawLen == 0) {
            return new byte[0];
        }
        if (compressed == null || compressed.length < 4 || !ZstdBitstreamCarver.hasZstdMagicAt(compressed, 0)) {
            throw new ZstdDecompressionException("Invalid or missing Zstd frame magic header (expected 0xFD2FB528)");
        }
        if (!ZstdLoader.isAvailable()) {
            throw new ZstdDecompressionException("Zstd native library is not available for decompression");
        }
        try {
            byte[] fast = UniversalNativeFastBridge.zstdDecompressVerified(compressed, expectedRawLen);
            if (fast != null) {
                return fast;
            }
        } catch (IllegalStateException badFrame) {
            throw new ZstdDecompressionException(badFrame.getMessage(), badFrame);
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment srcSeg = arena.allocate(Math.max(1L, compressed.length));
            MemorySegment.copy(MemorySegment.ofArray(compressed), 0L, srcSeg, 0L, compressed.length);
            MemorySegment dstSeg = arena.allocate(expectedRawLen);
            MemorySegment dctx = Zstd.ZSTD_createDCtx();
            long decomp;
            if (dctx != null && !dctx.equals(MemorySegment.NULL)) {
                try {
                    Zstd.ZSTD_DCtx_setParameter(dctx, Zstd.ZSTD_d_windowLogMax(), UniversalNativeFastBridge.ZSTD_ULTRA_LONG_WINDOW_LOG);
                    decomp = Zstd.ZSTD_decompressDCtx(dctx, dstSeg, expectedRawLen, srcSeg, compressed.length);
                } finally {
                    Zstd.ZSTD_freeDCtx(dctx);
                }
            } else {
                decomp = Zstd.ZSTD_decompress(dstSeg, expectedRawLen, srcSeg, compressed.length);
            }
            if (Zstd.ZSTD_isError(decomp) != 0 || decomp != expectedRawLen) {
                throw new ZstdDecompressionException(
                        "Panama ZSTD_decompress failed: result=" + decomp + " expected=" + expectedRawLen);
            }
            byte[] out = new byte[expectedRawLen];
            MemorySegment.copy(dstSeg, ValueLayout.JAVA_BYTE, 0L, out, 0, expectedRawLen);
            return out;
        }
    }

    /**
     * Compresses the final solid world bundle using Zstd {@code --ultra --long=29} (512 MB window + LDM)
     * when {@code level >= 19} (e.g. Level 22 Save &amp; Quit archiving), or standard verified Zstd for lower levels.
     */
    public static byte[] zstdCompressFinalSolid(byte[] raw, @ZstdCompressionLevel int level) {
        int lvl = clampZstdLevel(level);
        if (!ZstdLoader.isAvailable()) {
            throw new ZstdCompressionException("Zstd native library is not available for final solid compression");
        }
        if (lvl >= 19) {
            byte[] ultraOut = UniversalNativeFastBridge.zstdCompressUltraLong29(raw, lvl);
            if (ultraOut != null) {
                return ultraOut;
            }
        }
        return zstdCompress(raw, lvl);
    }

    private static void verifyFinalPackHeaderAndFrame(Path packFile, int expectedRawLen, int expectedCompLen)
            throws IOException {
        byte[] headerAndPrefix = Files.readAllBytes(packFile);
        if (headerAndPrefix.length < 28) {
            throw new ChunkStorageException("Final pack verification failed (file truncated)");
        }
        try (DataInputStream din = new DataInputStream(new ByteArrayInputStream(headerAndPrefix))) {
            int magic = din.readInt();
            int ver = din.readInt();
            if (magic != PACK_MAGIC || (ver != PACK_VERSION && ver != PACK_VERSION_LEGACY)) {
                throw new ChunkStorageException("Final pack verification failed (bad magic/version)");
            }
            din.readInt(); // lvl
            int rawLen = din.readInt();
            din.readInt(); // crc
            int compLen = din.readInt();
            if (rawLen != expectedRawLen || compLen != expectedCompLen || headerAndPrefix.length != 24 + compLen) {
                throw new ChunkStorageException("Final pack verification failed (size mismatch)");
            }
        }
        if (!ZstdBitstreamCarver.hasZstdMagicAt(headerAndPrefix, 24)) {
            throw new ChunkStorageException("Final pack verification failed (missing Zstd frame magic at offset 24)");
        }
        if (UniversalNativeFastBridge.isZstdFastAvailable()) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment seg = arena.allocate(expectedCompLen);
                MemorySegment.copy(headerAndPrefix, 24, seg, ValueLayout.JAVA_BYTE, 0L, expectedCompLen);
                long frameBytes = UniversalNativeFastBridge.zstdFindFrameCompressedSize(seg.address(), expectedCompLen);
                long contentBytes = UniversalNativeFastBridge.zstdGetFrameContentSize(seg.address(), expectedCompLen);
                if (frameBytes != expectedCompLen || contentBytes != expectedRawLen) {
                    throw new ChunkStorageException("Final pack frame audit mismatch: frameBytes="
                            + frameBytes + " expected=" + expectedCompLen
                            + ", contentBytes=" + contentBytes + " expected=" + expectedRawLen);
                }
            }
        }
    }

    public int countChunks() throws IOException {
        if (closed) return 0;
        rwLock.readLock().lock();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM chunks")) {
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) {
            throw new IOException("Failed counting chunks", e);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * Flushes pending WAL frames cleanly via passive checkpoint without blocking readers.
     */
    public void flush() throws IOException {
        if (closed) return;
        rwLock.writeLock().lock();
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA wal_checkpoint(PASSIVE)");
        } catch (SQLException e) {
            throw new IOException("Failed flushing SQLite WAL checkpoint", e);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * Save &amp; Quit lifecycle: checkpoints WAL, performs solid bulk final-packing of all chunks into
     * a single Zstd-compressed archive ({@code chunks.jzpack}), closes SQLite, and removes working WAL files.
     */
    @Override
    public void close() throws IOException {
        if (isSupercompressionEnabled()) {
            closeAndFinalPack(getConfiguredZstdLevel());
        } else {
            closeWithoutFinalPack();
        }
    }

    public void closeWithoutFinalPack() throws IOException {
        rwLock.writeLock().lock();
        try {
            if (closed) return;
            closed = true;
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
            } catch (SQLException e) {
                LOGGER.warn("[SqliteWalChunkStorage] WAL truncate checkpoint failed on close: {}", e.getMessage());
            } finally {
                closeJdbcQuietly();
            }
            // Ensure stale chunks.jzpack does not override the live SQLite database on next open
            deleteQuietly(packPath);
            LOGGER.info("[SqliteWalChunkStorage] Closed SQLite WAL storage without final .jzpack supercompression ({}).",
                    sqlitePath.getFileName());
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * Reads a chunk cleanly; if its Zstd frame or CRC32 is corrupted, invokes JingZero's 4-Stage
     * {@link DataRepairAiCoordinator} using intact neighbor chunks and self-heals the repaired row in WAL.
     */
    @WorkerThreadSafe
    public byte[] readRawChunkRecovered(int chunkX, int chunkZ) throws IOException {
        try {
            return readRawChunk(chunkX, chunkZ);
        } catch (ChunkCorruptionException corrupt) {
            RawBlobMeta rawRow = readRawBlobMeta(chunkX, chunkZ);
            byte[] damagedPayload = (rawRow != null) ? rawRow.compressed : new byte[0];
            int rawLenHint = (rawRow != null) ? rawRow.rawLen : 0;

            DataRepairAiCoordinator.RecoveryOutcome outcome = DataRepairAiCoordinator.getInstance()
                    .recoverCorruptedChunk(
                            chunkX, chunkZ, damagedPayload, rawLenHint,
                            folder, corrupt.getMessage(),
                            this::sampleIntactNeighborTag);
            if (outcome.recovered() && outcome.serializedNbt() != null) {
                try {
                    writeRawChunk(chunkX, chunkZ, outcome.serializedNbt());
                } catch (IOException writeErr) {
                    LOGGER.warn("[SqliteWalChunkStorage] Self-heal writeback failed for ({},{}): {}",
                            chunkX, chunkZ, writeErr.getMessage());
                }
                return outcome.serializedNbt();
            }
            throw corrupt;
        }
    }

    /**
     * Loads a neighboring intact chunk as parsed NBT without triggering recursive repair.
     */
    @WorkerThreadSafe
    public CompoundTag sampleIntactNeighborTag(int neighborX, int neighborZ) {
        try {
            byte[] raw = readRawChunk(neighborX, neighborZ);
            if (raw == null || raw.length == 0) {
                return null;
            }
            try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(raw))) {
                CompoundTag tag = NbtIo.read(dis);
                if (tag != null) {
                    NaNForbidEngine.sanitizeCompoundTag(tag);
                }
                return tag;
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Non-blocking O(1) lookup of a chunk already prefetched &amp; NBT-decoded on TBB IO workers.
     */
    @WorkerThreadSafe
    public CompoundTag pollPrefetchedChunk(int chunkX, int chunkZ) {
        return prefetchCache.remove(packChunkKey(chunkX, chunkZ));
    }

    /**
     * Dispatches asynchronous parallel SQLite WAL read + Zstd decompression + NBT decoding
     * onto Intel oneTBB {@code IO_ARENA} for a batch of upcoming chunk coordinates.
     */
    @WorkerThreadSafe
    public void prefetchChunksParallel(long[] chunkKeys) {
        if (closed || chunkKeys == null || chunkKeys.length == 0) {
            return;
        }
        if (!JZWorkStrategyConfig.getInstance().tbbParallelChunkLoading) {
            return;
        }
        if (prefetchCache.size() >= PREFETCH_CACHE_MAX_ENTRIES) {
            return;
        }
        var ioExec = TbbThreadingBridge.getIoExecutor();
        for (long key : chunkKeys) {
            if (prefetchCache.containsKey(key) || !prefetchInFlight.add(key)) {
                continue;
            }
            final int cx = unpackChunkX(key);
            final int cz = unpackChunkZ(key);
            ioExec.execute(() -> {
                try {
                    if (closed || prefetchCache.size() >= PREFETCH_CACHE_MAX_ENTRIES) {
                        return;
                    }
                    byte[] raw = readRawChunkRecovered(cx, cz);
                    if (raw != null && raw.length > 0) {
                        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(raw))) {
                            CompoundTag tag = NbtIo.read(dis);
                            if (tag != null) {
                                NaNForbidEngine.sanitizeCompoundTag(tag);
                                if (!closed && prefetchCache.size() < PREFETCH_CACHE_MAX_ENTRIES) {
                                    prefetchCache.put(key, tag);
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    prefetchInFlight.remove(key);
                }
            });
        }
    }

    private void closeJdbcQuietly() {
        prefetchCache.clear();
        prefetchInFlight.clear();
        for (ReadSession rs : activeReadSessions) {
            if (rs != null) {
                rs.close();
            }
        }
        activeReadSessions.clear();
        try {
            threadReadSession.remove();
        } catch (Throwable ignored) {
        }
        try {
            if (connection != null && !connection.isClosed()) {
                try (Statement st = connection.createStatement()) {
                    st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                } catch (SQLException ignored) {}
            }
        } catch (SQLException ignored) {}
        closeStmtQuietly(stmtRead);
        closeStmtQuietly(stmtUpsert);
        closeStmtQuietly(stmtDelete);
        stmtRead = null;
        stmtUpsert = null;
        stmtDelete = null;
        if (connection != null) {
            try { connection.close(); } catch (SQLException ignored) {}
            connection = null;
        }
    }

    private static void closeStmtQuietly(PreparedStatement ps) {
        if (ps != null) {
            try { ps.close(); } catch (SQLException ignored) {}
        }
    }

    private static void deleteQuietly(Path p) {
        try { Files.deleteIfExists(p); } catch (IOException ignored) {}
    }

    public static boolean isSupercompressionEnabled() {
        try {
            return JZVideoConfig.getInstance().chunkSupercompressionEnabled;
        } catch (Throwable ignored) {
            return true;
        }
    }

    public static int getConfiguredZstdLevel() {
        try {
            return clampZstdLevel(JZVideoConfig.getInstance().chunkZstdLevel);
        } catch (Throwable ignored) {
            return 3;
        }
    }

    /**
     * Writes an independent Zstd-compressed, CRC32-verified chunk payload into the SQLite WAL store.
     * Compression happens outside the write lock for maximum multi-core throughput!
     */
    @WorkerThreadSafe
    public void writeRawChunk(int chunkX, int chunkZ, byte[] rawNbtBytes) throws IOException {
        writeRawChunk(chunkX, chunkZ, rawNbtBytes, getLiveWalZstdLevel());
    }

    public static int clampZstdLevel(int level) {
        return Math.max(1, Math.min(22, level));
    }

    private static final class ReadSession implements AutoCloseable {
        final Connection conn;
        final PreparedStatement stmtRead;
        volatile boolean closed = false;

        ReadSession(Connection conn, PreparedStatement stmtRead) {
            this.conn = conn;
            this.stmtRead = stmtRead;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            closeStmtQuietly(stmtRead);
            try {
                if (conn != null) conn.close();
            } catch (SQLException ignored) {
            }
        }
    }

    private RawBlobMeta readRawBlobMeta(int chunkX, int chunkZ) throws IOException {
        if (closed) return null;
        long key = packChunkKey(chunkX, chunkZ);
        rwLock.readLock().lock();
        try {
            synchronized (stmtRead) {
                stmtRead.setLong(1, key);
                try (ResultSet rs = stmtRead.executeQuery()) {
                    if (!rs.next()) return null;
                    return new RawBlobMeta(rs.getBytes(1), rs.getInt(2), rs.getInt(3));
                }
            }
        } catch (SQLException e) {
            return null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void closeAndFinalPack(@ZstdCompressionLevel int finalZstdLevel) throws IOException {
        rwLock.writeLock().lock();
        try {
            if (closed) return;
            closed = true;

            int lvl = clampZstdLevel(finalZstdLevel);
            boolean packed = false;
            int chunkCount = 0;

            try {
                // 1. Read all independent chunks & assemble a single solid uncompressed bundle for cross-chunk Zstd ratio
                List<RawChunkRecord> records = new ArrayList<>();
                try (Statement st = connection.createStatement();
                     ResultSet rs = st.executeQuery("SELECT chunk_key, payload, raw_len, crc32 FROM chunks ORDER BY chunk_key ASC")) {
                    while (rs.next()) {
                        long key = rs.getLong(1);
                        byte[] comp = rs.getBytes(2);
                        int rawLen = rs.getInt(3);
                        int crc = rs.getInt(4);
                        try {
                            byte[] raw = zstdDecompress(comp, rawLen);
                            if (computeCrc32(raw) == crc) {
                                records.add(new RawChunkRecord(key, raw, crc));
                            } else {
                                int cx = unpackChunkX(key);
                                int cz = unpackChunkZ(key);
                                DataRepairAiCoordinator.RecoveryOutcome rec = DataRepairAiCoordinator.getInstance()
                                        .recoverCorruptedChunk(cx, cz, comp, rawLen, folder, "CRC mismatch during final pack", null);
                                if (rec.recovered() && rec.serializedNbt() != null) {
                                    records.add(new RawChunkRecord(key, rec.serializedNbt(), computeCrc32(rec.serializedNbt())));
                                } else {
                                    LOGGER.warn("[SqliteWalChunkStorage] Quarantine+skip corrupt chunk ({},{}) during final pack.", cx, cz);
                                }
                            }
                        } catch (Throwable corrupt) {
                            int cx = unpackChunkX(key);
                            int cz = unpackChunkZ(key);
                            DataRepairAiCoordinator.RecoveryOutcome rec = DataRepairAiCoordinator.getInstance()
                                    .recoverCorruptedChunk(cx, cz, comp, rawLen, folder, corrupt.getMessage(), null);
                            if (rec.recovered() && rec.serializedNbt() != null) {
                                records.add(new RawChunkRecord(key, rec.serializedNbt(), computeCrc32(rec.serializedNbt())));
                            } else {
                                LOGGER.warn("[SqliteWalChunkStorage] Quarantined unrecoverable chunk ({},{}) during final pack: {}",
                                        cx, cz, corrupt.getMessage());
                            }
                        }
                    }
                }

                chunkCount = records.size();
                if (chunkCount > 0) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(4096, chunkCount * 4096));
                    try (DataOutputStream dos = new DataOutputStream(baos)) {
                        dos.writeInt(PACK_MAGIC);
                        dos.writeInt(PACK_VERSION);
                        dos.writeInt(chunkCount);
                        for (RawChunkRecord rec : records) {
                            // Option A Forensic XOR Framing: unique key/CRC-bound 64-bit Head & Tail markers
                            dos.writeLong(computeForensicHead(rec.key));
                            dos.writeLong(rec.key);
                            dos.writeInt(rec.rawBytes.length);
                            dos.writeInt(rec.crc32);
                            dos.write(rec.rawBytes);
                            dos.writeLong(computeForensicTail(rec.key, rec.crc32));
                        }
                    }
                    byte[] solidBundle = baos.toByteArray();
                    int solidBundleCrc = computeCrc32(solidBundle);
                    byte[] solidCompressed = zstdCompressFinalSolid(solidBundle, lvl);

                    Path tmpPack = folder.resolve(FINAL_PACK_FILE_NAME + ".tmp");
                    try {
                        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(tmpPack))) {
                            out.writeInt(PACK_MAGIC);
                            out.writeInt(PACK_VERSION);
                            out.writeInt(lvl);
                            out.writeInt(solidBundle.length);
                            out.writeInt(solidBundleCrc);
                            out.writeInt(solidCompressed.length);
                            out.write(solidCompressed);
                        }
                        try {
                            Files.move(tmpPack, packPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                        } catch (java.nio.file.AtomicMoveNotSupportedException | java.nio.file.AccessDeniedException moveEx) {
                            Files.move(tmpPack, packPath, StandardCopyOption.REPLACE_EXISTING);
                        }
                        verifyFinalPackHeaderAndFrame(packPath, solidBundle.length, solidCompressed.length);
                        packed = true;
                        LOGGER.info("[SqliteWalChunkStorage] Final-packed & verified {} chunks into {} (raw={} KB -> zstd-L{}={} KB).",
                                chunkCount, packPath.getFileName(),
                                solidBundle.length / 1024, lvl, solidCompressed.length / 1024);
                    } finally {
                        deleteQuietly(tmpPack);
                    }
                } else {
                    // Empty world: ensure no stale chunks.jzpack resurrects deleted chunks on next open
                    deleteQuietly(packPath);
                }
            } catch (Throwable t) {
                LOGGER.error("[SqliteWalChunkStorage] Final bulk-pack error (keeping live SQLite intact): {}", t.getMessage(), t);
            } finally {
                closeJdbcQuietly();
            }

            if (packed) {
                // Working WAL database safely archived into chunks.jzpack; remove live working files
                deleteQuietly(sqlitePath);
                deleteQuietly(folder.resolve(SQLITE_FILE_NAME + "-wal"));
                deleteQuietly(folder.resolve(SQLITE_FILE_NAME + "-shm"));
            }
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * Unpacks the solid final-packed {@code chunks.jzpack} archive back into independent per-chunk rows
     * inside the live SQLite WAL database on world open.
     */
    private void unpackFinalArchiveIntoWal() throws IOException {
        rwLock.writeLock().lock();
        try {
            byte[] fileBytes = Files.readAllBytes(packPath);
            if (fileBytes.length < 24) {
                throw new ChunkCorruptionException("Final pack too small: " + packPath);
            }

            int liveLevel = getLiveWalZstdLevel();
            long now = System.currentTimeMillis();
            boolean prevAutoCommit = connection.getAutoCommit();
            int restored = 0;

            try {
                byte[] solidBundle;
                int packLevel;
                try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(fileBytes))) {
                    int magic = in.readInt();
                    int ver = in.readInt();
                    if (magic != PACK_MAGIC || (ver != PACK_VERSION && ver != PACK_VERSION_LEGACY)) {
                        throw new ChunkCorruptionException("Invalid JZPK header in " + packPath);
                    }
                    packLevel = clampZstdLevel(in.readInt());
                    int rawBundleLen = in.readInt();
                    int expectedBundleCrc = in.readInt();
                    int compLen = in.readInt();
                    if (compLen <= 0 || compLen > fileBytes.length - 24 || rawBundleLen < 12) {
                        throw new ChunkCorruptionException("Corrupted JZPK length fields in " + packPath);
                    }
                    byte[] compBytes = in.readNBytes(compLen);
                    solidBundle = zstdDecompress(compBytes, rawBundleLen);
                    if (computeCrc32(solidBundle) != expectedBundleCrc) {
                        throw new ChunkCorruptionException("CRC32 mismatch unpacking " + packPath);
                    }
                }

                connection.setAutoCommit(false);
                try (DataInputStream bin = new DataInputStream(new ByteArrayInputStream(solidBundle))) {
                    int innerMagic = bin.readInt();
                    int innerVer = bin.readInt();
                    if (innerMagic != PACK_MAGIC || (innerVer != PACK_VERSION && innerVer != PACK_VERSION_LEGACY)) {
                        throw new ChunkCorruptionException("Invalid inner JZPK bundle header");
                    }
                    boolean hasForensicFraming = (innerVer == PACK_VERSION);
                    int count = bin.readInt();
                    for (int i = 0; i < count; i++) {
                        long headMarker = hasForensicFraming ? bin.readLong() : 0L;
                        long key = bin.readLong();
                        int rawLen = bin.readInt();
                        int expectedCrc = bin.readInt();
                        byte[] rawChunk = bin.readNBytes(rawLen);
                        long tailMarker = hasForensicFraming ? bin.readLong() : 0L;
                        boolean markersValid = !hasForensicFraming
                                || (headMarker == computeForensicHead(key)
                                && tailMarker == computeForensicTail(key, expectedCrc));
                        if (!markersValid || rawChunk.length != rawLen || computeCrc32(rawChunk) != expectedCrc) {
                            int cx = unpackChunkX(key);
                            int cz = unpackChunkZ(key);
                            DataRepairAiCoordinator.RecoveryOutcome rec = DataRepairAiCoordinator.getInstance()
                                    .recoverCorruptedChunk(cx, cz, rawChunk, rawLen, folder,
                                            "Corrupt chunk inside JZPK unpack", null);
                            if (!rec.recovered() || rec.serializedNbt() == null) {
                                LOGGER.warn("[SqliteWalChunkStorage] Quarantined corrupt chunk ({},{}) during unpack.", cx, cz);
                                continue;
                            }
                            rawChunk = rec.serializedNbt();
                            rawLen = rawChunk.length;
                            expectedCrc = computeCrc32(rawChunk);
                        }
                        byte[] compChunk = zstdCompress(rawChunk, liveLevel);
                        stmtUpsert.setLong(1, key);
                        stmtUpsert.setBytes(2, compChunk);
                        stmtUpsert.setInt(3, rawLen);
                        stmtUpsert.setInt(4, expectedCrc);
                        stmtUpsert.setInt(5, liveLevel);
                        stmtUpsert.setLong(6, now);
                        stmtUpsert.addBatch();
                        restored++;
                    }
                    stmtUpsert.executeBatch();
                    connection.commit();
                } catch (Throwable t) {
                    try {
                        connection.rollback();
                    } catch (SQLException ignored) {
                    }
                    throw t;
                } finally {
                    connection.setAutoCommit(prevAutoCommit);
                }

                deleteQuietly(packPath);
                LOGGER.info("[SqliteWalChunkStorage] Unpacked {} independent chunks from {} (packed-L{} -> live WAL L{}).",
                        restored, packPath.getFileName(), packLevel, liveLevel);
            } catch (Throwable packCorrupt) {
                // Emergency Forensic Salvage of damaged chunks.jzpack via ZstdBitstreamCarver
                ZstdBitstreamCarver.quarantineSnapshot(folder, "corrupt_jzpack", 0, 0, fileBytes, packCorrupt.getMessage());
                List<ZstdBitstreamCarver.SalvagedPackRecord> salvaged = ZstdBitstreamCarver.salvageDamagedJzpackRecords(fileBytes);
                if (salvaged.isEmpty()) {
                    if (packCorrupt instanceof ChunkCorruptionException cce) {
                        throw cce;
                    }
                    throw new IOException("Unrecoverable corrupt .jzpack archive: " + packCorrupt.getMessage(), packCorrupt);
                }
                connection.setAutoCommit(false);
                try {
                    for (ZstdBitstreamCarver.SalvagedPackRecord rec : salvaged) {
                        byte[] data = rec.payload();
                        if (!rec.crcValid()) {
                            int cx = unpackChunkX(rec.chunkKey());
                            int cz = unpackChunkZ(rec.chunkKey());
                            DataRepairAiCoordinator.RecoveryOutcome rep = DataRepairAiCoordinator.getInstance()
                                    .recoverCorruptedChunk(cx, cz, data, data.length, folder, "salvaged jzpack record CRC mismatch", null);
                            if (!rep.recovered() || rep.serializedNbt() == null) continue;
                            data = rep.serializedNbt();
                        }
                        byte[] compChunk = zstdCompress(data, liveLevel);
                        stmtUpsert.setLong(1, rec.chunkKey());
                        stmtUpsert.setBytes(2, compChunk);
                        stmtUpsert.setInt(3, data.length);
                        stmtUpsert.setInt(4, computeCrc32(data));
                        stmtUpsert.setInt(5, liveLevel);
                        stmtUpsert.setLong(6, now);
                        stmtUpsert.addBatch();
                        restored++;
                    }
                    stmtUpsert.executeBatch();
                    connection.commit();
                } catch (Throwable sqlErr) {
                    try {
                        connection.rollback();
                    } catch (SQLException ignored) {
                    }
                    throw new IOException("Salvage SQLite commit failed", sqlErr);
                } finally {
                    connection.setAutoCommit(prevAutoCommit);
                }
                deleteQuietly(packPath);
                LOGGER.warn("[SqliteWalChunkStorage] Forensic AI salvaged {} chunks from damaged {}: {}",
                        restored, packPath.getFileName(), packCorrupt.getMessage());
            }
        } catch (SQLException e) {
            throw new IOException("SQLite error unpacking final archive", e);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private record RawChunkRecord(long key, byte[] rawBytes, int crc32) {}

    private record RawBlobMeta(byte[] compressed, int rawLen, int crc32) {
    }
}
