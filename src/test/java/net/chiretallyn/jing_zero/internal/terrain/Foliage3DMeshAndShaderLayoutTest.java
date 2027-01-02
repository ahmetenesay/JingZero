package net.chiretallyn.jing_zero.internal.terrain;

import net.chiretallyn.jing_zero.shader.ShadercCompiler;
import net.chiretallyn.jing_zero.terrain.Foliage3DMeshBuilder;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.core.Direction;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deep verification suite for:
 * <ol>
 *   <li>3D extruded cross plants, 4-quad crops, and hollow thick-walled tree leaves
 *       ({@link Foliage3DMeshBuilder}) including winding, hollow cavity bounds, and edge cases.</li>
 *   <li>Botanical foliage classification ({@link VulkanPbrMaterialManager#isBotanicalFoliageKey}).</li>
 *   <li>Reorganized {@code shaders/vulkan/igpu} &amp; {@code shaders/vulkan/dgpu/{hwrt,swpt,raster}}
 *       architecture, single-purpose HWRT module layout, {@link ShadercCompiler#resolveGlslSourceForSpv},
 *       and SPIR-V binary magic/integrity across all compiled outputs.</li>
 * </ol>
 */
public class Foliage3DMeshAndShaderLayoutTest {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero 3D Foliage Geometry & Modular HWRT Shader Layout Verification Suite");
        System.out.println("================================================================================");

        runTest("3D Cross Plant Extrusion (BlockElement + Raw Quads + Winding)", Foliage3DMeshAndShaderLayoutTest::testThickCrossPlant);
        runTest("3D 4-Quad Crop Extrusion (BlockElement + Raw Quads + Winding)", Foliage3DMeshAndShaderLayoutTest::testThickCropPlant);
        runTest("Hollow Thick-Walled Tree Leaves (Outer 16^3, Hollow [2..14]^3, Hole Rims & Winding)", Foliage3DMeshAndShaderLayoutTest::testHollowThickLeaves);
        runTest("Foliage3DMeshBuilder Edge Cases (Null/Empty/PathTraversal/AllFalseMask)", Foliage3DMeshAndShaderLayoutTest::testFoliageBuilderEdgeCases);
        runTest("Botanical Foliage Key Classification & Non-Botanical Exclusions", Foliage3DMeshAndShaderLayoutTest::testBotanicalFoliageKey);
        runTest("Shader Directory Architecture (igpu + dgpu/{hwrt,swpt,raster}) & Modular Split", Foliage3DMeshAndShaderLayoutTest::testShaderFolderArchitectureAndSpv);

        System.out.println("================================================================================");
        System.out.printf("  RESULTS: Passed: %d | Failed: %d%n", testsPassed, testsFailed);
        System.out.println("================================================================================");
        if (testsFailed > 0) {
            throw new RuntimeException("Foliage3DMeshAndShaderLayoutTest FAILED with " + testsFailed + " failures!");
        }
    }

    private static void runTest(String name, Runnable test) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            test.run();
            testsPassed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            testsFailed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    /**
     * Verifies triangle winding matches {@code FullColumnGreedyMesher} ({0, 3, 2} & {0, 2, 1}):
     * {@code dot(cross(v3 - v0, v2 - v0), N) > 0} and {@code dot(cross(v2 - v0, v1 - v0), N) > 0}.
     */
    private static void assertValidQuadWinding(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float nx, float ny, float nz,
            String context) {
        assertTrue(Float.isFinite(x0) && Float.isFinite(y0) && Float.isFinite(z0)
                        && Float.isFinite(x1) && Float.isFinite(y1) && Float.isFinite(z1)
                        && Float.isFinite(x2) && Float.isFinite(y2) && Float.isFinite(z2)
                        && Float.isFinite(x3) && Float.isFinite(y3) && Float.isFinite(z3),
                context + ": non-finite vertex coordinate");
        float nLen = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        assertTrue(Math.abs(nLen - 1.0f) < 1e-3f, context + ": normal not unit length (" + nLen + ")");

        // Triangle 1: (v0, v3, v2)
        float e1x = x3 - x0, e1y = y3 - y0, e1z = z3 - z0;
        float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
        float c1x = e1y * e2z - e1z * e2y;
        float c1y = e1z * e2x - e1x * e2z;
        float c1z = e1x * e2y - e1y * e2x;
        float d1 = c1x * nx + c1y * ny + c1z * nz;
        assertTrue(d1 > 1e-8f, context + ": inverted/degenerate triangle 1 winding dot=" + d1);

        // Triangle 2: (v0, v2, v1)
        float f1x = x2 - x0, f1y = y2 - y0, f1z = z2 - z0;
        float f2x = x1 - x0, f2y = y1 - y0, f2z = z1 - z0;
        float c2x = f1y * f2z - f1z * f2y;
        float c2y = f1z * f2x - f1x * f2z;
        float c2z = f1x * f2y - f1y * f2x;
        float d2 = c2x * nx + c2y * ny + c2z * nz;
        assertTrue(d2 > 1e-8f, context + ": inverted/degenerate triangle 2 winding dot=" + d2);
    }

    private static void testThickCrossPlant() {
        List<BlockElement> elems = Foliage3DMeshBuilder.buildThickCrossBlockElements("#cross", "minecraft:block/poppy", -1);
        assertTrue(elems.size() >= 6, "Cross plant should emit front/back + side wall BlockElements, got " + elems.size());
        boolean hasThickSlab = false;
        boolean hasSideWall = false;
        for (BlockElement el : elems) {
            assertTrue(el.rotation != null && Math.abs(el.rotation.angle() - 45.0f) < 0.01f, "Cross element must have 45deg Y rotation");
            float dx = Math.abs(el.to.x - el.from.x);
            float dz = Math.abs(el.to.z - el.from.z);
            if (Math.abs(dx - Foliage3DMeshBuilder.CROSS_THICK_16) < 0.01f || Math.abs(dz - Foliage3DMeshBuilder.CROSS_THICK_16) < 0.01f) {
                hasThickSlab = true;
            }
            if (el.faces.containsKey(Direction.UP) || el.faces.containsKey(Direction.DOWN)) {
                hasSideWall = true;
            }
        }
        assertTrue(hasThickSlab, "Cross plant must have 3D thickness " + Foliage3DMeshBuilder.CROSS_THICK_16);
        assertTrue(hasSideWall, "Cross plant must emit extruded silhouette side walls");

        AtomicInteger quadCount = new AtomicInteger();
        float[] uv = {0f, 0f, 1f, 1f};
        Foliage3DMeshBuilder.emitThickCrossQuads("poppy", 3f, 64f, 5f, uv,
                (x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, nx, ny, nz) -> {
                    assertValidQuadWinding(x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, nx, ny, nz, "cross");
                    quadCount.incrementAndGet();
                });
        assertTrue(quadCount.get() >= 12, "Cross raw quad emission must produce 3D extruded quads, got " + quadCount.get());
    }

    private static void testThickCropPlant() {
        List<BlockElement> elems = Foliage3DMeshBuilder.buildThickCropBlockElements("#crop", "block/carrots_stage2", -1);
        assertTrue(elems.size() >= 12, "4-quad crop should emit front/back + side walls across 4 slabs, got " + elems.size());
        boolean sawX4 = false, sawX12 = false, sawZ4 = false, sawZ12 = false;
        for (BlockElement el : elems) {
            float cx = 0.5f * (el.from.x + el.to.x);
            float cz = 0.5f * (el.from.z + el.to.z);
            float dx = Math.abs(el.to.x - el.from.x);
            float dz = Math.abs(el.to.z - el.from.z);
            if (Math.abs(dx - Foliage3DMeshBuilder.CROP_THICK_16) < 0.02f) {
                if (Math.abs(cx - 4.0f) < 0.05f) sawX4 = true;
                if (Math.abs(cx - 12.0f) < 0.05f) sawX12 = true;
            }
            if (Math.abs(dz - Foliage3DMeshBuilder.CROP_THICK_16) < 0.02f) {
                if (Math.abs(cz - 4.0f) < 0.05f) sawZ4 = true;
                if (Math.abs(cz - 12.0f) < 0.05f) sawZ12 = true;
            }
        }
        assertTrue(sawX4 && sawX12 && sawZ4 && sawZ12, "Crop must emit all 4 thickened slabs at x/z = 4 & 12");

        AtomicInteger quadCount = new AtomicInteger();
        float[] uv = {0f, 0f, 1f, 1f};
        Foliage3DMeshBuilder.emitThickCropQuads("carrots_stage2", 1f, 64f, 2f, uv,
                (x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, nx, ny, nz) -> {
                    assertValidQuadWinding(x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, nx, ny, nz, "crop");
                    quadCount.incrementAndGet();
                });
        assertTrue(quadCount.get() >= 24, "4-quad crop raw emission must produce 3D extruded quads, got " + quadCount.get());
    }

    private static void testHollowThickLeaves() {
        List<BlockElement> elems = Foliage3DMeshBuilder.buildHollowThickLeavesBlockElements("#all", "minecraft:block/oak_leaves", 0);
        assertTrue(elems.size() >= 12, "Hollow leaf cube must have at least 6 outer + 6 inner cavity faces, got " + elems.size());

        int outerCount = 0;
        int innerCount = 0;
        for (BlockElement el : elems) {
            assertTrue(el.from.x >= -0.01f && el.to.x <= 16.01f
                            && el.from.y >= -0.01f && el.to.y <= 16.01f
                            && el.from.z >= -0.01f && el.to.z <= 16.01f,
                    "Hollow leaf element must stay strictly within [0..16]^3 cube");
            // Check outer [0..16] faces vs inner hollow [2..14] faces
            boolean isOuterSpan = (el.from.x == 0f && el.to.x == 16f && el.from.z == 0f && el.to.z == 16f)
                    || (el.from.x == 0f && el.to.x == 16f && el.from.y == 0f && el.to.y == 16f)
                    || (el.from.y == 0f && el.to.y == 16f && el.from.z == 0f && el.to.z == 16f);
            boolean isInnerCavity = (Math.abs(el.from.x - 2f) < 0.01f && Math.abs(el.to.x - 14f) < 0.01f
                    && Math.abs(el.from.z - 2f) < 0.01f && Math.abs(el.to.z - 14f) < 0.01f)
                    || (Math.abs(el.from.x - 2f) < 0.01f && Math.abs(el.to.x - 14f) < 0.01f
                    && Math.abs(el.from.y - 2f) < 0.01f && Math.abs(el.to.y - 14f) < 0.01f)
                    || (Math.abs(el.from.y - 2f) < 0.01f && Math.abs(el.to.y - 14f) < 0.01f
                    && Math.abs(el.from.z - 2f) < 0.01f && Math.abs(el.to.z - 14f) < 0.01f);
            if (isOuterSpan) outerCount++;
            if (isInnerCavity) innerCount++;
        }
        assertTrue(outerCount == 6, "Expected exactly 6 outer 16x16 faces on hollow leaf cube, got " + outerCount);
        assertTrue(innerCount == 6, "Expected exactly 6 inner 12x12 hollow cavity faces inset by 2/16, got " + innerCount);

        // Verify raw quad winding across ALL 6 cardinal directions (outer + inner + inward hole rim walls)
        float[] uv = {0f, 0f, 1f, 1f};
        for (Direction dir : Direction.values()) {
            AtomicInteger faceQuads = new AtomicInteger();
            AtomicInteger outwardCount = new AtomicInteger();
            AtomicInteger inwardCount = new AtomicInteger();
            Foliage3DMeshBuilder.emitHollowThickLeafFace("oak_leaves", dir, 2f, 70f, 4f, uv,
                    (x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, nx, ny, nz) -> {
                        assertValidQuadWinding(x0, y0, z0, x1, y1, z1, x2, y2, z2, x3, y3, z3, nx, ny, nz, "leaf-" + dir);
                        float dotDir = nx * dir.getStepX() + ny * dir.getStepY() + nz * dir.getStepZ();
                        if (dotDir > 0.9f) outwardCount.incrementAndGet();
                        if (dotDir < -0.9f) inwardCount.incrementAndGet();
                        faceQuads.incrementAndGet();
                    });
            assertTrue(outwardCount.get() == 1, "Leaf face " + dir + " must emit 1 outer face, got " + outwardCount.get());
            assertTrue(inwardCount.get() == 1, "Leaf face " + dir + " must emit 1 inward hollow cavity face, got " + inwardCount.get());
            assertTrue(faceQuads.get() >= 2, "Leaf face " + dir + " must emit >= 2 quads");
        }
    }

    private static void testFoliageBuilderEdgeCases() {
        assertTrue(Foliage3DMeshBuilder.normalizeBlockTextureKey(null).isEmpty(), "Null key must normalize to empty");
        assertTrue(Foliage3DMeshBuilder.normalizeBlockTextureKey("minecraft:block/Oak_Leaves.png").equals("oak_leaves"),
                "Normalization must strip namespace, block/, .png and lowercase");

        // Path traversal and nonexistent textures must gracefully fall back to SOLID_1X1_MESH without throwing
        List<BlockElement> safeCross = Foliage3DMeshBuilder.buildThickCrossBlockElements("#cross", "../../etc/passwd", -1);
        assertTrue(!safeCross.isEmpty(), "Path traversal key must safely fall back without error");
        List<BlockElement> emptyLeaves = Foliage3DMeshBuilder.buildHollowThickLeavesBlockElements("#all", "", 0);
        assertTrue(emptyLeaves.size() == 12, "Solid fallback leaf cube must emit exactly 6 outer + 6 inner hollow faces");

        // All-false synthetic mask must fall back safely without empty/NaN mesh
        Foliage3DMeshBuilder.CachedMaskMesh allEmpty = Foliage3DMeshBuilder.buildCachedMaskMesh(new boolean[16 * 16], 16, 16);
        assertTrue(!allEmpty.rects().isEmpty(), "All-transparent mask must fall back to non-empty 1x1 mesh");

        // Synthetic 16x16 leaf mask with a 4x4 hole in the center [6..10]^2 must produce interior hole spans
        boolean[] holed = new boolean[16 * 16];
        java.util.Arrays.fill(holed, true);
        for (int y = 6; y < 10; y++) {
            for (int x = 6; x < 10; x++) {
                holed[y * 16 + x] = false;
            }
        }
        Foliage3DMeshBuilder.CachedMaskMesh holedMesh = Foliage3DMeshBuilder.buildCachedMaskMesh(holed, 16, 16);
        assertTrue(holedMesh.hasCutoutHoles(), "Synthetic holed mask must detect cutout holes");
        assertTrue(!holedMesh.hSpans().isEmpty() && !holedMesh.vSpans().isEmpty(),
                "Synthetic holed mask must generate inward cutout rim spans");
    }

    private static void testBotanicalFoliageKey() {
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("oak_leaves"), "oak_leaves must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("cherry_leaves"), "cherry_leaves must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("minecraft:block/short_grass"), "short_grass must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("tall_grass_top"), "tall_grass_top must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("poppy"), "poppy must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("wheat_stage7"), "wheat_stage7 must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("carrots_stage3"), "carrots_stage3 must be botanical foliage");

        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("grass_block"), "grass_block (solid soil) must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("moss_block"), "moss_block (solid cube) must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("mossy_cobblestone"), "mossy_cobblestone must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("bamboo_planks"), "bamboo_planks must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("bamboo_block"), "bamboo_block must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("crimson_stem"), "crimson_stem (solid log) must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("mushroom_block"), "mushroom_block (solid cube) must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("muddy_mangrove_roots"), "muddy_mangrove_roots must NOT be translucent foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("cobweb"), "cobweb must NOT be botanical foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("stone"), "stone must NOT be botanical foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("diamond_ore"), "diamond_ore must NOT be botanical foliage");
        assertTrue(!VulkanPbrMaterialManager.isBotanicalFoliageKey("purple_stained_glass"), "stained glass must NOT be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("moss_carpet"), "moss_carpet must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("bamboo_stalk"), "bamboo_stalk must be botanical foliage");
        assertTrue(VulkanPbrMaterialManager.isBotanicalFoliageKey("pumpkin_stem"), "pumpkin_stem must be botanical foliage");
    }

    private static void testShaderFolderArchitectureAndSpv() {
        Path shadersRoot = Path.of("src", "main", "resources", "shaders", "vulkan");
        assertTrue(Files.isDirectory(shadersRoot.resolve("igpu")), "shaders/vulkan/igpu must exist");
        assertTrue(Files.isDirectory(shadersRoot.resolve("dgpu/hwrt")), "shaders/vulkan/dgpu/hwrt must exist");
        assertTrue(Files.isDirectory(shadersRoot.resolve("dgpu/swpt")), "shaders/vulkan/dgpu/swpt must exist");
        assertTrue(Files.isDirectory(shadersRoot.resolve("dgpu/raster")), "shaders/vulkan/dgpu/raster must exist");

        // Ensure legacy top-level source directories were completely removed
        for (String legacy : new String[]{"main", "ser", "fluid", "post", "compute_pt", "meshlet", "meshlet_gbuf", "meshlet_shadow", "hiz", "terrain", "video"}) {
            assertTrue(!Files.exists(shadersRoot.resolve(legacy)), "Legacy shader folder must not exist: " + legacy);
        }

        // Verify single-purpose modular HWRT architecture (no monolithic >1000-line common.glsl or primary_raygen_impl.glsl)
        try {
            long commonLines = Files.readAllLines(shadersRoot.resolve("dgpu/hwrt/common.glsl")).size();
            long raygenImplLines = Files.readAllLines(shadersRoot.resolve("dgpu/hwrt/primary_raygen_impl.glsl")).size();
            assertTrue(commonLines < 60, "common.glsl should be a lean modular include hub, got " + commonLines + " lines");
            assertTrue(raygenImplLines < 650, "primary_raygen_impl.glsl should be modularized for VGPR opt, got " + raygenImplLines + " lines");

            String[] requiredModules = {
                    "hwrt_core_types.glsl", "hwrt_pbr_optics.glsl", "hwrt_foliage_bsdf.glsl",
                    "hwrt_shadows_cache.glsl", "hwrt_sky_astronomy.glsl", "hwrt_direct_ibl.glsl",
                    "hwrt_aerial_atmo.glsl", "hwrt_end_celestials.glsl", "hwrt_fluid_water.glsl",
                    "hwrt_clouds_wmo.glsl", "hwrt_enchant_glint.glsl",
                    "pbr_geom_decode.glsl", "pbr_pom_relief.glsl", "pbr_material_sample.glsl",
                    "pbr_brdf_lighting.glsl", "pbr_weather_film.glsl", "rchit_fast_paths.glsl",
                    "raygen_hybrid_gbuf.glsl", "raygen_refraction.glsl", "raygen_specular_restir.glsl",
                    "raygen_restir.glsl", "raygen_volumetrics.glsl",
                    "raygen_beacon_beam.glsl", "hwrt_nether_portal.glsl"
            };
            for (String m : requiredModules) {
                Path mp = shadersRoot.resolve("dgpu/hwrt/modules").resolve(m);
                assertTrue(Files.isRegularFile(mp) && Files.size(mp) > 500, "Missing or empty single-purpose module: " + m);
            }

            // Verify ShadercCompiler resolves every major pipeline SPV to an existing GLSL source under igpu/ or dgpu/
            String[] testSpvs = {
                    "/shaders/vulkan/compiled/01_primary_raygen.spv",
                    "/shaders/vulkan/compiled/01_primary_raygen_ser.spv",
                    "/shaders/vulkan/compiled/04_terrain_pbr.spv",
                    "/shaders/vulkan/compiled/05_spatio_temporal_denoiser.spv",
                    "/shaders/vulkan/compiled/08_fluid_navier_stokes.spv",
                    "/shaders/vulkan/compiled/post_effects.spv",
                    "/shaders/vulkan/compiled/01_compute_pathtrace.spv",
                    "/shaders/vulkan/compiled/01_igpu_hybrid_rayquery.spv",
                    "/shaders/vulkan/compiled/09_terrain_meshlet_gbuf.spv",
                    "/shaders/vulkan/compiled/basic_ui_vert.spv"
            };
            for (String spv : testSpvs) {
                String src = ShadercCompiler.resolveGlslSourceForSpv(spv);
                assertTrue(src != null, "resolveGlslSourceForSpv returned null for " + spv);
                Path srcPath = Path.of("src", "main", "resources").resolve(src.substring(1));
                assertTrue(Files.isRegularFile(srcPath), "Resolved GLSL source does not exist: " + srcPath);
            }

            // Verify every compiled .spv binary exists (including glslangValidator+spirv-link stage_rmiss & stage_rahit) and has SPIR-V magic 0x07230203
            Path compiledDir = shadersRoot.resolve("compiled");
            assertTrue(Files.isRegularFile(compiledDir.resolve("stage_rmiss.spv")), "Merged stage_rmiss.spv missing");
            assertTrue(Files.isRegularFile(compiledDir.resolve("stage_rahit.spv")), "Merged stage_rahit.spv missing");
            int spvCount = 0;
            try (var stream = Files.list(compiledDir)) {
                for (Path spvFile : stream.toList()) {
                    if (!spvFile.toString().endsWith(".spv")) continue;
                    byte[] bytes = Files.readAllBytes(spvFile);
                    assertTrue(bytes.length >= 20, "Truncated SPIR-V file: " + spvFile.getFileName());
                    int magic = ByteBuffer.wrap(bytes, 0, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
                    assertTrue(magic == 0x07230203, "Invalid SPIR-V magic in " + spvFile.getFileName() + ": 0x" + Integer.toHexString(magic));
                    spvCount++;
                }
            }
            assertTrue(spvCount >= 22, "Expected at least 22 compiled SPIR-V binaries, found " + spvCount);

            // Verify clean KTX2 Nether Portal 8-layer asset + .mcmeta + UBO CameraData sync across HWRT/SWPT/iGPU
            Path portalKtx2 = Path.of("src", "main", "resources", "assets", "jing_zero", "textures", "block", "nether_portal.ktx2");
            Path portalKtx2Mcmeta = Path.of("src", "main", "resources", "assets", "jing_zero", "textures", "block", "nether_portal.ktx2.mcmeta");
            Path vanillaPortalPng = Path.of("src", "main", "resources", "assets", "minecraft", "textures", "block", "nether_portal.png");
            Path vanillaPortalMcmeta = Path.of("src", "main", "resources", "assets", "minecraft", "textures", "block", "nether_portal.png.mcmeta");
            assertTrue(Files.isRegularFile(portalKtx2) && Files.size(portalKtx2) > 65536, "Missing clean nether_portal.ktx2");
            byte[] ktxHdr = Files.readAllBytes(portalKtx2);
            // KTX2 magic (0xAB,'K','T','X',' ','2','0',0xBB) + little-endian pixelWidth(20), pixelHeight(24), layerCount(32), levelCount(40)
            assertTrue(ktxHdr[0] == (byte) 0xAB && ktxHdr[1] == 'K' && ktxHdr[2] == 'T' && ktxHdr[3] == 'X', "Invalid KTX2 magic in nether_portal.ktx2");
            ByteBuffer kh = ByteBuffer.wrap(ktxHdr, 0, 80).order(ByteOrder.LITTLE_ENDIAN);
            int pWidth = kh.getInt(20);
            int pHeight = kh.getInt(24);
            int pLayers = kh.getInt(32);
            int pLevels = kh.getInt(40);
            assertTrue(pWidth == 1024 && pHeight == 1024, "Expected 1024x1024 nether_portal.ktx2, got " + pWidth + "x" + pHeight);
            assertTrue(pLayers == 8, "Expected 8 animation layers in nether_portal.ktx2, got " + pLayers);
            assertTrue(pLevels >= 10, "Expected full mip pyramid in nether_portal.ktx2, got " + pLevels);
            assertTrue(Files.isRegularFile(portalKtx2Mcmeta) && Files.readString(portalKtx2Mcmeta).contains("\"interpolate\": true"),
                    "nether_portal.ktx2.mcmeta must enable interpolation");
            assertTrue(Files.isRegularFile(vanillaPortalPng) && Files.isRegularFile(vanillaPortalMcmeta),
                    "Vanilla minecraft:block/nether_portal.png + .mcmeta fallback must exist");
            // Ensure messy original PNG name was removed
            try (var blockFiles = Files.list(portalKtx2.getParent())) {
                for (Path p : blockFiles.toList()) {
                    assertTrue(!p.getFileName().toString().startsWith("Portal_animasyon"),
                            "Messy raw portal PNG should be replaced by nether_portal.ktx2: " + p.getFileName());
                }
            }
            // Verify CameraData beaconBeamPosHeight[8] UBO sync across HWRT, SWPT, and iGPU
            String hwrtTypes = Files.readString(shadersRoot.resolve("dgpu/hwrt/modules/hwrt_core_types.glsl"));
            String swptSrc = Files.readString(shadersRoot.resolve("dgpu/swpt/01_compute_pathtrace.comp"));
            String igpuSrc = Files.readString(shadersRoot.resolve("igpu/igpu_common.glsl"));
            assertTrue(hwrtTypes.contains("beaconBeamPosHeight[8]") && hwrtTypes.contains("netherPortalFrames"),
                    "HWRT core types missing beaconBeamPosHeight[8] or netherPortalFrames");
            assertTrue(swptSrc.contains("beaconBeamPosHeight[8]"), "SWPT CameraData UBO out of sync with beaconBeamPosHeight[8]");
            assertTrue(igpuSrc.contains("beaconBeamPosHeight[8]"), "iGPU CameraData UBO out of sync with beaconBeamPosHeight[8]");

            // Verify critical regression fixes discovered during review:
            // 1. PBR_FLAG_CLEARCOAT (Diamond Block) MUST be checked BEFORE PBR_FLAG_TRANSLUCENT in rchit & rahit
            String rchitSrc = Files.readString(shadersRoot.resolve("dgpu/hwrt/04_terrain_pbr.rchit"));
            String rahitSrc = Files.readString(shadersRoot.resolve("dgpu/hwrt/07_shadow_alpha.rahit"));
            assertTrue(rchitSrc.indexOf("PBR_FLAG_CLEARCOAT) != 0u") < rchitSrc.indexOf("else if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u)"),
                    "04_terrain_pbr.rchit must check PBR_FLAG_CLEARCOAT before PBR_FLAG_TRANSLUCENT");
            assertTrue(rahitSrc.indexOf("PBR_FLAG_CLEARCOAT) != 0u") < rahitSrc.indexOf("else if ((effFlags & PBR_FLAG_TRANSLUCENT) != 0u)"),
                    "07_shadow_alpha.rahit must check PBR_FLAG_CLEARCOAT before PBR_FLAG_TRANSLUCENT");

            // 2. Hardware shadow map frag must discard optical crystals (32768u)
            String shFragSrc = Files.readString(shadersRoot.resolve("dgpu/raster/meshlet_shadow/09_terrain_meshlet_shadow.frag"));
            assertTrue(shFragSrc.contains("32768u"), "09_terrain_meshlet_shadow.frag must discard PBR_FLAG_CLEARCOAT (32768u) diamond blocks");

            // 3. No (x+y)%3 RGB stripe checkerboard in diamond Cauchy dispersion
            String refrSrc = Files.readString(shadersRoot.resolve("dgpu/hwrt/modules/raygen_refraction.glsl"));
            assertTrue(!refrSrc.contains("% 3u"), "raygen_refraction.glsl must use blue noise rather than modulo-3 RGB stripe pattern");

            // 4. DH 65,535m far-plane depth/cull constants synced to 98304.0m
            String meshSrc = Files.readString(shadersRoot.resolve("dgpu/raster/meshlet/08_terrain_meshlet_mesh.mesh"));
            String taskSrc = Files.readString(shadersRoot.resolve("dgpu/raster/meshlet/08_terrain_meshlet_task.task"));
            String denSrc = Files.readString(shadersRoot.resolve("dgpu/hwrt/05_spatio_temporal_denoiser.comp"));
            String rgImplSrc = Files.readString(shadersRoot.resolve("dgpu/hwrt/primary_raygen_impl.glsl"));
            assertTrue(meshSrc.contains("1.00000050863") && taskSrc.contains("1.00000050863"),
                    "Meshlet task/mesh shaders must use far=98304.0m extended-far depth projection");
            assertTrue(denSrc.contains("98304.0") && rgImplSrc.contains("98304.0"),
                    "Denoiser sky cutoff & DLSS spec hit dist clamp must be raised to 98304.0m");

            // 5. EvaluateSkyboxIBL must NOT double-apply Fresnel via kS on FssEss
            String iblSrc = Files.readString(shadersRoot.resolve("dgpu/hwrt/modules/hwrt_direct_ibl.glsl"));
            assertTrue(iblSrc.contains("vec3 FssEss = F0 * dfg.x + vec3(dfg.y);"),
                    "hwrt_direct_ibl.glsl must apply F0 (not Fresnel-warped kS) to DFG LUT");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
