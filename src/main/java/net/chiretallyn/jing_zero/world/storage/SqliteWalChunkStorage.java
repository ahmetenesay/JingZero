package net.chiretallyn.jing_zero.world.storage;

import net.chiretallyn.jing_zero.core.annotations.CoreSubsystem;
import net.chiretallyn.jing_zero.core.annotations.WorkerThreadSafe;
import net.chiretallyn.jing_zero.core.exceptions.ChunkCorruptionException;
import net.chiretallyn.jing_zero.core.exceptions.ChunkStorageException;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.ktx.annotations.ZstdLevel;
import net.chiretallyn.zstd.Zstd;
import net.chiretallyn.zstd.ZstdLoader;
import net.chiretallyn.zstd.annotations.ZstdCompressionLevel;
import net.chiretallyn.zstd.annotations.ZstdSolidArchive;
import net.chiretallyn.zstd.exceptions.ZstdCompressionException;
import net.chiretallyn.zstd.exceptions.ZstdDecompressionException;
import net.chiretallyn.zstd.exceptions.ZstdException;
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
    private static final int PACK_VERSION = 1;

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
                st.execute("PRAGMA mmap_size = 67108864");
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
     * Writes an independent Zstd-compressed, CRC32-verified chunk payload into the SQLite WAL store.
     * Compression happens outside the write lock for maximum multi-core throughput!
     */
    @WorkerThreadSafe
    public void writeRawChunk(int chunkX, int chunkZ, byte[] rawNbtBytes) throws IOException {
        writeRawChunk(chunkX, chunkZ, rawNbtBytes, getConfiguredZstdLevel());
    }

    @WorkerThreadSafe
    public void writeRawChunk(int chunkX, int chunkZ, byte[] rawNbtBytes, @ZstdCompressionLevel int zstdLevel) throws IOException {
        if (closed) {
            throw new IOException("SqliteWalChunkStorage already closed: " + sqlitePath);
        }
        long key = packChunkKey(chunkX, chunkZ);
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
     * Reads and decompresses a single independent chunk block from SQLite WAL, verifying its CRC32 checksum.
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
                                LOGGER.warn("[SqliteWalChunkStorage] Skipping corrupt chunk ({},{}) during final pack.",
                                        unpackChunkX(key), unpackChunkZ(key));
                            }
                        } catch (Throwable corrupt) {
                            LOGGER.warn("[SqliteWalChunkStorage] Isolated corrupt chunk ({},{}) skipped during final pack: {}",
                                    unpackChunkX(key), unpackChunkZ(key), corrupt.getMessage());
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
                            dos.writeLong(rec.key);
                            dos.writeInt(rec.rawBytes.length);
                            dos.writeInt(rec.crc32);
                            dos.write(rec.rawBytes);
                        }
                    }
                    byte[] solidBundle = baos.toByteArray();
                    byte[] solidCompressed = zstdCompress(solidBundle, lvl);

                    Path tmpPack = folder.resolve(FINAL_PACK_FILE_NAME + ".tmp");
                    try {
                        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(tmpPack))) {
                            out.writeInt(PACK_MAGIC);
                            out.writeInt(PACK_VERSION);
                            out.writeInt(lvl);
                            out.writeInt(solidBundle.length);
                            out.writeInt(computeCrc32(solidBundle));
                            out.writeInt(solidCompressed.length);
                            out.write(solidCompressed);
                        }
                        try {
                            Files.move(tmpPack, packPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                        } catch (java.nio.file.AtomicMoveNotSupportedException | java.nio.file.AccessDeniedException moveEx) {
                            Files.move(tmpPack, packPath, StandardCopyOption.REPLACE_EXISTING);
                        }
                        packed = true;
                        LOGGER.info("[SqliteWalChunkStorage] Final-packed {} chunks into {} (raw={} KB -> zstd-L{}={} KB).",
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

            byte[] solidBundle;
            int packLevel;
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(fileBytes))) {
                int magic = in.readInt();
                int ver = in.readInt();
                if (magic != PACK_MAGIC || ver != PACK_VERSION) {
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

            int liveLevel = getConfiguredZstdLevel();
            long now = System.currentTimeMillis();
            boolean prevAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            int restored = 0;
            try (DataInputStream bin = new DataInputStream(new ByteArrayInputStream(solidBundle))) {
                int innerMagic = bin.readInt();
                int innerVer = bin.readInt();
                if (innerMagic != PACK_MAGIC || innerVer != PACK_VERSION) {
                    throw new ChunkCorruptionException("Invalid inner JZPK bundle header");
                }
                int count = bin.readInt();
                for (int i = 0; i < count; i++) {
                    long key = bin.readLong();
                    int rawLen = bin.readInt();
                    int expectedCrc = bin.readInt();
                    byte[] rawChunk = bin.readNBytes(rawLen);
                    if (rawChunk.length != rawLen || computeCrc32(rawChunk) != expectedCrc) {
                        LOGGER.warn("[SqliteWalChunkStorage] Isolated corrupt chunk ({},{}) skipped during unpack.",
                                unpackChunkX(key), unpackChunkZ(key));
                        continue;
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
                try { connection.rollback(); } catch (SQLException ignored) {}
                throw new IOException("Failed unpacking final chunk archive into SQLite WAL", t);
            } finally {
                connection.setAutoCommit(prevAutoCommit);
            }

            deleteQuietly(packPath);
            LOGGER.info("[SqliteWalChunkStorage] Unpacked {} independent chunks from {} (packed-L{} -> live WAL L{}).",
                    restored, packPath.getFileName(), packLevel, liveLevel);
        } catch (SQLException e) {
            throw new IOException("SQLite error unpacking final archive", e);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private void closeJdbcQuietly() {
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

    public static int clampZstdLevel(int level) {
        return Math.max(1, Math.min(22, level));
    }

    public static int computeCrc32(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int) crc.getValue();
    }

    /**
     * Compresses {@code raw} using JingZero Panama FFM {@link Zstd} (libzstd 1.5.7).
     */
    public static byte[] zstdCompress(byte[] raw, @ZstdCompressionLevel int level) {
        int lvl = clampZstdLevel(level);
        if (!ZstdLoader.isAvailable()) {
            throw new ZstdCompressionException("Zstd native library is not available for compression");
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
     * Decompresses {@code compressed} using JingZero Panama FFM {@link Zstd} (libzstd 1.5.7).
     */
    public static byte[] zstdDecompress(byte[] compressed, int expectedRawLen) {
        if (expectedRawLen == 0) {
            return new byte[0];
        }
        if (!ZstdLoader.isAvailable()) {
            throw new ZstdDecompressionException("Zstd native library is not available for decompression");
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment srcSeg = arena.allocate(Math.max(1L, compressed.length));
            MemorySegment.copy(MemorySegment.ofArray(compressed), 0L, srcSeg, 0L, compressed.length);
            MemorySegment dstSeg = arena.allocate(expectedRawLen);
            long decomp = Zstd.ZSTD_decompress(dstSeg, expectedRawLen, srcSeg, compressed.length);
            if (Zstd.ZSTD_isError(decomp) != 0 || decomp != expectedRawLen) {
                throw new ZstdDecompressionException(
                        "Panama ZSTD_decompress failed: result=" + decomp + " expected=" + expectedRawLen);
            }
            byte[] out = new byte[expectedRawLen];
            MemorySegment.copy(dstSeg, ValueLayout.JAVA_BYTE, 0L, out, 0, expectedRawLen);
            return out;
        }
    }

    private record RawChunkRecord(long key, byte[] rawBytes, int crc32) {}
}
