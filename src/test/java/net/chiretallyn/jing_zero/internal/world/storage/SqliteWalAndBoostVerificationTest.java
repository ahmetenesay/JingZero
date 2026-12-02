package net.chiretallyn.jing_zero.internal.world.storage;

import net.chiretallyn.jing_zero.world.storage.*;

import net.chiretallyn.dlss.DLSS;
import net.chiretallyn.dlss.exceptions.DlssException;
import net.chiretallyn.dlss.exceptions.DlssFeatureUnsupportedException;
import net.chiretallyn.embree.EmbreeNative;
import net.chiretallyn.embree.exceptions.EmbreeException;
import net.chiretallyn.embree.exceptions.GeometryAllocationException;
import net.chiretallyn.jing_zero.annotations.ExecutionThread;
import net.chiretallyn.jing_zero.annotations.RenderThreadOnly;
import net.chiretallyn.jing_zero.annotations.RequiresArena;
import net.chiretallyn.jing_zero.annotations.SideRestricted;
import net.chiretallyn.jing_zero.annotations.TargetSide;
import net.chiretallyn.jing_zero.api.exceptions.ApiContractException;
import net.chiretallyn.jing_zero.api.exceptions.InvalidStateTransitionException;
import net.chiretallyn.jing_zero.core.JingZeroContractEnforcer;
import net.chiretallyn.jing_zero.core.annotations.CoreSubsystem;
import net.chiretallyn.jing_zero.core.exceptions.ChunkCorruptionException;
import net.chiretallyn.jing_zero.exceptions.AlignmentMismatchException;
import net.chiretallyn.jing_zero.exceptions.ArenaClosedException;
import net.chiretallyn.jing_zero.exceptions.SegmentBoundsException;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.shader.ShadercCompiler;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.chiretallyn.ktx.KTX;
import net.chiretallyn.ktx.exceptions.KtxException;
import net.chiretallyn.ktx.exceptions.KtxHeaderException;
import net.chiretallyn.ktx.exceptions.MipLevelException;
import net.chiretallyn.ktx.exceptions.TranscodeFailedException;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.exceptions.AudioDeviceException;
import net.chiretallyn.miniaudio.exceptions.DecoderInitException;
import net.chiretallyn.miniaudio.exceptions.MiniaudioException;
import net.chiretallyn.mkl.MKLNative;
import net.chiretallyn.mkl.exceptions.LayoutMismatchException;
import net.chiretallyn.mkl.exceptions.MatrixDimensionException;
import net.chiretallyn.mkl.exceptions.MklException;
import net.chiretallyn.mkl.exceptions.SingularMatrixException;
import net.chiretallyn.oidn.OIDNNative;
import net.chiretallyn.oidn.exceptions.OidnDeviceException;
import net.chiretallyn.oidn.exceptions.OidnException;
import net.chiretallyn.shaderc.Shaderc;
import net.chiretallyn.shaderc.exceptions.ShaderCompileException;
import net.chiretallyn.shaderc.exceptions.ShaderStageException;
import net.chiretallyn.shaderc.exceptions.SpirvLinkException;
import net.chiretallyn.skia.exceptions.SkiaException;
import net.chiretallyn.skia.exceptions.SurfaceCreationException;
import net.chiretallyn.tbb.exceptions.MallocPoolException;
import net.chiretallyn.tbb.exceptions.TaskArenaException;
import net.chiretallyn.tbb.exceptions.TbbException;
import net.chiretallyn.vkl.VKLNative;
import net.chiretallyn.vkl.exceptions.OpenVklException;
import net.chiretallyn.vkl.exceptions.VklFormatException;
import net.chiretallyn.vulkan.Vulkan;
import net.chiretallyn.vulkan.exceptions.DescriptorPoolException;
import net.chiretallyn.vulkan.exceptions.DeviceLostException;
import net.chiretallyn.vulkan.exceptions.SwapchainException;
import net.chiretallyn.vulkan.exceptions.VulkanException;
import net.chiretallyn.xess.XeSS;
import net.chiretallyn.xess.exceptions.XessBackendException;
import net.chiretallyn.xess.exceptions.XessException;
import net.chiretallyn.zstd.exceptions.ZstdException;
import net.chiretallyn.zstd.exceptions.ZstdLevelOutOfRangeException;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Deep verification suite for:
 * <ol>
 *   <li>SQLite WAL + Zstd (1..22) chunk storage, parallel I/O, corruption isolation, Save &amp; Quit bulk pack + re-open unpack</li>
 *   <li>Materialize PBR 0.5-neutral Edge, glass translucency flags, zero KTX2 RAM staging residency, base mip validation</li>
 *   <li>JZVideoConfig live shader &amp; storage settings</li>
 *   <li>All 14+ grouped native jextract Exceptions, Annotations, and JingZeroContractEnforcer runtime guards</li>
 * </ol>
 */
public class SqliteWalAndBoostVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    @RenderThreadOnly
    @SideRestricted(TargetSide.SERVER)
    @RequiresArena
    private static final class SampleContractTarget {}

    static void main(String[] args) throws Exception {
        System.out.println("================================================================================");
        System.out.println("  JingZero Boost Verification Suite (SQLite WAL+Zstd, Materialize PBR, FFM APIs)");
        System.out.println("================================================================================");

        runTest("SQLite WAL Journal Mode & Zstd Milestone Levels (1,3,9,13,16,19,20,22)", SqliteWalAndBoostVerificationTest::testSqliteWalAndZstdMilestones);
        runTest("SQLite WAL Parallel Multi-Threaded Chunk Writes & Concurrent Reads", SqliteWalAndBoostVerificationTest::testParallelChunkIo);
        runTest("SQLite WAL Isolated Single-Chunk Corruption & Bulk Final-Pack / Re-Open Unpack", SqliteWalAndBoostVerificationTest::testCorruptionIsolationAndSolidPackCycle);
        runTest("SQLite WAL Edge Cases (0-byte chunk, negative coords, delete, missing, empty close)", SqliteWalAndBoostVerificationTest::testSqliteEdgeCases);
        runTest("Materialize PBR 0.5-Neutral Edge, Glass Translucent Flag & Zero KTX2 RAM Staging", SqliteWalAndBoostVerificationTest::testMaterializePbrAndVramResidency);
        runTest("JZVideoConfig Live Dynamic Shader Performance & Zstd Settings", SqliteWalAndBoostVerificationTest::testVideoConfigSettings);
        runTest("All 13 Native jextract Exception Status-Code Dispatchers", SqliteWalAndBoostVerificationTest::testAllNativeExceptionBindings);
        runTest("JingZeroContractEnforcer Runtime Annotation Enforcement & Engine Wiring", SqliteWalAndBoostVerificationTest::testContractEnforcerAndEngineAnnotations);

        System.out.println("================================================================================");
        System.out.printf("  BOOST VERIFICATION RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            throw new RuntimeException("SqliteWalAndBoostVerificationTest FAILED with " + failed + " failures!");
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    private static void runTest(String name, ThrowingRunnable test) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            test.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(msg + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void expectThrows(Class<? extends Throwable> exType, Runnable action, String msg) {
        try {
            action.run();
        } catch (Throwable t) {
            if (exType.isInstance(t)) return;
            throw new AssertionError(msg + ": expected " + exType.getSimpleName() + " but got " + t.getClass().getSimpleName(), t);
        }
        throw new AssertionError(msg + ": expected " + exType.getSimpleName() + " but nothing was thrown");
    }

    private static byte[] makeSyntheticChunk(int cx, int cz, int size) {
        byte[] data = new byte[size];
        Random rng = new Random(((long) cx << 32) ^ (cz & 0xFFFFFFFFL) ^ 0x5A17CAFE1234L);
        // Realistic repetitive terrain + entropy mix
        for (int i = 0; i < size; i++) {
            data[i] = (i % 16 < 12) ? (byte) ((cx * 7 + cz * 13 + (i / 64)) & 0xFF) : (byte) rng.nextInt(256);
        }
        return data;
    }

    private static void deleteTree(Path dir) {
        try {
            if (Files.exists(dir)) {
                try (var walk = Files.walk(dir)) {
                    walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                    });
                }
            }
        } catch (Exception ignored) {}
    }

    private static long queryChunkCountOnDisk(Path sqlitePath) throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + sqlitePath.toAbsolutePath());
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM chunks;")) {
            return rs.next() ? rs.getLong(1) : -1L;
        }
    }

    private static void testSqliteWalAndZstdMilestones() throws Exception {
        Path tmp = Files.createTempDirectory("jz_sqlite_wal_milestones_");
        try {
            int[] milestones = {1, 3, 9, 13, 16, 19, 20, 22};
            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmp, false)) {
                assertTrue(Files.isRegularFile(tmp.resolve("chunks.sqlite")), "chunks.sqlite must exist");
                assertTrue(!Files.exists(tmp.resolve("chunks.db")), "must NOT use .db extension");

                // Confirm WAL mode via direct JDBC PRAGMA check
                try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + tmp.resolve("chunks.sqlite").toAbsolutePath());
                     Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("PRAGMA journal_mode;")) {
                    assertTrue(rs.next(), "PRAGMA journal_mode returned row");
                    assertEquals("wal", rs.getString(1).toLowerCase(), "SQLite journal_mode must be WAL");
                }

                for (int i = 0; i < milestones.length; i++) {
                    JZVideoConfig.getInstance().chunkZstdLevel = milestones[i];
                    byte[] raw = makeSyntheticChunk(i, -i, 4096);
                    store.writeRawChunk(i, -i, raw);
                    byte[] readBack = store.readRawChunk(i, -i);
                    assertTrue(Arrays.equals(raw, readBack), "Round-trip mismatch at Zstd level " + milestones[i]);
                }
                store.flush();
                assertEquals((long) milestones.length, queryChunkCountOnDisk(store.getSqlitePath()), "Stored chunk count");
            }
            JZVideoConfig.getInstance().chunkZstdLevel = 3;
            assertTrue(Files.isRegularFile(tmp.resolve("chunks.jzpack")), "chunks.jzpack must be created on close");
            assertTrue(!Files.exists(tmp.resolve("chunks.sqlite")), "chunks.sqlite must be cleaned after final-pack");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testParallelChunkIo() throws Exception {
        Path tmp = Files.createTempDirectory("jz_sqlite_wal_parallel_");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            JZVideoConfig.getInstance().chunkZstdLevel = 3;
            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmp, false)) {
                List<Callable<Void>> writers = new ArrayList<>();
                for (int t = 0; t < 8; t++) {
                    final int tid = t;
                    writers.add(() -> {
                        for (int k = 0; k < 8; k++) {
                            int cx = tid * 10 + k;
                            int cz = -tid * 5 - k;
                            store.writeRawChunk(cx, cz, makeSyntheticChunk(cx, cz, 2048));
                        }
                        return null;
                    });
                }
                for (Future<Void> f : pool.invokeAll(writers)) {
                    f.get();
                }
                store.flush();
                assertEquals(64L, queryChunkCountOnDisk(store.getSqlitePath()), "All 64 parallel chunks must be persisted");

                List<Callable<Void>> readers = new ArrayList<>();
                for (int t = 0; t < 8; t++) {
                    final int tid = t;
                    readers.add(() -> {
                        for (int k = 0; k < 8; k++) {
                            int cx = tid * 10 + k;
                            int cz = -tid * 5 - k;
                            byte[] expected = makeSyntheticChunk(cx, cz, 2048);
                            byte[] actual = store.readRawChunk(cx, cz);
                            assertTrue(Arrays.equals(expected, actual), "Concurrent read mismatch for (" + cx + "," + cz + ")");
                        }
                        return null;
                    });
                }
                for (Future<Void> f : pool.invokeAll(readers)) {
                    f.get();
                }
            }
        } finally {
            pool.shutdownNow();
            deleteTree(tmp);
        }
    }

    private static void testCorruptionIsolationAndSolidPackCycle() throws Exception {
        Path tmp = Files.createTempDirectory("jz_sqlite_wal_corrupt_");
        try {
            byte[] c00 = makeSyntheticChunk(0, 0, 8192);
            byte[] c34 = makeSyntheticChunk(3, 4, 8192);
            byte[] c35 = makeSyntheticChunk(3, 5, 8192);

            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmp, false)) {
                store.writeRawChunk(0, 0, c00);
                store.writeRawChunk(3, 4, c34);
                store.writeRawChunk(3, 5, c35);
                store.flush();

                // Deliberately corrupt ONLY chunk (3,4)'s blob directly in SQLite!
                try (Connection conn = DriverManager.getConnection("jdbc:sqlite:" + tmp.resolve("chunks.sqlite").toAbsolutePath());
                     PreparedStatement ps = conn.prepareStatement("UPDATE chunks SET payload = ? WHERE chunk_key = ?")) {
                    ps.setBytes(1, "CORRUPTED_GARBAGE_BYTES_0123456789".getBytes(StandardCharsets.UTF_8));
                    ps.setLong(2, SqliteWalChunkStorage.packChunkKey(3, 4));
                    int updated = ps.executeUpdate();
                    assertEquals(1, updated, "Must tamper exactly 1 chunk row");
                }

                // Reading (3,4) MUST throw ChunkCorruptionException
                expectThrows(ChunkCorruptionException.class, () -> {
                    try { store.readRawChunk(3, 4); } catch (Exception e) {
                        if (e instanceof RuntimeException re) throw re;
                        throw new RuntimeException(e);
                    }
                }, "Corrupted chunk (3,4) must raise ChunkCorruptionException");

                // Neighboring chunks MUST remain 100% intact!
                assertTrue(Arrays.equals(c00, store.readRawChunk(0, 0)), "Neighbor (0,0) must be completely unaffected");
                assertTrue(Arrays.equals(c35, store.readRawChunk(3, 5)), "Neighbor (3,5) must be completely unaffected");
            }

            // Close performed Save & Quit solid bulk final-pack into chunks.jzpack
            Path pack = tmp.resolve("chunks.jzpack");
            assertTrue(Files.isRegularFile(pack), "chunks.jzpack must exist after Save & Quit");
            assertTrue(Files.size(pack) < (c00.length + c35.length), "Solid Zstd pack must compress smaller than raw chunks");
            assertTrue(!Files.exists(tmp.resolve("chunks.sqlite")), "Working chunks.sqlite must be removed after pack");

            // Re-open world: chunks.jzpack must unpack cleanly back into live SQLite WAL!
            try (SqliteWalChunkStorage reopened = new SqliteWalChunkStorage(tmp, false)) {
                assertTrue(Files.isRegularFile(tmp.resolve("chunks.sqlite")), "Re-open must unpack to live chunks.sqlite");
                assertTrue(Arrays.equals(c00, reopened.readRawChunk(0, 0)), "Re-opened (0,0) must match byte-for-byte");
                assertTrue(Arrays.equals(c35, reopened.readRawChunk(3, 5)), "Re-opened (3,5) must match byte-for-byte");
                assertEquals(null, reopened.readRawChunk(3, 4), "Corrupt chunk (3,4) must have been isolated/omitted on pack");
            }
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testSqliteEdgeCases() throws Exception {
        Path tmp = Files.createTempDirectory("jz_sqlite_wal_edge_");
        try {
            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmp, false)) {
                // Missing chunk returns null
                assertEquals(null, store.readRawChunk(999, -999), "Missing chunk must return null");

                // Empty 0-byte chunk round-trip
                store.writeRawChunk(-512, -1024, new byte[0]);
                byte[] emptyBack = store.readRawChunk(-512, -1024);
                assertTrue(emptyBack != null && emptyBack.length == 0, "0-byte chunk must round-trip cleanly");

                // Delete via null write
                store.writeRawChunk(-512, -1024, null);
                assertEquals(null, store.readRawChunk(-512, -1024), "Deleted chunk must return null");
            }
            // Empty world close should not leave an empty/corrupt pack file
            assertTrue(!Files.exists(tmp.resolve("chunks.jzpack")), "Empty world close should not emit empty jzpack");

            // Supercompression toggle OFF: closeWithoutFinalPack must preserve chunks.sqlite and delete stale jzpack
            boolean prevSuper = JZVideoConfig.getInstance().chunkSupercompressionEnabled;
            try {
                JZVideoConfig.getInstance().chunkSupercompressionEnabled = false;
                byte[] sample = makeSyntheticChunk(7, 8, 2048);
                try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmp, false)) {
                    store.writeRawChunk(7, 8, sample);
                }
                assertTrue(Files.isRegularFile(tmp.resolve("chunks.sqlite")), "closeWithoutFinalPack must retain chunks.sqlite");
                assertTrue(!Files.exists(tmp.resolve("chunks.jzpack")), "closeWithoutFinalPack must not emit chunks.jzpack");

                // Re-open directly from SQLite WAL without unpacking
                try (SqliteWalChunkStorage reopened = new SqliteWalChunkStorage(tmp, false)) {
                    assertTrue(Arrays.equals(sample, reopened.readRawChunk(7, 8)), "Chunk must survive closeWithoutFinalPack");
                }
            } finally {
                JZVideoConfig.getInstance().chunkSupercompressionEnabled = prevSuper;
            }

            // Corrupt chunks.jzpack on open must throw ChunkCorruptionException AND close SQLite cleanly (no Windows handle leak!)
            Path corruptDir = Files.createTempDirectory("jz_sqlite_wal_corrupt_pack_");
            try {
                Files.write(corruptDir.resolve("chunks.jzpack"), "BAD_CORRUPT_PACK_HEADER_BYTES".getBytes(StandardCharsets.UTF_8));
                expectThrows(ChunkCorruptionException.class, () -> {
                    try {
                        new SqliteWalChunkStorage(corruptDir, false).close();
                    } catch (Exception e) {
                        if (e instanceof RuntimeException re) throw re;
                        throw new RuntimeException(e);
                    }
                }, "Corrupt chunks.jzpack must raise ChunkCorruptionException");
                // If JDBC handle was leaked on Windows, Files.deleteIfExists on chunks.sqlite would fail with AccessDeniedException!
                Files.deleteIfExists(corruptDir.resolve("chunks.sqlite"));
                assertTrue(!Files.exists(corruptDir.resolve("chunks.sqlite")), "SQLite file handle must be released on constructor unpack failure");
            } finally {
                deleteTree(corruptDir);
            }
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testMaterializePbrAndVramResidency() {
        // Materialize _EdgeMap is 0.5-centered (128), NOT 0!
        byte[] edgeNeutral = VulkanPbrMaterialManager.PbrChannelRole.EDGE.neutralPixelRGBA();
        assertEquals((byte) 128, edgeNeutral[0], "Materialize Edge neutral R must be 128 (0.5)");
        assertEquals((byte) 128, edgeNeutral[1], "Materialize Edge neutral G must be 128 (0.5)");
        assertEquals((byte) 128, edgeNeutral[2], "Materialize Edge neutral B must be 128 (0.5)");

        // Clear glass, colored stained glass, and ice MUST get PBR_FLAG_TRANSLUCENT and NOT ALPHA_CUTOUT
        VulkanPbrMaterialManager mgr = VulkanPbrMaterialManager.getInstance();
        var glassBinding = mgr.registerDirectionalBlockMaterial("glass",
                Map.of(VulkanPbrMaterialManager.FaceOrientationSuffix.ALL, 200), 0,
                VulkanPbrMaterialManager.PBR_FLAGS_FULL_5CH, false);
        assertTrue((glassBinding.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT) != 0, "glass must be TRANSLUCENT");
        assertTrue((glassBinding.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT) == 0, "glass must NOT be ALPHA_CUTOUT");

        var stainedBinding = mgr.registerDirectionalBlockMaterial("red_stained_glass",
                Map.of(VulkanPbrMaterialManager.FaceOrientationSuffix.ALL, 201), 0,
                VulkanPbrMaterialManager.PBR_FLAGS_FULL_5CH, false);
        assertTrue((stainedBinding.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT) != 0, "red_stained_glass must be TRANSLUCENT");

        // Zero KTX2 RAM staging residency invariant
        assertTrue(mgr.verifyZeroKtx2RamFootprint(), "Zero KTX2 RAM footprint invariant must hold when idle");

        // Base mip validation & strict KTX2 header exception wiring
        assertEquals(3, VulkanPbrMaterialManager.validateBaseMipLevel(3), "Valid base mip level");
        expectThrows(MipLevelException.class, () -> VulkanPbrMaterialManager.validateBaseMipLevel(-1), "Negative mip must throw");
        expectThrows(MipLevelException.class, () -> VulkanPbrMaterialManager.validateBaseMipLevel(99), "Excessive mip must throw");
        expectThrows(KtxHeaderException.class, () -> VulkanPbrMaterialManager.parseKtx2HeaderStrict(new byte[8]), "Bad KTX2 header must throw");
        assertTrue(VulkanPbrMaterialManager.getConfiguredPbrResolution() >= 512, "Configured PBR resolution must be valid");

        // Verify 90-degree cube corner edge-stitching mask vs coplanar flat-wall seamless tiling
        // Quad A: Top (+Y) at y=1, x=[0..1], z=[0..1]
        // Quad B: Front (+Z) at z=1, x=[0..1], y=[0..1] (meets Quad A at 90-degree edge y=1,z=1!)
        // Quad C: Front (+Z) at z=1, x=[1..2], y=[0..1] (coplanar neighbor to Quad B at x=1 -> shared edge MUST stay 0!)
        float[] px = {
                0, 1, 1, 0, // Quad A (+Y): (0,1,0),(1,1,0),(1,1,1),(0,1,1)
                0, 1, 1, 0, // Quad B (+Z): (0,1,1),(1,1,1),(1,0,1),(0,0,1)
                1, 2, 2, 1  // Quad C (+Z): (1,1,1),(2,1,1),(2,0,1),(1,0,1)
        };
        float[] py = {
                1, 1, 1, 1,
                1, 1, 0, 0,
                1, 1, 0, 0
        };
        float[] pz = {
                0, 0, 1, 1,
                1, 1, 1, 1,
                1, 1, 1, 1
        };
        float[] u = {
                0, 1, 1, 0,
                0, 1, 1, 0,
                0, 1, 1, 0
        };
        float[] v = {
                0, 0, 1, 1,
                0, 0, 1, 1,
                0, 0, 1, 1
        };
        int[] idx = {
                0, 3, 2, 0, 2, 1, // +Y normal
                4, 7, 6, 4, 6, 5, // +Z normal (Quad B)
                8, 11, 10, 8, 10, 9 // +Z normal (Quad C)
        };
        int[] edgeMasks = net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS.computeCornerEdgeMasks(px, py, pz, u, v, idx);
        assertTrue((edgeMasks[0] & 8) != 0, "Top face (+Y) must mark v==1 (bit 8) where it meets 90-deg Front face");
        assertTrue((edgeMasks[4] & 4) != 0, "Front face (+Z) Quad B must mark v==0 (bit 4) where it meets 90-deg Top face");
        assertTrue((edgeMasks[4] & 2) == 0, "Coplanar shared edge u==1 (bit 2) between Quad B and Quad C MUST stay 0 for seamless flat-wall tiling");
        assertTrue((edgeMasks[8] & 1) == 0, "Coplanar shared edge u==0 (bit 1) between Quad C and Quad B MUST stay 0 for seamless flat-wall tiling");
    }

    private static void testVideoConfigSettings() {
        JZVideoConfig cfg = JZVideoConfig.getInstance();
        assertTrue(cfg.baseTextureMipLevel >= 0 && cfg.baseTextureMipLevel <= 6, "baseTextureMipLevel range");
        assertTrue(cfg.chunkZstdLevel >= 1 && cfg.chunkZstdLevel <= 22, "chunkZstdLevel range");
        assertTrue(cfg.volumetricShaftsQuality >= 0 && cfg.volumetricShaftsQuality <= 3, "volumetricShaftsQuality range");
        assertTrue(cfg.pomQuality >= 0 && cfg.pomQuality <= 3, "pomQuality range");
        assertTrue(cfg.glassIor >= 1.0f && cfg.glassIor <= 2.5f, "glassIor range");
        assertTrue(cfg.autoExposureKey > 0.0f, "autoExposureKey positive");
    }

    private static void testAllNativeExceptionBindings() {
        // Vulkan
        VulkanException.check(Vulkan.VK_SUCCESS(), "vkSuccess");
        expectThrows(DeviceLostException.class, () -> VulkanException.check(Vulkan.VK_ERROR_DEVICE_LOST(), "vkSubmit"), "DeviceLost");
        expectThrows(SwapchainException.class, () -> VulkanException.check(Vulkan.VK_ERROR_OUT_OF_DATE_KHR(), "vkPresent"), "Swapchain");
        expectThrows(DescriptorPoolException.class, () -> VulkanException.check(Vulkan.VK_ERROR_OUT_OF_POOL_MEMORY(), "vkAllocDesc"), "DescPool");

        // KTX
        KtxException.check(KTX.KTX_SUCCESS(), "ktxOk");
        expectThrows(TranscodeFailedException.class, () -> KtxException.check(KTX.KTX_TRANSCODE_FAILED(), "transcode"), "KtxTranscode");
        expectThrows(KtxHeaderException.class, () -> KtxException.check(KTX.KTX_FILE_DATA_ERROR(), "parse"), "KtxHeader");

        // Miniaudio
        MiniaudioException.check(Miniaudio.MA_SUCCESS(), "maOk");
        expectThrows(AudioDeviceException.class, () -> MiniaudioException.check(Miniaudio.MA_INVALID_DEVICE_CONFIG(), "dev"), "AudioDevice");
        expectThrows(DecoderInitException.class, () -> MiniaudioException.check(Miniaudio.MA_INVALID_FILE(), "dec"), "DecoderInit");

        // Embree
        EmbreeException.checkError(EmbreeNative.RTC_ERROR_NONE(), "rtcOk");
        expectThrows(GeometryAllocationException.class, () -> EmbreeException.checkError(EmbreeNative.RTC_ERROR_OUT_OF_MEMORY(), "geom"), "EmbreeOOM");

        // OIDN
        OidnException.checkError(OIDNNative.OIDN_ERROR_NONE(), "oidnOk");
        expectThrows(OidnDeviceException.class, () -> OidnException.checkError(OIDNNative.OIDN_ERROR_UNSUPPORTED_HARDWARE(), "dev"), "OidnHW");

        // Shaderc
        ShaderCompileException.checkStatus(Shaderc.shaderc_compilation_status_success(), "ok.glsl", "");
        expectThrows(ShaderStageException.class, () -> ShaderCompileException.checkStatus(Shaderc.shaderc_compilation_status_invalid_stage(), "bad.glsl", ""), "ShaderStage");
        expectThrows(SpirvLinkException.class, () -> ShaderCompileException.checkStatus(Shaderc.shaderc_compilation_status_validation_error(), "bad.glsl", ""), "SpirvLink");

        // OpenVKL
        OpenVklException.checkError(VKLNative.VKL_NO_ERROR(), "vklOk");
        expectThrows(VklFormatException.class, () -> OpenVklException.checkError(VKLNative.VKL_INVALID_ARGUMENT(), "vkl"), "VklFormat");

        // DLSS
        DlssException.check(DLSS.sl_Result_eOk(), "dlssOk");
        expectThrows(DlssFeatureUnsupportedException.class, () -> DlssException.check(DLSS.sl_Result_eErrorDriverOutOfDate(), "dlss"), "DlssDriver");

        // XeSS
        XessException.check(XeSS.XESS_RESULT_SUCCESS(), "xessOk");
        expectThrows(XessBackendException.class, () -> XessException.check(XeSS.XESS_RESULT_ERROR_UNSUPPORTED_DEVICE(), "xess"), "XessBackend");

        // MKL
        MklException.checkLapackInfo(0, "dgetrf");
        MklException.checkLayout(MKLNative.CblasRowMajor(), "sgemm");
        expectThrows(MatrixDimensionException.class, () -> MklException.checkLapackInfo(-2, "dgetrf"), "MklDim");
        expectThrows(SingularMatrixException.class, () -> MklException.checkLapackInfo(3, "dgetrf"), "MklSingular");
        expectThrows(LayoutMismatchException.class, () -> MklException.checkLayout(9999, "sgemm"), "MklLayout");

        // TBB
        TbbException.checkMemalign(0, 64, 128);
        expectThrows(MallocPoolException.class, () -> TbbException.checkMemalign(12, 64, 128), "TbbMalloc");
        expectThrows(TaskArenaException.class, () -> TbbException.checkArenaThreads(0), "TbbArena");

        // Skia
        expectThrows(SurfaceCreationException.class, () -> SkiaException.requireSurface(MemorySegment.NULL, "test"), "SkiaSurface");

        // Zstd
        assertEquals(22, ZstdException.validateLevel(22), "Zstd level 22 valid");
        expectThrows(ZstdLevelOutOfRangeException.class, () -> ZstdException.validateLevel(0), "Zstd level 0 invalid");
        expectThrows(ZstdLevelOutOfRangeException.class, () -> ZstdException.validateLevel(23), "Zstd level 23 invalid");
    }

    private static void testContractEnforcerAndEngineAnnotations() throws Exception {
        // Verify live engine classes actually carry their runtime annotations
        assertTrue(VulkanPbrMaterialManager.class.isAnnotationPresent(CoreSubsystem.class), "VulkanPbrMaterialManager @CoreSubsystem");
        assertTrue(ShaderSystem.class.isAnnotationPresent(CoreSubsystem.class), "ShaderSystem @CoreSubsystem");
        assertTrue(ShadercCompiler.class.isAnnotationPresent(CoreSubsystem.class), "ShadercCompiler @CoreSubsystem");
        assertTrue(MklMath.class.isAnnotationPresent(CoreSubsystem.class), "MklMath @CoreSubsystem");
        assertTrue(SqliteWalChunkStorage.class.isAnnotationPresent(CoreSubsystem.class), "SqliteWalChunkStorage @CoreSubsystem");

        // Enforce ZstdLevel directly from SqliteWalChunkStorage's runtime annotation
        assertEquals(16, JingZeroContractEnforcer.enforceZstdLevel(SqliteWalChunkStorage.class, 16, "test"), "Annotated Zstd level 16");
        expectThrows(ZstdLevelOutOfRangeException.class,
                () -> JingZeroContractEnforcer.enforceZstdLevel(SqliteWalChunkStorage.class, 25, "test"), "Annotated Zstd level 25 must throw");

        // Enforce SideRestricted
        JingZeroContractEnforcer.setActiveSide(TargetSide.CLIENT);
        expectThrows(ApiContractException.class,
                () -> JingZeroContractEnforcer.enforce(SampleContractTarget.class, "sideTest"), "CLIENT calling SERVER-only must throw");

        // Enforce RenderThreadOnly across threads
        JingZeroContractEnforcer.setActiveSide(TargetSide.SERVER);
        JingZeroContractEnforcer.bindCurrentThreadAs(ExecutionThread.RENDER);
        JingZeroContractEnforcer.enforce(SampleContractTarget.class, "renderThreadOk");

        final Throwable[] workerErr = new Throwable[1];
        Thread worker = new Thread(() -> {
            try {
                JingZeroContractEnforcer.enforce(SampleContractTarget.class, "wrongThread");
            } catch (Throwable t) {
                workerErr[0] = t;
            }
        }, "JZ-Test-Worker");
        worker.start();
        worker.join();
        assertTrue(workerErr[0] instanceof InvalidStateTransitionException, "Wrong thread must throw InvalidStateTransitionException");
        JingZeroContractEnforcer.setActiveSide(TargetSide.CLIENT);

        // Enforce ArenaClosedException, SegmentBoundsException, AlignmentMismatchException
        Arena arena = Arena.ofConfined();
        MemorySegment seg = arena.allocate(64L, 16L);
        JingZeroContractEnforcer.enforceArena(SampleContractTarget.class, arena, "aliveArena");
        SegmentBoundsException.requireBounds(seg, 0L, 64L, "validBounds");
        expectThrows(SegmentBoundsException.class, () -> SegmentBoundsException.requireBounds(seg, 32L, 64L, "oob"), "OOB must throw");
        MemorySegment unaligned = seg.asSlice(1L, 32L);
        expectThrows(AlignmentMismatchException.class, () -> AlignmentMismatchException.requireAligned(unaligned, 16L, "align"), "Misaligned must throw");
        arena.close();
        expectThrows(ArenaClosedException.class, () -> JingZeroContractEnforcer.enforceArena(SampleContractTarget.class, arena, "closedArena"), "Closed arena must throw");
    }
}
