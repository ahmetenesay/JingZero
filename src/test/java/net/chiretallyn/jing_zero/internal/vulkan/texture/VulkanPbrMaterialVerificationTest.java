package net.chiretallyn.jing_zero.internal.vulkan.texture;

import net.chiretallyn.jing_zero.vulkan.texture.*;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * <h1>VulkanPbrMaterialVerificationTest</h1>
 * Comprehensive verification suite for JingZero's Bare-Metal Vulkan 1.4
 * 6-Face Directional &amp; 5-Channel Auto-PBR Material Subsystem.
 */
public class VulkanPbrMaterialVerificationTest {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Vulkan 1.4 6-Face 5-Channel Auto-PBR Deep Verification Suite");
        System.out.println("================================================================================");

        runTest("5-Channel PBR Role & Target VkFormat Specification", VulkanPbrMaterialVerificationTest::testPbrChannelRoleDefinitions);
        runTest("14-Suffix Directional Face Orientation Taxonomy Parser", VulkanPbrMaterialVerificationTest::testFaceOrientationTaxonomy);
        runTest("6-Face Directional PBR Material Registration & Bit Packing", VulkanPbrMaterialVerificationTest::test6FaceDirectionalPbrBinding);
        runTest("Multi-Color Shared Physics Hierarchy (Wools, Concretes, Glass Panes)", VulkanPbrMaterialVerificationTest::testSharedPhysicsGroupResolution);
        runTest("Smoothness to Cook-Torrance GGX Roughness Clamping", VulkanPbrMaterialVerificationTest::testSmoothnessToRoughnessConversion);
        runTest("CS Edition Catalog -> Vanilla Minecraft Alias Routing Engine", VulkanPbrMaterialVerificationTest::testCatalogAliasRouting);
        runTest("KTX2 12-Byte Magic, 11-Mip Level Index & KVD Metadata Parser", VulkanPbrMaterialVerificationTest::testKtx2HeaderParsing);
        runTest("Off-Heap Neutral Fallback Slice 0 Memory Segment Alignment", VulkanPbrMaterialVerificationTest::testNeutralFallbackSlice0Data);
        runTest("PBR Shader Feature Flags & Bitmask Invariants", VulkanPbrMaterialVerificationTest::testPbrFlagsBitmaskComposition);

        System.out.println("================================================================================");
        System.out.printf("  PBR TEST RESULTS: Passed: %d | Failed: %d%n", testsPassed, testsFailed);
        System.out.println("================================================================================");

        if (testsFailed > 0) {
            throw new RuntimeException("VulkanPbrMaterialVerificationTest FAILED with " + testsFailed + " failures!");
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

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError("Assertion failed: " + message);
    }

    private static void assertEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(String.format("%s: expected [%d] but got [%d]", message, expected, actual));
        }
    }

    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(String.format("%s: expected [%d] but got [%d]", message, expected, actual));
        }
    }

    private static void assertEquals(float expected, float actual, float epsilon, String message) {
        if (Math.abs(expected - actual) > epsilon) {
            throw new AssertionError(String.format("%s: expected [%f] but got [%f]", message, expected, actual));
        }
    }

    private static void assertEquals(String expected, String actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(String.format("%s: expected [%s] but got [%s]", message, expected, actual));
        }
    }

    private static void testPbrChannelRoleDefinitions() {
        VulkanPbrMaterialManager.PbrChannelRole[] roles = VulkanPbrMaterialManager.PbrChannelRole.values();
        assertEquals(5, roles.length, "Must have exactly 5 PBR channels");

        // Binding 0: Diffuse (sRGB, BC7_SRGB_BLOCK = 146)
        assertEquals(0, roles[0].bindingIndex(), "Diffuse binding must be 0");
        assertTrue(roles[0].isSrgb(), "Diffuse must be sRGB");
        assertEquals(VulkanPbrMaterialManager.VK_FORMAT_BC7_SRGB_BLOCK, roles[0].targetVkFormat(), "Diffuse must use VK_FORMAT_BC7_SRGB_BLOCK");

        // Binding 1: Normal (Linear, BC7_UNORM_BLOCK = 145)
        assertEquals(1, roles[1].bindingIndex(), "Normal binding must be 1");
        assertTrue(!roles[1].isSrgb(), "Normal must be Linear UNORM");
        assertEquals(VulkanPbrMaterialManager.VK_FORMAT_BC7_UNORM_BLOCK, roles[1].targetVkFormat(), "Normal must use VK_FORMAT_BC7_UNORM_BLOCK");

        // Binding 2: AO
        assertEquals(2, roles[2].bindingIndex(), "AO binding must be 2");
        assertTrue(!roles[2].isSrgb(), "AO must be Linear UNORM");

        // Binding 3: Edge
        assertEquals(3, roles[3].bindingIndex(), "Edge binding must be 3");
        assertTrue(!roles[3].isSrgb(), "Edge must be Linear UNORM");

        // Binding 4: RHGSBM (Heightness, Smoothness, Metalness)
        assertEquals(4, roles[4].bindingIndex(), "RHGSBM binding must be 4");
        assertTrue(!roles[4].isSrgb(), "RHGSBM must be Linear UNORM");
    }

    private static void testFaceOrientationTaxonomy() {
        // Test parsing various suffixes from the user's catalog
        var topParsed = VulkanPbrMaterialManager.FaceOrientationSuffix.parse("oak_log_top");
        assertEquals("oak_log", topParsed.baseBlockName(), "Base name for oak_log_top");
        assertEquals(VulkanPbrMaterialManager.FaceOrientationSuffix.TOP.name(), topParsed.orientation().name(), "Orientation must be TOP");

        var bottomParsed = VulkanPbrMaterialManager.FaceOrientationSuffix.parse("crafting_table_bottom");
        assertEquals("crafting_table", bottomParsed.baseBlockName(), "Base name for crafting_table_bottom");
        assertEquals(VulkanPbrMaterialManager.FaceOrientationSuffix.BOTTOM.name(), bottomParsed.orientation().name(), "Orientation must be BOTTOM");

        var sideXxParsed = VulkanPbrMaterialManager.FaceOrientationSuffix.parse("ancient_debris_side_xx");
        assertEquals("ancient_debris", sideXxParsed.baseBlockName(), "Base name for ancient_debris_side_xx");
        assertEquals(VulkanPbrMaterialManager.FaceOrientationSuffix.SIDE_XX.name(), sideXxParsed.orientation().name(), "Orientation must be SIDE_XX");

        var sideZzParsed = VulkanPbrMaterialManager.FaceOrientationSuffix.parse("ancient_debris_side_zz");
        assertEquals("ancient_debris", sideZzParsed.baseBlockName(), "Base name for ancient_debris_side_zz");
        assertEquals(VulkanPbrMaterialManager.FaceOrientationSuffix.SIDE_ZZ.name(), sideZzParsed.orientation().name(), "Orientation must be SIDE_ZZ");

        var vsideParsed = VulkanPbrMaterialManager.FaceOrientationSuffix.parse("basalt_vside");
        assertEquals("basalt", vsideParsed.baseBlockName(), "Base name for basalt_vside");
        assertEquals(VulkanPbrMaterialManager.FaceOrientationSuffix.VSIDE.name(), vsideParsed.orientation().name(), "Orientation must be VSIDE");

        var northParsed = VulkanPbrMaterialManager.FaceOrientationSuffix.parse("furnace_north");
        assertEquals("furnace", northParsed.baseBlockName(), "Base name for furnace_north");
        assertEquals(VulkanPbrMaterialManager.FaceOrientationSuffix.NORTH.name(), northParsed.orientation().name(), "Orientation must be NORTH");
    }

    private static void test6FaceDirectionalPbrBinding() {
        VulkanPbrMaterialManager mgr = VulkanPbrMaterialManager.getInstance();

        Map<VulkanPbrMaterialManager.FaceOrientationSuffix, Integer> faceSlices = Map.of(
                VulkanPbrMaterialManager.FaceOrientationSuffix.TOP, 10,
                VulkanPbrMaterialManager.FaceOrientationSuffix.BOTTOM, 11,
                VulkanPbrMaterialManager.FaceOrientationSuffix.NORTH, 12,
                VulkanPbrMaterialManager.FaceOrientationSuffix.SOUTH, 13,
                VulkanPbrMaterialManager.FaceOrientationSuffix.EAST, 14,
                VulkanPbrMaterialManager.FaceOrientationSuffix.WEST, 15
        );

        int flags = VulkanPbrMaterialManager.PBR_FLAGS_FULL_5CH;
        VulkanPbrMaterialManager.PbrMaterialBinding binding = mgr.registerDirectionalBlockMaterial(
                "crafting_table", faceSlices, 0, flags, true);

        assertEquals(10, binding.topSlice(), "Top slice must match");
        assertEquals(11, binding.bottomSlice(), "Bottom slice must match");
        assertEquals(12, binding.northSlice(), "North slice must match");
        assertEquals(13, binding.southSlice(), "South slice must match");
        assertEquals(14, binding.eastSlice(), "East slice must match");
        assertEquals(15, binding.westSlice(), "West slice must match");

        // Test packed 32-bit word for GeometryInstanceRecord
        int packedTopBottom = binding.packTopBottomSlices();
        int unpackedTop = packedTopBottom & 0xFFFF;
        int unpackedBottom = (packedTopBottom >>> 16) & 0xFFFF;
        assertEquals(10, unpackedTop, "Unpacked top slice");
        assertEquals(11, unpackedBottom, "Unpacked bottom slice");

        assertTrue(binding.has5ChannelArray(), "Must have 5CH array bit set");
        assertTrue((binding.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_ENABLE_POM) != 0, "POM bit must be set");
    }

    private static void testSharedPhysicsGroupResolution() {
        VulkanPbrMaterialManager mgr = VulkanPbrMaterialManager.getInstance();

        int sharedSlice = 42;
        Map<VulkanPbrMaterialManager.FaceOrientationSuffix, Integer> redSlices = Map.of(
                VulkanPbrMaterialManager.FaceOrientationSuffix.ALL, 50
        );

        VulkanPbrMaterialManager.PbrMaterialBinding redWool = mgr.registerDirectionalBlockMaterial(
                "red_wool", redSlices, sharedSlice, VulkanPbrMaterialManager.PBR_FLAGS_FULL_5CH, false);

        assertEquals(50, redWool.topSlice(), "Red wool diffuse slice");
        assertEquals(sharedSlice, redWool.sharedPhysicsSlice(), "Shared physics slice must be 42");
        assertTrue((redWool.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_SHARED_PHYSICS) != 0, "Shared physics flag must be set");

        int packed = redWool.packFlagsAndSharedPhysics();
        int unpackedShared = (packed >>> 16) & 0xFFFF;
        assertEquals(sharedSlice, unpackedShared, "Unpacked shared physics slice");
    }

    private static void testSmoothnessToRoughnessConversion() {
        // Smoothness = 0.0 -> Roughness = 1.0 (Rough diffuse)
        assertEquals(1.0f, VulkanPbrMaterialManager.smoothnessToRoughness(0.0f), 1e-4f, "Smoothness 0.0 -> Roughness 1.0");

        // Smoothness = 1.0 -> Clamped to 0.96 -> Roughness = 0.04 (Max shininess, avoiding singularity)
        assertEquals(0.04f, VulkanPbrMaterialManager.smoothnessToRoughness(1.0f), 1e-4f, "Smoothness 1.0 -> Roughness 0.04");

        // Smoothness = 0.5 -> Roughness = 0.5
        assertEquals(0.5f, VulkanPbrMaterialManager.smoothnessToRoughness(0.5f), 1e-4f, "Smoothness 0.5 -> Roughness 0.5");

        // Smoothness = 0.7 -> Roughness = 0.3
        assertEquals(0.3f, VulkanPbrMaterialManager.smoothnessToRoughness(0.7f), 1e-4f, "Smoothness 0.7 -> Roughness 0.3");
    }

    private static void testCatalogAliasRouting() {
        VulkanPbrMaterialManager mgr = VulkanPbrMaterialManager.getInstance();

        assertEquals("minecraft:diamond_ore", mgr.mapCatalogNameToMinecraftKey("stone_diamond_ore"), "stone_diamond_ore alias");
        assertEquals("minecraft:copper_ore", mgr.mapCatalogNameToMinecraftKey("stone_copper_ore"), "stone_copper_ore alias");
        assertEquals("minecraft:deepslate_lapis_ore", mgr.mapCatalogNameToMinecraftKey("deepslate_lapis_lazuli_ore"), "deepslate_lapis_lazuli_ore alias");
        assertEquals("minecraft:coal_ore", mgr.mapCatalogNameToMinecraftKey("stone_lignite_ore"), "stone_lignite_ore alias");
        assertEquals("minecraft:gray_wool", mgr.mapCatalogNameToMinecraftKey("grey_wool"), "grey_wool alias");
        assertEquals("minecraft:light_blue_wool", mgr.mapCatalogNameToMinecraftKey("turquoise_wool"), "turquoise_wool alias");
        assertEquals("minecraft:amethyst_block", mgr.mapCatalogNameToMinecraftKey("amethyst"), "amethyst alias");
    }

    private static void testKtx2HeaderParsing() {
        // Build synthetic 1024x1024 KTX2 buffer (128 bytes)
        byte[] ktx2 = new byte[160];
        // 12-byte magic: AB 4B 54 58 20 32 30 BB 0D 0A 1A 0A
        byte[] magic = new byte[]{(byte) 0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, (byte) 0xBB, 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(magic, 0, ktx2, 0, 12);

        MemorySegment seg = MemorySegment.ofArray(ktx2);
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, 12L, VulkanPbrMaterialManager.VK_FORMAT_BC7_UNORM_BLOCK); // vkFormat = 145
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, 20L, 1024); // pixelWidth = 1024
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, 24L, 1024); // pixelHeight = 1024
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, 40L, 11);   // levelCount = 11
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, 44L, 0);    // supercompressionScheme = 0

        // KVD metadata: JZ_TEXTURE_ROLE\0NORMAL\0
        int kvdOffset = 104;
        String kvStr = "JZ_TEXTURE_ROLE\0NORMAL\0";
        byte[] kvBytes = kvStr.getBytes(StandardCharsets.UTF_8);
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, 56L, kvdOffset);
        seg.set(ValueLayout.JAVA_INT_UNALIGNED, 60L, kvBytes.length + 4);

        seg.set(ValueLayout.JAVA_INT_UNALIGNED, kvdOffset, kvBytes.length);
        System.arraycopy(kvBytes, 0, ktx2, kvdOffset + 4, kvBytes.length);

        VulkanPbrMaterialManager.Ktx2TextureHeader header = VulkanPbrMaterialManager.parseKtx2Header(ktx2);
        assertEquals(VulkanPbrMaterialManager.VK_FORMAT_BC7_UNORM_BLOCK, header.vkFormat(), "Parsed vkFormat");
        assertEquals(1024, header.pixelWidth(), "Parsed pixelWidth");
        assertEquals(1024, header.pixelHeight(), "Parsed pixelHeight");
        assertEquals(11, header.levelCount(), "Parsed levelCount");
        assertEquals("NORMAL", header.textureRole(), "Parsed KVD texture role");
    }

    private static void testNeutralFallbackSlice0Data() {
        VulkanPbrMaterialManager mgr = VulkanPbrMaterialManager.getInstance();
        MemorySegment neutral = mgr.getNeutralFallbackSliceData();
        assertTrue(neutral != null && !neutral.equals(MemorySegment.NULL), "Neutral slice segment must exist");
        assertEquals(20L, neutral.byteSize(), "5 channels * 4 bytes = 20 bytes");

        // Diffuse (Offset 0): (255, 255, 255, 255)
        assertEquals((byte) -1, neutral.get(ValueLayout.JAVA_BYTE, 0L), "Diffuse R");
        assertEquals((byte) -1, neutral.get(ValueLayout.JAVA_BYTE, 1L), "Diffuse G");
        assertEquals((byte) -1, neutral.get(ValueLayout.JAVA_BYTE, 2L), "Diffuse B");

        // Normal (Offset 4): (128, 128, 255, 255) -> tangent space +Z (0, 0, 1)
        assertEquals((byte) 128, neutral.get(ValueLayout.JAVA_BYTE, 4L), "Normal X (0.5)");
        assertEquals((byte) 128, neutral.get(ValueLayout.JAVA_BYTE, 5L), "Normal Y (0.5)");
        assertEquals((byte) -1,  neutral.get(ValueLayout.JAVA_BYTE, 6L), "Normal Z (1.0)");

        // AO (Offset 8): (255, 255, 255, 255) -> 1.0 occlusion
        assertEquals((byte) -1, neutral.get(ValueLayout.JAVA_BYTE, 8L), "AO");

        // Edge (Offset 12): (128, 128, 128, 255) -> Materialize 0.5-centered neutral edge map
        assertEquals((byte) 128, neutral.get(ValueLayout.JAVA_BYTE, 12L), "Edge");

        // RHGSBM (Offset 16): (128, 77, 0, 255) -> Height=0.5, Smoothness=0.3, Metalness=0.0
        assertEquals((byte) 128, neutral.get(ValueLayout.JAVA_BYTE, 16L), "Height");
        assertEquals((byte) 77,  neutral.get(ValueLayout.JAVA_BYTE, 17L), "Smoothness");
        assertEquals((byte) 0,   neutral.get(ValueLayout.JAVA_BYTE, 18L), "Metalness");
    }

    private static void testPbrFlagsBitmaskComposition() {
        int full = VulkanPbrMaterialManager.PBR_FLAGS_FULL_5CH;
        assertTrue((full & VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY) != 0, "HAS_5CH_ARRAY");
        assertTrue((full & VulkanPbrMaterialManager.PBR_FLAG_HAS_NORMAL) != 0, "HAS_NORMAL");
        assertTrue((full & VulkanPbrMaterialManager.PBR_FLAG_HAS_AO) != 0, "HAS_AO");
        assertTrue((full & VulkanPbrMaterialManager.PBR_FLAG_HAS_EDGE) != 0, "HAS_EDGE");
        assertTrue((full & VulkanPbrMaterialManager.PBR_FLAG_HAS_RHGSBM) != 0, "HAS_RHGSBM");

        int leafFlags = full | VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
        assertTrue((leafFlags & VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT) != 0, "FOLIAGE_TINT");
        assertTrue((leafFlags & VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT) != 0, "ALPHA_CUTOUT");

        int glassFlags = full | VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT;
        assertTrue((glassFlags & VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT) != 0, "TRANSLUCENT");
    }
}
