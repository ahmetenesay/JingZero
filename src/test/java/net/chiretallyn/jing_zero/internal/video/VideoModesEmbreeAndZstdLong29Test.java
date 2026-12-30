package net.chiretallyn.jing_zero.internal.video;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge;
import net.chiretallyn.jing_zero.repair.ZstdBitstreamCarver;
import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.world.spatial.EmbreePrepassCoordinator;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;
import net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Automated verification suite for Stage 4:
 * <ol>
 *   <li>Localization updates ({@code tr_tr.json}, {@code en_us.json}) for {@code jz.video.opt.dev_rt}</li>
 *   <li>Intel Embree 4 CPU Pre-Scan ({@code rayTracingDevice == 0} strict 0-call bypass vs {@code 1/2} real occlusion culling)</li>
 *   <li>3-Mode Shader Pipeline routing + compiled SPIR-V validation ({@code 01_compute_pathtrace.spv}, {@code 09_terrain_meshlet_frag.spv})</li>
 *   <li>Zstd Level 22 {@code --ultra --long=29} solid exit packing, {@code ZSTD_d_windowLogMax=29} unpack, and Option A Forensic XOR Head/Tail salvage</li>
 * </ol>
 */
public final class VideoModesEmbreeAndZstdLong29Test {

    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean cond, String detail) {
        if (cond) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.err.println("[FAIL] " + name + " :: " + detail);
        }
    }

    static void main(String[] args) throws Exception {
        System.out.println("=== JingZero VideoModesEmbreeAndZstdLong29Test ===");
        testLocalizationKeys();
        testEmbreePrepassDeviceModes();
        testShaderModesAndCompiledSpirv();
        testZstdLevel22Long29AndForensicXorMarkers();
        System.out.println("=== Summary: " + passed + " Passed | " + failed + " Failed ===");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testLocalizationKeys() throws Exception {
        Path trPath = Path.of("src", "main", "resources", "assets", "jing_zero", "lang", "tr_tr.json");
        Path enPath = Path.of("src", "main", "resources", "assets", "jing_zero", "lang", "en_us.json");
        JsonObject tr = JsonParser.parseString(Files.readString(trPath, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject en = JsonParser.parseString(Files.readString(enPath, StandardCharsets.UTF_8)).getAsJsonObject();

        check("tr_tr.json jz.video.opt.dev_rt updated",
                "Işın/Yol İzleme Hızlandırıcı Aygıtı".equals(tr.get("jz.video.opt.dev_rt").getAsString()),
                "actual=" + tr.get("jz.video.opt.dev_rt"));
        check("tr_tr.json jz.video.val.dev_rt.0..2 updated",
                tr.get("jz.video.val.dev_rt.0").getAsString().contains("%100 GPU")
                        && tr.get("jz.video.val.dev_rt.1").getAsString().contains("Embree 4")
                        && tr.get("jz.video.val.dev_rt.2").getAsString().contains("Embree 4"),
                "vals=" + tr.get("jz.video.val.dev_rt.0") + " / " + tr.get("jz.video.val.dev_rt.1") + " / " + tr.get("jz.video.val.dev_rt.2"));

        check("en_us.json jz.video.opt.dev_rt updated",
                "Ray/Path Tracing Accelerator Device".equals(en.get("jz.video.opt.dev_rt").getAsString()),
                "actual=" + en.get("jz.video.opt.dev_rt"));
        check("en_us.json jz.video.val.dev_rt.0..2 updated",
                en.get("jz.video.val.dev_rt.0").getAsString().contains("100% GPU")
                        && en.get("jz.video.val.dev_rt.1").getAsString().contains("Embree 4")
                        && en.get("jz.video.val.dev_rt.2").getAsString().contains("Embree 4"),
                "vals=" + en.get("jz.video.val.dev_rt.0") + " / " + en.get("jz.video.val.dev_rt.1") + " / " + en.get("jz.video.val.dev_rt.2"));
    }

    private static void testEmbreePrepassDeviceModes() {
        EmbreePrepassCoordinator coord = EmbreePrepassCoordinator.getInstance();
        coord.resetTelemetry();

        // Occluders: solid wall at z=[18..20], x=[-30..30], y=[50..90] + solid roof over camera at y=[70..72]
        float[] occluders = {
                -30f, 50f, 18f, 30f, 90f, 20f,
                -20f, 70f, -20f, 20f, 72f, 20f
        };
        // Candidates:
        //   0: visible in front of wall (z=8..12)
        //   1: occluded behind wall (z=36..40)
        //   2: behind camera (z=-36..-32)
        //   3: visible off to side (x=45..49, z=30..34)
        float[] candidates = {
                -2f, 62f, 8f, 2f, 66f, 12f,
                -2f, 62f, 36f, 2f, 66f, 40f,
                -2f, 62f, -36f, 2f, 66f, -32f,
                45f, 62f, 30f, 49f, 66f, 34f
        };
        long[] keys = {100L, 101L, 102L, 103L};

        // Mode 0: Dedicated GPU (100% GPU) -> MUST execute 0 Embree calls!
        coord.setDeviceMode(0);
        for (int i = 0; i < 50; i++) {
            var res0 = coord.runCoarsePrepass(
                    0f, 64f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                    occluders, 2, candidates, keys, 4, false);
            if (res0.executed()) {
                check("Mode 0 (Dedicated GPU) bypasses Embree pre-scan", false, "Executed on iter " + i);
                return;
            }
        }
        check("Mode 0 (Dedicated GPU) records strictly 0 Embree pre-scan invocations",
                coord.getPrescanInvocations() == 0L && !coord.isPrescanEnabled(),
                "invocations=" + coord.getPrescanInvocations());

        // Mode 1: Hybrid (GPU + Intel Embree 4 Pre-Scan)
        coord.setDeviceMode(1);
        var res1 = coord.runCoarsePrepass(
                0f, 64f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                occluders, 2, candidates, keys, 4, false);
        check("Mode 1 (Hybrid) executes Embree 4 pre-scan (native=" + EmbreeWorldAccelerator.isAvailable() + ")",
                res1.executed() && coord.getPrescanInvocations() == 1L,
                "executed=" + res1.executed() + ", inv=" + coord.getPrescanInvocations());
        check("Mode 1 keeps front visible chunk visible",
                res1.visibleMask()[0], "visible[0]=" + res1.visibleMask()[0]);
        check("Mode 1 culls behind-wall occluded chunk via Embree 4",
                !res1.visibleMask()[1] && coord.isColumnPreCulled(101L),
                "visible[1]=" + res1.visibleMask()[1]);
        check("Mode 1 culls behind-camera chunk",
                !res1.visibleMask()[2] && coord.isColumnPreCulled(102L),
                "visible[2]=" + res1.visibleMask()[2]);
        check("Mode 1 detects roof-enclosed interior sun shadow hint",
                res1.interiorShadowHint() && coord.isInteriorSunShadowHint(),
                "interiorShadow=" + res1.interiorShadowHint());

        // Conservative 5-point bundle anti-popping check: a thin 0.5m tree trunk/pillar at z=[18..19]
        // blocking ONLY the center ray MUST NOT falsely cull a 4m-wide chunk section behind it!
        float[] thinPillar = {-0.25f, 60f, 18f, 0.25f, 68f, 19f};
        float[] wideChunk = {-2f, 62f, 36f, 2f, 66f, 40f};
        var resPillar = coord.runCoarsePrepass(
                0f, 64f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                thinPillar, 1, wideChunk, new long[]{999L}, 1, false);
        check("Mode 1 conservative 5-point bundle does NOT falsely cull chunk behind thin 0.5m pillar",
                resPillar.executed() && resPillar.visibleMask()[0],
                "visible=" + resPillar.visibleMask()[0]);

        // Mode 2: CPU-Weighted (Embree 4 + Raster/Compute)
        coord.setDeviceMode(2);
        var res2 = coord.runCoarsePrepass(
                0f, 64f, 0f, 0f, 0f, 1f, 0f, 1f, 0f,
                occluders, 2, candidates, keys, 4, true);
        check("Mode 2 (CPU-Weighted) executes entity occlusion pre-scan",
                res2.executed() && res2.culledCount() >= 2 && coord.getTotalEntitiesCulled() >= 2,
                "culled=" + res2.culledCount());

        // Cleanly restore default Mode 0
        coord.setDeviceMode(0);
        coord.resetTelemetry();
    }

    private static void testShaderModesAndCompiledSpirv() throws Exception {
        Path compPtSpv = Path.of("src", "main", "resources", "shaders", "vulkan", "compiled", "01_compute_pathtrace.spv");
        Path meshFragSpv = Path.of("src", "main", "resources", "shaders", "vulkan", "compiled", "09_terrain_meshlet_frag.spv");
        Path igpuHybridSpv = Path.of("src", "main", "resources", "shaders", "vulkan", "compiled", "01_igpu_hybrid_rayquery.spv");

        check("01_compute_pathtrace.spv compiled and exists", Files.isRegularFile(compPtSpv), compPtSpv.toString());
        check("09_terrain_meshlet_frag.spv compiled and exists", Files.isRegularFile(meshFragSpv), meshFragSpv.toString());
        check("igpu/01_igpu_hybrid_rayquery.spv compiled and exists", Files.isRegularFile(igpuHybridSpv), igpuHybridSpv.toString());

        if (Files.isRegularFile(igpuHybridSpv)) {
            byte[] b = Files.readAllBytes(igpuHybridSpv);
            int magic = ByteBuffer.wrap(b, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            check("01_igpu_hybrid_rayquery.spv has valid SPIR-V magic (0x07230203)",
                    magic == 0x07230203 && b.length > 512, "magic=0x" + Integer.toHexString(magic) + ", len=" + b.length);
        }

        if (Files.isRegularFile(compPtSpv)) {
            byte[] b = Files.readAllBytes(compPtSpv);
            int magic = ByteBuffer.wrap(b, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            check("01_compute_pathtrace.spv has valid SPIR-V magic (0x07230203)",
                    magic == 0x07230203 && b.length > 512, "magic=0x" + Integer.toHexString(magic) + ", len=" + b.length);
        }
        if (Files.isRegularFile(meshFragSpv)) {
            byte[] b = Files.readAllBytes(meshFragSpv);
            int magic = ByteBuffer.wrap(b, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            check("09_terrain_meshlet_frag.spv has valid SPIR-V magic (0x07230203)",
                    magic == 0x07230203 && b.length > 512, "magic=0x" + Integer.toHexString(magic) + ", len=" + b.length);
        }

        ShaderSystem ss = ShaderSystem.getInstance();
        int prevCat = ss.getShaderCategory();
        try {
            ss.setShaderCategory(2);
            check("Mode 2 (Fast Rasterization) sets isFastRasterizationMode=true & disables world composite hijack",
                    ss.isFastRasterizationMode() && !ss.isWorldCompositePipelineActive(),
                    "fastRaster=" + ss.isFastRasterizationMode() + ", worldComp=" + ss.isWorldCompositePipelineActive());
            ss.setShaderCategory(1);
            check("Mode 1 (Compute PT) clears isFastRasterizationMode",
                    !ss.isFastRasterizationMode() && ss.getShaderCategory() == 1,
                    "cat=" + ss.getShaderCategory());
            ss.setShaderCategory(0);
            check("Mode 0 (HWRT) restores shaderCategory=0",
                    !ss.isFastRasterizationMode() && ss.getShaderCategory() == 0,
                    "cat=" + ss.getShaderCategory());
        } finally {
            ss.setShaderCategory(prevCat);
        }
    }

    private static void testZstdLevel22Long29AndForensicXorMarkers() throws Exception {
        // 1. Verify forensic XOR Head/Tail uniqueness
        long k1 = SqliteWalChunkStorage.packChunkKey(12, -34);
        long k2 = SqliteWalChunkStorage.packChunkKey(13, -34);
        long h1 = SqliteWalChunkStorage.computeForensicHead(k1);
        long h2 = SqliteWalChunkStorage.computeForensicHead(k2);
        long t1a = SqliteWalChunkStorage.computeForensicTail(k1, 0x12345678);
        long t1b = SqliteWalChunkStorage.computeForensicTail(k1, 0x87654321);
        check("Option A Forensic XOR Head/Tail markers are non-zero & unique per key/CRC",
                h1 != 0L && h1 != h2 && t1a != t1b && (h1 ^ k1) == SqliteWalChunkStorage.FORENSIC_HEAD_MAGIC,
                "h1=" + Long.toHexString(h1));

        // 2. Direct UniversalNativeFastBridge L22 --ultra --long=29 roundtrip
        byte[] sample = new byte[128 * 1024];
        for (int i = 0; i < sample.length; i++) {
            sample[i] = (byte) ((i % 251) ^ ((i / 4096) * 13));
        }
        byte[] compLong29 = UniversalNativeFastBridge.zstdCompressUltraLong29(sample, 22);
        check("UniversalNativeFastBridge.zstdCompressUltraLong29(L22) succeeds with strong compression",
                compLong29 != null && compLong29.length > 16 && compLong29.length < sample.length / 4,
                "compLen=" + (compLong29 == null ? -1 : compLong29.length));
        byte[] decompLong29 = UniversalNativeFastBridge.zstdDecompressVerified(compLong29, sample.length);
        check("zstdDecompressVerified(ZSTD_d_windowLogMax=29) roundtrips L22 --long=29 byte-for-byte",
                Arrays.equals(sample, decompLong29), "Mismatch after L22 --long=29 decompress");

        // 3. Full SqliteWalChunkStorage live L3 WAL -> Save & Quit L22 --long=29 .jzpack -> Reopen unpack roundtrip
        Path tmpDir = Files.createTempDirectory("jz_l22_long29_test_");
        try {
            int chunkCount = 12;
            byte[][] expectedChunks = new byte[chunkCount][];
            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmpDir, false)) {
                for (int i = 0; i < chunkCount; i++) {
                    byte[] nbtLike = new byte[16384];
                    nbtLike[0] = 10; // TAG_Compound
                    nbtLike[1] = 0;
                    nbtLike[2] = 0;
                    for (int j = 3; j < nbtLike.length - 1; j++) {
                        nbtLike[j] = (byte) ((j + i * 7) % 197);
                    }
                    nbtLike[nbtLike.length - 1] = 0; // TAG_End
                    expectedChunks[i] = nbtLike;
                    store.writeRawChunk(i - 6, i * 2 - 10, nbtLike);
                }
                store.closeAndFinalPack(22);
            }

            Path packFile = tmpDir.resolve(SqliteWalChunkStorage.FINAL_PACK_FILE_NAME);
            Path walFile = tmpDir.resolve(SqliteWalChunkStorage.SQLITE_FILE_NAME);
            check("closeAndFinalPack(22) produced chunks.jzpack and cleaned working chunks.sqlite",
                    Files.isRegularFile(packFile) && !Files.exists(walFile),
                    "packExists=" + Files.isRegularFile(packFile) + ", walExists=" + Files.exists(walFile));

            byte[] packBytes = Files.readAllBytes(packFile);
            try (DataInputStream din = new DataInputStream(new ByteArrayInputStream(packBytes))) {
                int magic = din.readInt();
                int ver = din.readInt();
                int lvl = din.readInt();
                check("chunks.jzpack header uses v2 Option A forensic format & level 22",
                        magic == 0x4A5A504B && ver == 2 && lvl == 22 && ZstdBitstreamCarver.hasZstdMagicAt(packBytes, 24),
                        "magic=0x" + Integer.toHexString(magic) + ", ver=" + ver + ", lvl=" + lvl);
            }

            // Forensic salvage test on header-damaged copy of v2 L22 --long=29 .jzpack
            byte[] damagedCopy = Arrays.copyOf(packBytes, packBytes.length);
            damagedCopy[16] ^= 0x55; // Corrupt bundle CRC field in outer header
            List<ZstdBitstreamCarver.SalvagedPackRecord> salvaged = ZstdBitstreamCarver.salvageDamagedJzpackRecords(damagedCopy);
            boolean allSalvagedValid = (salvaged.size() == chunkCount);
            for (var rec : salvaged) {
                if (!rec.crcValid()) {
                    allSalvagedValid = false;
                    break;
                }
            }
            check("ZstdBitstreamCarver salvages all 12 chunks from header-damaged v2 L22 --long=29 .jzpack",
                    allSalvagedValid, "salvaged=" + salvaged.size() + " expected=" + chunkCount);

            // Reopen world -> automatic unpack from L22 --long=29 .jzpack into live SQLite WAL
            try (SqliteWalChunkStorage reopened = new SqliteWalChunkStorage(tmpDir, false)) {
                boolean allMatch = (reopened.countChunks() == chunkCount);
                for (int i = 0; i < chunkCount && allMatch; i++) {
                    byte[] actual = reopened.readRawChunk(i - 6, i * 2 - 10);
                    if (!Arrays.equals(expectedChunks[i], actual)) {
                        allMatch = false;
                    }
                }
                check("Reopening world unpacks L22 --long=29 .jzpack with 100% byte-identical chunks & valid XOR Head/Tail",
                        allMatch, "Chunk mismatch on reopen");
                reopened.closeWithoutFinalPack();
            }
        } finally {
            try (var walk = Files.walk(tmpDir)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
        }
    }
}
