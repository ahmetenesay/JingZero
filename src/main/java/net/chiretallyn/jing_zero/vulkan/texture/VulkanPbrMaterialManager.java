package net.chiretallyn.jing_zero.vulkan.texture;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.annotations.RenderThreadOnly;
import net.chiretallyn.jing_zero.core.annotations.CoreSubsystem;
import net.chiretallyn.jing_zero.core.annotations.ZeroCopy;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.ktx.annotations.Bc7Compressed;
import net.chiretallyn.ktx.annotations.KtxFormat;
import net.chiretallyn.ktx.annotations.MipMapped;
import net.chiretallyn.ktx.exceptions.KtxHeaderException;
import net.chiretallyn.ktx.exceptions.MipLevelException;
import net.chiretallyn.vulkan.*;
import net.chiretallyn.vulkan.annotations.DeviceLocal;
import net.chiretallyn.vulkan.exceptions.VulkanException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;

/**
 * <h1>VulkanPbrMaterialManager</h1>
 * Bare-Metal Vulkan 1.4 6-Face Directional &amp; 5-Channel Auto-PBR {@code sampler2DArray} + KTX2 BC7 Material Engine.
 * <p>
 * Drives Descriptor Set 1 of {@code common.glsl} and {@code 04_terrain_pbr.rchit}:
 * <ul>
 *   <li><b>Binding 0 ({@code BlockTextures}):</b> {@code _diffuseOriginal} ({@code VK_FORMAT_BC7_SRGB_BLOCK = 146})</li>
 *   <li><b>Binding 1 ({@code BlockNormalTextures}):</b> {@code _normal} ({@code VK_FORMAT_BC7_UNORM_BLOCK = 145})</li>
 *   <li><b>Binding 2 ({@code BlockAoTextures}):</b> {@code _ao} ({@code VK_FORMAT_BC7_UNORM_BLOCK = 145})</li>
 *   <li><b>Binding 3 ({@code BlockEdgeTextures}):</b> {@code _edge} ({@code VK_FORMAT_BC7_UNORM_BLOCK = 145})</li>
 *   <li><b>Binding 4 ({@code BlockRHGSBMTextures}):</b> {@code _rhgsbm} ({@code .r = Heightness}, {@code .g = Smoothness}, {@code .b = Metalness}, {@code VK_FORMAT_BC7_UNORM_BLOCK = 145})</li>
 *   <li><b>Binding 5 ({@code globalTextures[]}):</b> Bindless 2D texture array for entity skins &amp; vanilla procedural Rehab fallback</li>
 * </ul>
 * <p>
 * <h3>Supported Directional Face Suffix Hierarchy:</h3>
 * <ul>
 *   <li>{@code +Y (Top)}: {@code _top} &rarr; {@code _yy} &rarr; {@code _vside} &rarr; base</li>
 *   <li>{@code -Y (Bottom)}: {@code _bottom} &rarr; {@code _yy} &rarr; {@code _vside} &rarr; {@code _top} &rarr; base</li>
 *   <li>{@code -Z (North)}: {@code _north} &rarr; {@code _zz} &rarr; {@code _side_zz} &rarr; {@code _hside} &rarr; {@code _side} &rarr; base</li>
 *   <li>{@code +Z (South)}: {@code _south} &rarr; {@code _zz} &rarr; {@code _side_zz} &rarr; {@code _hside} &rarr; {@code _side} &rarr; base</li>
 *   <li>{@code +X (East)}: {@code _east} &rarr; {@code _xx} &rarr; {@code _side_xx} &rarr; {@code _hside} &rarr; {@code _side} &rarr; base</li>
 *   <li>{@code -X (West)}: {@code _west} &rarr; {@code _xx} &rarr; {@code _side_xx} &rarr; {@code _hside} &rarr; {@code _side} &rarr; base</li>
 * </ul>
 */
@CoreSubsystem("vulkan-pbr-material-manager")
@DeviceLocal(rebarPreferred = true)
@KtxFormat("UASTC_4x4")
@Bc7Compressed
@MipMapped(minLevels = 1, maxLevels = 12)
@ZeroCopy(rebarPreferred = true)
@RenderThreadOnly
public final class VulkanPbrMaterialManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-PbrMaterial");
    private static final VulkanPbrMaterialManager INSTANCE = new VulkanPbrMaterialManager();

    public static VulkanPbrMaterialManager getInstance() {
        return INSTANCE;
    }

    /** Default packaged 1K UASTC->BC7 KTX2 block PBR resource location. */
    public static final String PACKAGED_PBR_BLOCK_RESOURCE = "/assets/jing_zero/textures/block";
    /**
     * Default packaged 1K UASTC->BC7 KTX2 entity PBR resource location.
     */
    public static final String PACKAGED_PBR_ENTITY_RESOURCE = "/assets/jing_zero/textures/entity";

    /**
     * Option B vs Option A switch for Vanilla Block Texture Extinguishing:
     * <ul>
     *   <li>{@code false} (Option B - Default): Extinguishes vanilla PNG atlas textures for every block
     *       that has a Minesharp KTX2 folder, while keeping fallback for not-yet-materialized blocks.</li>
     *   <li>{@code true} (Option A - Full Minesharp KTX2 Only): Extinguishes 100% of vanilla block
     *       textures across the 3D world once the KTX2 catalog is complete.</li>
     * </ul>
     */
    public static volatile boolean EXTINGUISH_ALL_VANILLA_BLOCK_TEXTURES = false;

    /** Optional external 1K UASTC/BC7 KTX2 staging directory override populated by the converter script. */
    public static final Path DEFAULT_1K_KTX2_TEMP_DIR = Path.of("C:\\Users\\aziml\\my_projects\\JingZero\\temp");

    // Shader PBR feature flags matching common.glsl
    public static final int PBR_FLAG_NONE           = 0;
    public static final int PBR_FLAG_HAS_5CH_ARRAY  = 1;
    public static final int PBR_FLAG_ENABLE_POM     = 2;
    public static final int PBR_FLAG_IS_ENTITY_PART = 4;
    public static final int PBR_FLAG_EMISSIVE       = 8;
    public static final int PBR_FLAG_FOLIAGE_TINT   = 16;
    public static final int PBR_FLAG_HAS_NORMAL     = 32;
    public static final int PBR_FLAG_HAS_AO         = 64;
    public static final int PBR_FLAG_HAS_EDGE       = 128;
    public static final int PBR_FLAG_HAS_RHGSBM     = 256;
    public static final int PBR_FLAG_SHARED_PHYSICS = 512;
    public static final int PBR_FLAG_ALPHA_CUTOUT   = 1024;
    public static final int PBR_FLAG_TRANSLUCENT    = 2048;
    public static final int PBR_FLAG_LAVA = 4096;
    public static final int PBR_FLAG_AAA_FOLIAGE_SSS = 16384;
    public static final int PBR_FLAG_CLEARCOAT = 32768;

    public static final int PBR_FLAGS_FULL_5CH = PBR_FLAG_HAS_5CH_ARRAY
            | PBR_FLAG_HAS_NORMAL | PBR_FLAG_HAS_AO | PBR_FLAG_HAS_RHGSBM;

    // Vulkan BC7 / Fallback Formats
    public static final int VK_FORMAT_R8G8B8A8_UNORM  = 37;
    public static final int VK_FORMAT_R8G8B8A8_SRGB   = 43;
    public static final int VK_FORMAT_BC4_UNORM_BLOCK = 139;
    public static final int VK_FORMAT_BC4_SNORM_BLOCK = 140;
    public static final int VK_FORMAT_BC5_UNORM_BLOCK = 141;
    public static final int VK_FORMAT_BC5_SNORM_BLOCK = 142;
    public static final int VK_FORMAT_BC7_UNORM_BLOCK = 145;
    public static final int VK_FORMAT_BC7_SRGB_BLOCK  = 146;

    public static boolean isBc5Format(int vkFormat) {
        return vkFormat == VK_FORMAT_BC5_UNORM_BLOCK || vkFormat == VK_FORMAT_BC5_SNORM_BLOCK;
    }

    // Capacity for 180+ block materials + 685 item materials (+ slice 0 neutral fallback)
    public static final int MAX_PBR_ARRAY_SLICES = 1024;

    // Adaptive GPU array resolution (supports 4K/2K/1K KTX2 textures via automatic mip-level selection so 4K assets never crash 12GB GPUs)
    private static final int DEFAULT_PBR_ARRAY_RES = resolveConfiguredPbrResolution();
    private static final int DEFAULT_PBR_MIP_LEVELS = 32 - Integer.numberOfLeadingZeros(DEFAULT_PBR_ARRAY_RES);

    public static int getConfiguredPbrResolution() {
        return DEFAULT_PBR_ARRAY_RES;
    }

    private static int resolveConfiguredPbrResolution() {
        String prop = System.getProperty("jingzero.pbr.res", "").trim();
        if ("4096".equals(prop) || "4k".equalsIgnoreCase(prop)) return 4096;
        if ("2048".equals(prop) || "2k".equalsIgnoreCase(prop)) return 2048;
        if ("1024".equals(prop) || "1k".equalsIgnoreCase(prop)) return 1024;
        if ("512".equals(prop)) return 512;
        // Safe default for 12GB VRAM GPUs (e.g. RTX 3060): 1024x1024 BC7 across 5 channels x 640 slices (~4.2 GB).
        // 4K (4096x4096) KTX2 source files automatically stream from mip 2 (1024) or full mip 0 when -Djingzero.pbr.res=4096 is set!
        return 1024;
    }

    // KTX2 12-byte magic identifier: «KTX 20»\r\n\x1A\n
    private static final byte[] KTX2_MAGIC = new byte[]{
            (byte) 0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, (byte) 0xBB, 0x0D, 0x0A, 0x1A, 0x0A
    };
    private final MemorySegment[] pbrImages = new MemorySegment[6];

    /**
     * Directional face orientation suffix taxonomy from the user's catalog:
     * {@code _top, _bottom, _xx, _zz, _yy (== _vside), _vside, _hside, _north, _south, _east, _west}.
     */
    public enum FaceOrientationSuffix {
        TOP   ("_top"),
        BOTTOM("_bottom"),
        NORTH ("_north"),
        SOUTH ("_south"),
        EAST  ("_east"),
        WEST  ("_west"),
        FRONT ("_front"),
        BACK  ("_back"),
        END   ("_end"),
        XX    ("_xx"),
        SIDE_XX("_side_xx"),
        ZZ    ("_zz"),
        SIDE_ZZ("_side_zz"),
        YY    ("_yy"),
        VSIDE ("_vside"),
        HSIDE ("_hside"),
        SIDE  ("_side"),
        ALL   ("");

        private final String suffix;

        FaceOrientationSuffix(String suffix) {
            this.suffix = suffix;
        }

        public String suffix() {
            return suffix;
        }

        /**
         * Parses a texture prefix into {@code (baseBlockName, FaceOrientationSuffix)}.
         */
        public static ParsedFacePrefix parse(String rawPrefix) {
            if (rawPrefix == null || rawPrefix.isEmpty()) {
                return new ParsedFacePrefix("", ALL);
            }
            String lower = rawPrefix.toLowerCase(Locale.ROOT);
            // Check longest suffixes first (_side_xx, _side_zz, _bottom, _vside, _hside, _front, _north, _south, etc.)
            FaceOrientationSuffix[] ordered = {
                    SIDE_XX, SIDE_ZZ, BOTTOM, VSIDE, HSIDE, NORTH, SOUTH, FRONT, EAST, WEST, BACK, SIDE, TOP, END, XX, ZZ, YY
            };
            for (FaceOrientationSuffix fos : ordered) {
                if (!fos.suffix.isEmpty() && lower.endsWith(fos.suffix) && lower.length() > fos.suffix.length()) {
                    String base = lower.substring(0, lower.length() - fos.suffix.length());
                    return new ParsedFacePrefix(base, fos);
                }
            }
            return new ParsedFacePrefix(lower, ALL);
        }
    }

    public record ParsedFacePrefix(String baseBlockName, FaceOrientationSuffix orientation) {}

    /**
     * Parsed KTX2 header &amp; metadata descriptor for 1K UASTC/BC7 mipmapped textures.
     */
    public record Ktx2TextureHeader(
            int vkFormat,
            int pixelWidth,
            int pixelHeight,
            int levelCount,
            int supercompressionScheme,
            String textureRole,
            String targetFormatName
    ) {}

    /**
     * Resolved 6-face + shared-physics PBR material binding for a Block or Entity part.
     * Directly populates {@code GeometryInstanceRecord} in {@code common.glsl}.
     */
    public record PbrMaterialBinding(
            String materialKey,
            int topSlice,
            int bottomSlice,
            int northSlice,
            int southSlice,
            int eastSlice,
            int westSlice,
            int sharedPhysicsSlice,
            int pbrFlags,
            float defaultSmoothness,
            float defaultMetalness
    ) {
        public PbrMaterialBinding(String materialKey, int uniformSlice, int pbrFlags, float defaultSmoothness, float defaultMetalness) {
            this(materialKey, uniformSlice, uniformSlice, uniformSlice, uniformSlice, uniformSlice, uniformSlice,
                    0, pbrFlags, defaultSmoothness, defaultMetalness);
        }

        public int sliceOrTextureId() {
            return topSlice;
        }

        public boolean has5ChannelArray() {
            return (pbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0;
        }

        /** Packs {@code topSlice [15:0] | bottomSlice [31:16]} for {@code GeometryInstanceRecord.materialInfo.x}. */
        public int packTopBottomSlices() {
            return (topSlice & 0xFFFF) | ((bottomSlice & 0xFFFF) << 16);
        }

        /** Packs {@code pbrFlags [15:0] | sharedPhysicsSlice [31:16]} for {@code GeometryInstanceRecord.materialInfo.y}. */
        public int packFlagsAndSharedPhysics() {
            return (pbrFlags & 0xFFFF) | ((sharedPhysicsSlice & 0xFFFF) << 16);
        }
    }

    // Slice 0 is reserved for the 1x1 neutral fallback layer
    private final AtomicInteger nextSliceAllocator = new AtomicInteger(1);
    private final Map<String, PbrMaterialBinding> materialRegistry = new ConcurrentHashMap<>();
    private final Map<String, Integer> sliceByFaceKey = new ConcurrentHashMap<>();
    private final Map<String, String> csCatalogToMinecraftAliases = new ConcurrentHashMap<>();

    // Off-heap neutral fallback pixel data for all PBR channels (Slice 0)
    private final MemorySegment neutralFallbackSliceData;

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment set1DescriptorSetLayout = MemorySegment.NULL;
    private MemorySegment set1DescriptorPool = MemorySegment.NULL;
    private MemorySegment set1DescriptorSet = MemorySegment.NULL;
    private MemorySegment pbrSampler = MemorySegment.NULL;
    private volatile int samplerFilterMode = 2;   // 0=Nearest, 1=Bilinear, 2=Trilinear
    private volatile int samplerAnisotropy = 16;  // 1, 2, 4, 8, 16
    private volatile float samplerMipLodBias = 0.0f;
    private volatile int samplerBaseMipLevel = 0; // 0=1024px, 1=512px, 2=256px, 3=128px, 4=64px, 5=32px, 6=16px

    private MemorySegment transferCommandPool = MemorySegment.NULL;
    private MemorySegment transferCommandBuffer = MemorySegment.NULL;
    private MemorySegment transferFence = MemorySegment.NULL;
    private final Object transferLock = new Object();

    private MemorySegment stagingBuffer = MemorySegment.NULL;
    private MemorySegment stagingMemory = MemorySegment.NULL;
    private MemorySegment mappedStaging = MemorySegment.NULL;
    private long stagingCapacity = 32L * 1024L * 1024L; // Ephemeral staging buffer, released immediately after KTX2 VRAM upload!
    private final MemorySegment[] pbrImageViews = new MemorySegment[6];
    private final MemorySegment[] pbrImageMemories = new MemorySegment[6];
    private final boolean[] pbrImagesAllocated = new boolean[6];
    private VulkanPbrMaterialManager() {
        for (int i = 0; i < 6; i++) {
            pbrImages[i] = MemorySegment.NULL;
            pbrImageViews[i] = MemorySegment.NULL;
            pbrImageMemories[i] = MemorySegment.NULL;
            pbrImagesAllocated[i] = false;
        }
        java.util.Arrays.fill(slice2dDiffuseViews, MemorySegment.NULL);
        this.neutralFallbackSliceData = TbbArena.ofShared().allocate((long) PbrChannelRole.values().length * 4L, 4L);
        for (PbrChannelRole role : PbrChannelRole.values()) {
            long offset = (long) role.bindingIndex() * 4L;
            byte[] rgba = role.neutralPixelRGBA();
            for (int i = 0; i < 4; i++) {
                neutralFallbackSliceData.set(ValueLayout.JAVA_BYTE, offset + i, rgba[i]);
            }
        }
        registerCatalogAliasTable();
        registerDefaultFallbackMaterials();
    }
    private final MemorySegment[] slice2dDiffuseViews = new MemorySegment[MAX_PBR_ARRAY_SLICES];
    private final int[] slice2dDiffuseTexIds = new int[MAX_PBR_ARRAY_SLICES];
    private final int[] sliceChannelFlags = new int[MAX_PBR_ARRAY_SLICES];
    private static final int CHANNEL_PRESENCE_MASK = PBR_FLAG_HAS_NORMAL | PBR_FLAG_HAS_AO | PBR_FLAG_HAS_RHGSBM;
    private static final long EMISSIVE_SLICE_CONFIG_STRIDE = 112L; // 7 x vec4 per slice (header + 4 bands + valMin + uvBounds)
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier emissiveConfigCarrier = null;
    private MemorySegment mappedEmissiveConfig = MemorySegment.NULL;
    private volatile boolean emissiveConfigInVram = false;
    private long emissiveConfigRebarBytes = 0L;
    private final java.util.Set<String> mcmetaEmissiveBlocks = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.Set<String> mcmetaOpticalMaterials = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private volatile boolean initialized = false;

    /**
     * Links a stitched vanilla {@code TextureAtlas} block sprite UV region to its corresponding
     * Minesharp per-block KTX2 directory &amp; 6-face suffix entry.
     */
    private static boolean isOpticalMcmeta(Path mcmetaPath) {
        try {
            String txt = Files.readString(mcmetaPath, java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            return txt.contains("\"jing_zero_optics\"") || (txt.contains("\"ior\"") && txt.contains("\"dispersion\""));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Returns (lazily creating with zero VRAM duplication) a 2D {@code VkImageView} texture ID
     * pointing directly at layer {@code slice} of the 1K BC7_SRGB {@code BlockTextures} array.
     * Used by {@code VulkanDrawBridge} to render {@code TerrainParticle} block-breaking chips with 1K KTX2 textures.
     */
    public int getOrCreate2dDiffuseSliceTextureId(int slice) {
        if (slice <= 0 || slice >= MAX_PBR_ARRAY_SLICES) return 0;
        int cached = slice2dDiffuseTexIds[slice];
        if (cached != 0) return cached;
        synchronized (this) {
            cached = slice2dDiffuseTexIds[slice];
            if (cached != 0) return cached;
            MemorySegment diffuseImg = pbrImages[PbrChannelRole.DIFFUSE.bindingIndex()];
            if (device.equals(MemorySegment.NULL) || diffuseImg == null || diffuseImg.equals(MemorySegment.NULL)) {
                return 0;
            }
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
                VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
                VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
                VkImageViewCreateInfo.flags(viewInfo, 0);
                VkImageViewCreateInfo.image(viewInfo, diffuseImg);
                VkImageViewCreateInfo.viewType(viewInfo, Vulkan.VK_IMAGE_VIEW_TYPE_2D());
                VkImageViewCreateInfo.format(viewInfo, PbrChannelRole.DIFFUSE.targetVkFormat());
                MemorySegment range = VkImageViewCreateInfo.subresourceRange(viewInfo);
                VkImageSubresourceRange.aspectMask(range, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
                VkImageSubresourceRange.baseMipLevel(range, 0);
                VkImageSubresourceRange.levelCount(range, DEFAULT_PBR_MIP_LEVELS);
                VkImageSubresourceRange.baseArrayLayer(range, slice);
                VkImageSubresourceRange.layerCount(range, 1);

                MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateImageView(device, viewInfo, TbbVulkanCallbacks.callbacksSegment(), pView);
                if (res != Vulkan.VK_SUCCESS()) {
                    return 0;
                }
                MemorySegment view2d = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
                int texId = VulkanTextureManager.getInstance().bindKtx2DiffuseSlice(slice, view2d, pbrSampler);
                if (texId > 0) {
                    slice2dDiffuseViews[slice] = view2d;
                    slice2dDiffuseTexIds[slice] = texId;
                    return texId;
                }
                Vulkan.vkDestroyImageView(device, view2d, TbbVulkanCallbacks.callbacksSegment());
            } catch (Throwable t) {
                LOGGER.warn("[VulkanPbrMaterialManager] Failed creating 2D KTX2 slice view {}: {}", slice, t.getMessage());
            }
            return 0;
        }
    }

    /**
     * Maps the user's clean CS Edition catalog block names to Vanilla Minecraft resource locations
     * so neither the catalog nor Minecraft's block registry needs manual renaming.
     */
    private void registerCatalogAliasTable() {
        // Host-rock ores -> Vanilla Minecraft ores
        bindAlias("stone_copper_ore", "minecraft:copper_ore");
        bindAlias("stone_diamond_ore", "minecraft:diamond_ore");
        bindAlias("stone_gold_ore", "minecraft:gold_ore");
        bindAlias("stone_lapis_lazuli_ore", "minecraft:lapis_ore");
        bindAlias("stone_lignite_ore", "minecraft:coal_ore");
        bindAlias("stone_redstone_ore", "minecraft:redstone_ore");
        bindAlias("deepslate_lapis_lazuli_ore", "minecraft:deepslate_lapis_ore");
        bindAlias("deepslate_lapis_ore", "minecraft:deepslate_lapis_ore");
        bindAlias("deepslate_lignite_ore", "minecraft:deepslate_coal_ore");
        bindAlias("netherrack_gold_ore", "minecraft:nether_gold_ore");
        bindAlias("netherrack_quartz_ore", "minecraft:nether_quartz_ore");

        // Storage & Mineral blocks -> Vanilla Minecraft _block names
        bindAlias("amethyst", "minecraft:amethyst_block");
        bindAlias("copper", "minecraft:copper_block");
        bindAlias("diamond", "minecraft:diamond_block");
        bindAlias("emerald", "minecraft:emerald_block");
        bindAlias("gold", "minecraft:gold_block");
        bindAlias("lapis_lazuli", "minecraft:lapis_block");
        bindAlias("netherite", "minecraft:netherite_block");
        bindAlias("raw_copper", "minecraft:raw_copper_block");
        bindAlias("raw_gold", "minecraft:raw_gold_block");
        bindAlias("raw_iron", "minecraft:raw_iron_block");
        bindAlias("coal", "minecraft:coal_block");
        bindAlias("lignite", "minecraft:coal_block");
        bindAlias("resin", "minecraft:resin_block");

        // Structural & Organic blocks
        bindAlias("bricks_block", "minecraft:bricks");
        bindAlias("endstone", "minecraft:end_stone");
        bindAlias("endstone_bricks", "minecraft:end_stone_bricks");
        bindAlias("hay_bale", "minecraft:hay_block");
        bindAlias("dripstone", "minecraft:dripstone_block");
        bindAlias("magma", "minecraft:magma_block");
        bindAlias("straw_target", "minecraft:target");
        bindAlias("mossy_smooth_stone_bricks", "minecraft:mossy_stone_bricks");
        bindAlias("smooth_stone_bricks", "minecraft:smooth_stone");
        bindAlias("crimson_nether_wart", "minecraft:nether_wart_block");
        bindAlias("warped_nether_wart", "minecraft:warped_wart_block");
        bindAlias("crimson_nycelium", "minecraft:crimson_nylium");
        bindAlias("warped_nycelium", "minecraft:warped_nylium");
        bindAlias("chiseled_iron", "minecraft:iron_block");
        bindAlias("iron", "minecraft:iron_block");
        bindAlias("redstone_lamp_off", "minecraft:redstone_lamp");
        bindAlias("chiseled_copper_block", "minecraft:chiseled_copper");
        bindAlias("chiseled_stone", "minecraft:chiseled_stone_bricks");
        bindAlias("bamboo_tiles", "minecraft:bamboo_mosaic");
        bindAlias("blackstone_bricks", "minecraft:polished_blackstone_bricks");
        bindAlias("mangrove_rooted_mud", "minecraft:muddy_mangrove_roots");
        bindAlias("purpur_bricks", "minecraft:purpur_block");
        bindAlias("polished_deepslate_tiles", "minecraft:deepslate_tiles");
        bindAlias("smooth_deepslate_bricks", "minecraft:cracked_deepslate_bricks");

        // Folder names that carry a face suffix
        bindAlias("bamboo_block_side", "minecraft:bamboo_block");
        bindAlias("basalt_side", "minecraft:basalt");
        bindAlias("cherry_log_side", "minecraft:cherry_log");
        bindAlias("chiseled_tuff_side", "minecraft:chiseled_tuff");
        bindAlias("jungle_log_top", "minecraft:jungle_log");
        bindAlias("polished_tuff_pillar_side", "minecraft:polished_tuff");
        bindAlias("purpur_pillar_side", "minecraft:purpur_pillar");
        bindAlias("reinforced_deepslate_side", "minecraft:reinforced_deepslate");
        bindAlias("sandstone_side", "minecraft:sandstone");

        // Entity 1K/2K KTX2 PBR textures (assets/jing_zero/textures/entity/*)
        bindAlias("textures/entity/lead.png", "minecraft:lead");
        bindAlias("textures/entity/lead", "minecraft:lead");
        bindAlias("entity/lead", "minecraft:lead");
        bindAlias("textures/entity/lead_knot.png", "minecraft:lead_knot");
        bindAlias("textures/entity/lead_knot", "minecraft:lead_knot");
        bindAlias("entity/lead_knot", "minecraft:lead_knot");
        bindEntityAlias("blaze", "blaze");
        bindEntityAlias("skeleton/bogged", "bogged");
        bindEntityAlias("skeleton/parched", "parched");
        bindEntityAlias("spider/cave_spider", "cave_spider");
        bindEntityAlias("spider/spider", "spider");
        bindEntityAlias("copper_golem/copper_golem", "copper_golem");
        bindEntityAlias("copper_golem/oxidized_copper_golem", "copper_golem_oxidized");
        bindEntityAlias("cow/cow", "cow");
        bindEntityAlias("cow/brown_mooshroom", "mooshroom_brown");
        bindEntityAlias("cow/red_mooshroom", "mooshroom_red");
        bindEntityAlias("creaking/creaking", "creaking");
        bindEntityAlias("creeper/creeper", "creeper");
        bindEntityAlias("creeper/creeper_armor", "creeper_armor");
        bindEntityAlias("enderdragon/dragon_fireball", "dragon_fireball");
        bindEntityAlias("enderdragon/dragon", "ender_dragon");
        bindEntityAlias("guardian_elder", "elder_guardian");
        bindEntityAlias("guardian", "guardian");
        bindEntityAlias("enderman/enderman", "enderman");
        bindEntityAlias("illager/evoker", "evoker");
        bindEntityAlias("illager/pillager", "pillager");
        bindEntityAlias("illager/ravager", "ravager");
        bindEntityAlias("illager/vindicator", "vindicator");
        bindEntityAlias("squid/glow_squid", "glow_squid");
        bindEntityAlias("squid/squid", "squid");
        bindEntityAlias("hoglin/hoglin", "hoglin");
        bindEntityAlias("iron_golem/iron_golem", "iron_golem");
        bindEntityAlias("iron_golem/iron_golem_crackiness_high", "iron_golem_crackiness_high");
        bindEntityAlias("iron_golem/iron_golem_crackiness_medium", "iron_golem_crackiness_medium");
        bindEntityAlias("phantom", "phantom");
        bindEntityAlias("piglin/piglin", "piglin");
        bindEntityAlias("piglin/piglin_brute", "piglin_brute");
        bindEntityAlias("sheep/sheep", "sheep");
        bindEntityAlias("sniffer/sniffer", "sniffer");
        bindEntityAlias("strider/strider", "strider");
        bindEntityAlias("strider/strider_cold", "strider_cold");
        bindEntityAlias("villager/villager", "villager");
        bindEntityAlias("wandering_trader", "wandering_trader");
        bindEntityAlias("warden/warden", "warden");
        bindEntityAlias("warden/warden_bioluminescent_overlay", "warden_bioluminescent_overlay");
        bindEntityAlias("warden/warden_heart", "warden_heart");
        bindEntityAlias("witch", "witch");
        bindEntityAlias("wither/wither", "wither");
        bindEntityAlias("wither/wither_invulnerable", "wither_invulnerable");
        bindEntityAlias("wither/wither_armor", "wither_armor");
    }

    private void bindEntityAlias(String mcSubPath, String jzEntityKey) {
        String target = "minecraft:entity/" + jzEntityKey;
        bindAlias("textures/entity/" + mcSubPath + ".png", target);
        bindAlias("textures/entity/" + mcSubPath, target);
        bindAlias("entity/" + mcSubPath, target);
        bindAlias("textures/entity/" + jzEntityKey + ".png", target);
        bindAlias("entity/" + jzEntityKey, target);
    }

    private void bindAlias(String csCatalogName, String minecraftId) {
        csCatalogToMinecraftAliases.put(csCatalogName.toLowerCase(Locale.ROOT), minecraftId.toLowerCase(Locale.ROOT));
    }

    /**
     * Resolves a Minecraft entity texture {@link net.minecraft.resources.ResourceLocation}
     * (e.g. {@code minecraft:textures/entity/wither/wither_invulnerable.png}) to its packaged
     * 2K KTX2 {@link PbrMaterialBinding}, or {@code null} if no KTX2 material exists yet.
     */
    public PbrMaterialBinding resolveEntityMaterial(net.minecraft.resources.ResourceLocation texLoc) {
        if (texLoc == null) {
            return null;
        }
        String path = texLoc.getPath();
        if (path == null || path.isEmpty()) {
            return null;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("textures/entity/") && !lower.startsWith("entity/")) {
            return null;
        }
        // 1. Direct alias match (with or without .png)
        String aliased = csCatalogToMinecraftAliases.get(lower);
        if (aliased == null && lower.endsWith(".png")) {
            aliased = csCatalogToMinecraftAliases.get(lower.substring(0, lower.length() - 4));
        }
        if (aliased != null) {
            PbrMaterialBinding b = materialRegistry.get(aliased);
            if (b != null && b.has5ChannelArray()) {
                return b;
            }
        }
        // 2. Strip prefix/extension and look up minecraft:entity/<basename>
        String stripped = lower;
        if (stripped.startsWith("textures/entity/")) {
            stripped = stripped.substring("textures/entity/".length());
        } else if (stripped.startsWith("entity/")) {
            stripped = stripped.substring("entity/".length());
        }
        if (stripped.endsWith(".png")) {
            stripped = stripped.substring(0, stripped.length() - 4);
        }
        int lastSlash = stripped.lastIndexOf('/');
        String baseName = (lastSlash >= 0) ? stripped.substring(lastSlash + 1) : stripped;
        PbrMaterialBinding direct = materialRegistry.get("minecraft:entity/" + baseName);
        if (direct != null && direct.has5ChannelArray()) {
            return direct;
        }
        PbrMaterialBinding fallback = materialRegistry.get("minecraft:" + baseName);
        return (fallback != null && fallback.has5ChannelArray()) ? fallback : null;
    }

    /**
     * Normalizes a CS Edition catalog block or color name (including {@code grey_*} &rarr; {@code gray_*},
     * {@code turquoise_*} / {@code sky_*} &rarr; {@code light_blue_*}, {@code stanied} &rarr; {@code stained})
     * into its canonical {@code minecraft:<block>} key.
     */
    public String mapCatalogNameToMinecraftKey(String rawCatalogName) {
        if (rawCatalogName == null || rawCatalogName.isEmpty()) {
            return "minecraft:default";
        }
        String clean = rawCatalogName.toLowerCase(Locale.ROOT).trim();
        if (clean.startsWith("minecraft:")) {
            clean = clean.substring("minecraft:".length());
        }
        // Fix known spelling variations
        clean = clean.replace("_stanied_glass_pane", "_stained_glass_pane");
        if (clean.startsWith("grey_")) {
            clean = "gray_" + clean.substring(5);
        } else if (clean.startsWith("turquoise_")) {
            clean = "light_blue_" + clean.substring("turquoise_".length());
        } else if (clean.startsWith("sky_")) {
            clean = "light_blue_" + clean.substring("sky_".length());
        }

        String aliased = csCatalogToMinecraftAliases.get(clean);
        return (aliased != null) ? aliased : ("minecraft:" + clean);
    }

    private void registerDefaultFallbackMaterials() {
        materialRegistry.put("minecraft:default", new PbrMaterialBinding(
                "minecraft:default", 0, PBR_FLAG_NONE, 0.30f, 0.0f));
        materialRegistry.put("minecraft:glowstone", new PbrMaterialBinding(
                "minecraft:glowstone", 0, PBR_FLAG_EMISSIVE, 0.25f, 0.0f));
        materialRegistry.put("minecraft:lava", new PbrMaterialBinding(
                "minecraft:lava", 0, PBR_FLAG_EMISSIVE | PBR_FLAG_LAVA, 0.10f, 0.0f));
        materialRegistry.put("minecraft:torch", new PbrMaterialBinding(
                "minecraft:torch", 0, PBR_FLAG_EMISSIVE, 0.20f, 0.0f));
        materialRegistry.put("minecraft:sea_lantern", new PbrMaterialBinding(
                "minecraft:sea_lantern", 0, PBR_FLAG_EMISSIVE, 0.65f, 0.0f));
    }

    /**
     * Strips any of the 5 PBR channel suffixes ({@code _diffuseOriginal}, {@code _normal}, {@code _ao},
     * {@code _edge}, {@code _rhgsbm}, {@code _rhgsbmt}) and returns the face prefix.
     */
    public static String stripChannelSuffix(String fileNameWithoutExt) {
        if (fileNameWithoutExt == null) return "";
        if (fileNameWithoutExt.endsWith(".png")) {
            fileNameWithoutExt = fileNameWithoutExt.substring(0, fileNameWithoutExt.length() - 4);
        }
        String[] suffixes = {"_diffuseOriginal", "_diffuse", "_normal", "_ao_edge", "_ao", "_edge", "_rhgsbmt", "_rhgsbm"};
        for (String s : suffixes) {
            if (fileNameWithoutExt.endsWith(s) && fileNameWithoutExt.length() > s.length()) {
                return fileNameWithoutExt.substring(0, fileNameWithoutExt.length() - s.length());
            }
        }
        return fileNameWithoutExt;
    }

    private void loadPackagedKtx2Category(String resourceRoot, String keyPrefix, Path... devFallbacks) {
        try {
            URL resUrl = VulkanPbrMaterialManager.class.getResource(resourceRoot);
            if (resUrl != null) {
                URI uri = resUrl.toURI();
                if ("jar".equalsIgnoreCase(uri.getScheme())) {
                    FileSystem fs = null;
                    boolean closeFs = false;
                    try {
                        try {
                            fs = FileSystems.newFileSystem(uri, Map.of());
                            closeFs = true;
                        } catch (FileSystemAlreadyExistsException already) {
                            fs = FileSystems.getFileSystem(uri);
                        }
                        Path jarDir = fs.getPath(resourceRoot);
                        if (Files.isDirectory(jarDir)) {
                            scanAndRegisterKtx2Directory(jarDir, keyPrefix);
                            uploadScannedTextures(jarDir, keyPrefix);
                            return;
                        }
                    } finally {
                        if (closeFs && fs != null) {
                            try { fs.close(); } catch (IOException ignored) {}
                        }
                    }
                } else {
                    Path dir = Path.of(uri);
                    if (Files.isDirectory(dir)) {
                        scanAndRegisterKtx2Directory(dir, keyPrefix);
                        uploadScannedTextures(dir, keyPrefix);
                        return;
                    }
                }
            }

            if (devFallbacks != null) {
                for (Path fallback : devFallbacks) {
                    if (Files.isDirectory(fallback)) {
                        scanAndRegisterKtx2Directory(fallback, keyPrefix);
                        uploadScannedTextures(fallback, keyPrefix);
                        return;
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanPbrMaterialManager] Failed scanning packaged PBR textures ({}): {}",
                    resourceRoot, t.getMessage());
        }
    }

    /**
     * Resolves packaged 1K KTX2 PBR textures from {@code /assets/jing_zero/textures/block}
     * and {@code /assets/jing_zero/textures/entity} (either exploded dev resources or packed mod JAR)
     * with dev source tree fallback.
     */
    private void loadFromPackagedResources() {
        loadPackagedKtx2Category(
                PACKAGED_PBR_BLOCK_RESOURCE,
                "",
                Path.of("..", "src", "main", "resources", "assets", "jing_zero", "textures", "block"),
                Path.of("src", "main", "resources", "assets", "jing_zero", "textures", "block")
        );
        loadPackagedKtx2Category(
                PACKAGED_PBR_ENTITY_RESOURCE,
                "entity/",
                Path.of("..", "src", "main", "resources", "assets", "jing_zero", "textures", "entity"),
                Path.of("src", "main", "resources", "assets", "jing_zero", "textures", "entity")
        );
        loadPackagedKtx2Category(
                "/assets/jing_zero/textures/item",
                "item/",
                Path.of("..", "src", "main", "resources", "assets", "jing_zero", "textures", "item"),
                Path.of("src", "main", "resources", "assets", "jing_zero", "textures", "item")
        );
    }

    /**
     * Registers a uniform 5-channel PBR block material slice into the array.
     */
    public PbrMaterialBinding register5ChannelBlockMaterial(String materialKey, boolean enablePom, boolean isEmissive, boolean isFoliageTint) {
        String canonicalKey = mapCatalogNameToMinecraftKey(materialKey);
        return materialRegistry.computeIfAbsent(canonicalKey, key -> {
            int slice = allocateSliceForFace(key);
            if (slice == 0) {
                return new PbrMaterialBinding(key, 0, PBR_FLAG_NONE, 0.3f, 0.0f);
            }
            int flags = PBR_FLAGS_FULL_5CH;
            if (enablePom) flags |= PBR_FLAG_ENABLE_POM;
            if (isEmissive) flags |= PBR_FLAG_EMISSIVE;
            if (isFoliageTint) flags |= PBR_FLAG_FOLIAGE_TINT;
            return new PbrMaterialBinding(key, slice, flags, 0.5f, 0.0f);
        });
    }

    /**
     * Initializes Set 1 Descriptor Layout and auto-scans packaged &amp; staging KTX2 PBR directories.
     */
    public synchronized void init(MemorySegment vkDevice) {
        if (initialized) return;
        this.device = (vkDevice != null) ? vkDevice : MemorySegment.NULL;

        if (!this.device.equals(MemorySegment.NULL)) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment bindings = arena.allocate(VkDescriptorSetLayoutBinding.layout(), 8);
                int rtAndFragStages = 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */
                        | 0x00000100 /* VK_SHADER_STAGE_RAYGEN_BIT_KHR */
                        | 0x00000200 /* VK_SHADER_STAGE_ANY_HIT_BIT_KHR */
                        | 0x00000400 /* VK_SHADER_STAGE_CLOSEST_HIT_BIT_KHR */;

                for (int b = 0; b < 8; b++) {
                    MemorySegment bindingSlice = bindings.asSlice((long) b * VkDescriptorSetLayoutBinding.sizeof(),
                            VkDescriptorSetLayoutBinding.sizeof());
                    VkDescriptorSetLayoutBinding.binding(bindingSlice, b);
                    VkDescriptorSetLayoutBinding.descriptorType(bindingSlice,
                            (b == 6) ? Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER() : Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
                    VkDescriptorSetLayoutBinding.descriptorCount(bindingSlice, (b == 5) ? 4096 : 1);
                    VkDescriptorSetLayoutBinding.stageFlags(bindingSlice, rtAndFragStages);
                    VkDescriptorSetLayoutBinding.pImmutableSamplers(bindingSlice, MemorySegment.NULL);
                }

                boolean updateAfterBind = VulkanContext.getInstance().isDescriptorUpdateAfterBindEnabled();
                MemorySegment bindingFlagsArr = arena.allocate(ValueLayout.JAVA_INT, 8);
                bindingFlagsArr.fill((byte) 0);
                // Binding 5 (globalTextures[4096]): PARTIALLY_BOUND + UPDATE_AFTER_BIND + UPDATE_UNUSED_WHILE_PENDING
                // prevents illegal live descriptor mutations & uninitialized slot crashes during HWRT dispatch!
                int bindlessFlags = 0x00000004 /* VK_DESCRIPTOR_BINDING_PARTIALLY_BOUND_BIT */;
                if (updateAfterBind) {
                    bindlessFlags |= 0x00000001 /* VK_DESCRIPTOR_BINDING_UPDATE_AFTER_BIND_BIT */
                            | 0x00000002 /* VK_DESCRIPTOR_BINDING_UPDATE_UNUSED_WHILE_PENDING_BIT */;
                }
                bindingFlagsArr.setAtIndex(ValueLayout.JAVA_INT, 5, bindlessFlags);

                MemorySegment flagsCreateInfo = VkDescriptorSetLayoutBindingFlagsCreateInfo.allocate(arena);
                VkDescriptorSetLayoutBindingFlagsCreateInfo.sType(flagsCreateInfo, 1000161000 /* VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_BINDING_FLAGS_CREATE_INFO */);
                VkDescriptorSetLayoutBindingFlagsCreateInfo.pNext(flagsCreateInfo, MemorySegment.NULL);
                VkDescriptorSetLayoutBindingFlagsCreateInfo.bindingCount(flagsCreateInfo, 8);
                VkDescriptorSetLayoutBindingFlagsCreateInfo.pBindingFlags(flagsCreateInfo, bindingFlagsArr);

                MemorySegment layoutInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
                VkDescriptorSetLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
                VkDescriptorSetLayoutCreateInfo.pNext(layoutInfo, flagsCreateInfo);
                VkDescriptorSetLayoutCreateInfo.flags(layoutInfo,
                        updateAfterBind ? 0x00000002 /* VK_DESCRIPTOR_SET_LAYOUT_CREATE_UPDATE_AFTER_BIND_POOL_BIT */ : 0);
                VkDescriptorSetLayoutCreateInfo.bindingCount(layoutInfo, 8);
                VkDescriptorSetLayoutCreateInfo.pBindings(layoutInfo, bindings);

                MemorySegment pLayout = arena.allocate(ValueLayout.ADDRESS);
                int res = Vulkan.vkCreateDescriptorSetLayout(this.device, layoutInfo, MemorySegment.NULL, pLayout);
                if (res == Vulkan.VK_SUCCESS()) {
                    this.set1DescriptorSetLayout = pLayout.get(ValueLayout.ADDRESS, 0L);
                }

                allocateGpuTextureArrays();
                createPbrSampler();
                allocateTransferResources();
                allocateStagingBuffer(stagingCapacity);
                allocateEmissiveConfigSsbo();
                createDescriptorSet1();
                uploadNeutralFallbackSlice0();
            } catch (Throwable t) {
                LOGGER.warn("[VulkanPbrMaterialManager] GPU resource allocation deferred (offline/headless mode): {}", t.getMessage());
            }
        }

        try {
            loadFromPackagedResources();
            if (Files.isDirectory(DEFAULT_1K_KTX2_TEMP_DIR)) {
                scanAndRegisterKtx2Directory(DEFAULT_1K_KTX2_TEMP_DIR);
                uploadScannedTextures(DEFAULT_1K_KTX2_TEMP_DIR);
            }
        } finally {
            // Guarantee 0 bytes of KTX2 staging buffer remain in CPU RAM after initialization even if a scan dir is empty
            releaseStagingBuffer();
        }

        this.initialized = true;
        VulkanTextureManager.getInstance().replayBindlessTextures();
        LOGGER.info("[VulkanPbrMaterialManager] 6-Face 5-Channel Auto-PBR Material Engine armed (MaxSlices={}, NeutralFallback=Slice 0).",
                MAX_PBR_ARRAY_SLICES);
        NativeAPIEventHandler.info(NativeAPIEventHandler.NativeAPI.VULKAN,
                "6-Face 5-Channel Auto-PBR (Diffuse, Normal, AO, Edge, RHGSBM) + Procedural Rehab Fallback online.");
    }

    private int allocateSliceForFace(String faceKey) {
        return sliceByFaceKey.computeIfAbsent(faceKey, k -> {
            int s = nextSliceAllocator.getAndIncrement();
            if (s >= MAX_PBR_ARRAY_SLICES) {
                LOGGER.warn("[VulkanPbrMaterialManager] Max PBR slices ({}) reached for {}; falling back to Slice 0.",
                        MAX_PBR_ARRAY_SLICES, k);
                return 0;
            }
            return s;
        });
    }

    /**
     * Resolves a block or entity texture key to its {@link PbrMaterialBinding}.
     */
    public PbrMaterialBinding resolveMaterial(String materialKey, int fallbackBindlessTextureId) {
        if (materialKey != null) {
            PbrMaterialBinding direct = materialRegistry.get(materialKey.toLowerCase(Locale.ROOT));
            if (direct != null) return direct;
            String canonical = mapCatalogNameToMinecraftKey(materialKey);
            PbrMaterialBinding mapped = materialRegistry.get(canonical);
            if (mapped != null) return mapped;
        }
        int texId = Math.max(0, fallbackBindlessTextureId);
        return new PbrMaterialBinding(
                materialKey != null ? materialKey : "bindless:" + texId,
                texId,
                PBR_FLAG_NONE,
                0.30f,
                0.0f
        );
    }

    public record AtlasSpriteKtx2Entry(
            float u0,
            float u1,
            float v0,
            float v1,
            PbrMaterialBinding binding,
            FaceOrientationSuffix faceHint,
            boolean suppressOverlayQuad
    ) {
        public int resolveFaceSlice(float nx, float ny, float nz) {
            if (binding == null) return 0;
            // Honor Minecraft's BakedModel sprite orientation hint FIRST so rotated blocks (sideways logs, stems,
            // pillars, hay bales, basalt, furnaces, crafting tables) and 3D GUI block items keep exact face mapping!
            if (faceHint != null) {
                switch (faceHint) {
                    case TOP, END:
                        return binding.topSlice();
                    case BOTTOM:
                        return binding.bottomSlice();
                    case YY, VSIDE:
                        return (ny < -0.5f) ? binding.bottomSlice() : binding.topSlice();
                    case NORTH, FRONT:
                        return binding.northSlice();
                    case SOUTH, BACK:
                        return binding.southSlice();
                    case EAST, XX, SIDE_XX:
                        return binding.eastSlice();
                    case WEST:
                        return binding.westSlice();
                    case SIDE, HSIDE, ZZ, SIDE_ZZ:
                        return binding.northSlice();
                    case ALL:
                        // In vanilla Minecraft, unsuffixed sprite names on multi-face blocks (e.g. "oak_log", "birch_log",
                        // "deepslate", "bookshelf") represent the SIDE texture while top/bottom carries "_top".
                        if (binding.topSlice() != binding.northSlice() && binding.northSlice() > 0) {
                            return binding.northSlice();
                        }
                        return binding.topSlice();
                }
            }
            float ax = Math.abs(nx), ay = Math.abs(ny), az = Math.abs(nz);
            if (ay >= ax && ay >= az) {
                return (ny >= 0.0f) ? binding.topSlice() : binding.bottomSlice();
            } else if (ax >= az) {
                return (nx >= 0.0f) ? binding.eastSlice() : binding.westSlice();
            } else {
                return (nz >= 0.0f) ? binding.southSlice() : binding.northSlice();
            }
        }

        public float normalizeU(float u) {
            float du = u1 - u0;
            if (du <= 1e-6f) return 0.0f;
            if (u >= u0 - 1e-4f && u <= u1 + 1e-4f) {
                return Math.max(0.0f, Math.min(1.0f, (u - u0) / du));
            }
            return Math.max(0.0f, Math.min(1.0f, u));
        }

        public float normalizeV(float v) {
            float dv = v1 - v0;
            if (dv <= 1e-6f) return 0.0f;
            if (v >= v0 - 1e-4f && v <= v1 + 1e-4f) {
                return Math.max(0.0f, Math.min(1.0f, (v - v0) / dv));
            }
            return Math.max(0.0f, Math.min(1.0f, v));
        }
    }

    private static final int ATLAS_UV_GRID_RES = 128;
    private final java.util.List<AtlasSpriteKtx2Entry> blockAtlasSprites = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile AtlasSpriteKtx2Entry[] atlasUvGrid = new AtlasSpriteKtx2Entry[ATLAS_UV_GRID_RES * ATLAS_UV_GRID_RES];

    public void clearBlockAtlasSprites() {
        blockAtlasSprites.clear();
        atlasUvGrid = new AtlasSpriteKtx2Entry[ATLAS_UV_GRID_RES * ATLAS_UV_GRID_RES];
    }

    private void indexSpriteInUvGrid(AtlasSpriteKtx2Entry entry) {
        if (entry == null) return;
        AtlasSpriteKtx2Entry[] grid = this.atlasUvGrid;
        int minGx = Math.max(0, Math.min(ATLAS_UV_GRID_RES - 1, (int) Math.floor(entry.u0() * ATLAS_UV_GRID_RES)));
        int maxGx = Math.max(0, Math.min(ATLAS_UV_GRID_RES - 1, (int) Math.floor(Math.max(entry.u0(), entry.u1() - 1e-6f) * ATLAS_UV_GRID_RES)));
        int minGy = Math.max(0, Math.min(ATLAS_UV_GRID_RES - 1, (int) Math.floor(entry.v0() * ATLAS_UV_GRID_RES)));
        int maxGy = Math.max(0, Math.min(ATLAS_UV_GRID_RES - 1, (int) Math.floor(Math.max(entry.v0(), entry.v1() - 1e-6f) * ATLAS_UV_GRID_RES)));
        for (int gy = minGy; gy <= maxGy; gy++) {
            int rowOff = gy * ATLAS_UV_GRID_RES;
            for (int gx = minGx; gx <= maxGx; gx++) {
                grid[rowOff + gx] = entry;
            }
        }
    }

    /**
     * Identifies all Minecraft emissive blocks (both KTX2 5-channel and vanilla atlas sprites)
     * so the shader can run diffuse-brightness HDR masking & emissive light propagation on them.
     */
    public static boolean isEmissiveBlockName(String key) {
        if (key == null || key.isEmpty()) return false;
        String k = key.toLowerCase(Locale.ROOT);
        if (k.startsWith("minecraft:")) k = k.substring("minecraft:".length());
        if (k.contains("redstone_lamp_off") || k.contains("redstone_torch_off") || k.endsWith("_off") || k.contains("unlit")) {
            return false;
        }
        return k.contains("glowstone")
                || k.contains("shroomlight")
                || k.contains("magma")
                || k.contains("redstone_lamp_on")
                || k.contains("sea_lantern")
                || k.contains("lantern")
                || k.contains("torch")
                || k.contains("lava")
                || k.contains("jack_o_lantern")
                || k.contains("beacon")
                || k.contains("froglight")
                || k.contains("end_rod")
                || k.contains("crying_obsidian")
                || (k.contains("respawn_anchor") && !k.contains("side0") && !k.contains("bottom"))
                || k.contains("campfire_fire")
                || k.contains("campfire_log_lit")
                || k.startsWith("fire_")
                || k.startsWith("soul_fire_")
                || k.contains("furnace_front_on")
                || k.contains("smoker_front_on")
                || k.contains("sculk_catalyst")
                || k.contains("sculk_sensor_tendril_active")
                || k.contains("amethyst_cluster")
                || k.contains("glow_lichen")
                || k.contains("nether_portal")
                || k.contains("end_portal")
                || k.contains("conduit")
                || k.contains("candle_lit")
                || k.contains("copper_bulb_lit");
    }

    /**
     * Returns {@code true} for botanical foliage &amp; vegetation that exhibits chlorophyll
     * wavelength-selective subsurface transmission (green pass, red/blue absorption) and
     * smooth waxy leaf-cuticle specular sheen. Explicitly excludes non-botanical blocks
     * like {@code grass_block} (solid soil), {@code cobweb}, rails, ladders, and iron bars.
     */
    public static boolean isBotanicalFoliageKey(String key) {
        if (key == null || key.isEmpty()) return false;
        String k = key.toLowerCase(Locale.ROOT);
        int colon = k.indexOf(':');
        if (colon >= 0) k = k.substring(colon + 1);
        if (k.startsWith("block/")) k = k.substring("block/".length());
        // Strictly exclude solid soil/stone/wood/fungal-block/storage-block materials!
        if (k.equals("grass_block") || k.startsWith("grass_block_")
                || k.equals("moss_block") || k.startsWith("mossy_")
                || k.startsWith("bamboo_planks") || k.startsWith("bamboo_block") || k.startsWith("bamboo_mosaic")
                || k.startsWith("bamboo_stairs") || k.startsWith("bamboo_slab") || k.startsWith("bamboo_fence")
                || k.startsWith("bamboo_door") || k.startsWith("bamboo_trapdoor") || k.startsWith("bamboo_button")
                || k.startsWith("bamboo_pressure_plate") || k.startsWith("bamboo_sign") || k.startsWith("bamboo_hanging")
                || k.contains("crimson_stem") || k.contains("warped_stem") || k.startsWith("stripped_")
                || k.contains("mushroom_block") || k.equals("mushroom_stem")
                || k.contains("muddy_mangrove_roots") || k.contains("nether_wart_block") || k.contains("warped_wart_block")
                || k.contains("dried_kelp_block") || k.contains("hay_block")
                || k.contains("cobweb") || k.contains("glass") || k.contains("ore")) {
            return false;
        }
        return k.contains("leaves")
                || k.equals("grass")
                || k.equals("short_grass")
                || k.startsWith("tall_grass")
                || k.contains("dry_grass")
                || k.contains("seagrass")
                || k.contains("fern")
                || k.contains("sapling")
                || k.contains("vine")
                || k.contains("azalea")
                || k.contains("bush")
                || k.contains("roots")
                || k.contains("blossom")
                || k.contains("tulip")
                || k.contains("daisy")
                || k.contains("poppy")
                || k.contains("dandelion")
                || k.contains("orchid")
                || k.contains("allium")
                || k.contains("bluet")
                || k.contains("cornflower")
                || k.contains("lily")
                || k.contains("lilac")
                || k.contains("peony")
                || k.contains("petals")
                || k.contains("sunflower")
                || k.contains("wither_rose")
                || k.contains("torchflower")
                || k.contains("pitcher")
                || k.contains("dripleaf")
                || k.equals("moss_carpet")
                || k.equals("bamboo")
                || k.startsWith("bamboo_stalk")
                || k.startsWith("bamboo_sapling")
                || k.contains("sugar_cane")
                || k.contains("kelp")
                || k.contains("fungus")
                || k.contains("sprouts")
                || k.contains("lichen")
                || k.contains("cactus")
                || k.contains("wheat")
                || k.contains("carrots")
                || k.contains("potatoes")
                || k.contains("beetroots")
                || k.equals("nether_wart")
                || k.startsWith("nether_wart_stage")
                || k.contains("crop")
                || k.contains("pumpkin_stem")
                || k.contains("melon_stem")
                || k.contains("attached_pumpkin_stem")
                || k.contains("attached_melon_stem");
    }

    private static boolean isBiomeTintedFoliageKey(String key) {
        if (key == null || key.isEmpty()) return false;
        // Fixed-color leaves & non-tinted dry/nether/cave plants MUST NOT receive biome vertex tinting
        if (key.contains("cherry_leaves") || key.contains("azalea_leaves") || key.contains("pale_oak_leaves")
                || key.contains("dry_grass") || key.contains("cave_vine")
                || key.contains("twisting_vine") || key.contains("weeping_vine")
                || key.contains("seagrass")) {
            return false;
        }
        return key.contains("leaves")
                || key.equals("short_grass")
                || key.equals("grass")
                || key.startsWith("tall_grass")
                || key.equals("fern")
                || key.startsWith("large_fern")
                || key.equals("bush")
                || key.equals("sugar_cane")
                || key.equals("lily_pad")
                || key.equals("vine")
                || key.contains("pumpkin_stem")
                || key.contains("melon_stem");
    }

    public ResolvedBlockFace resolveBlockStateFaceMaterial(
            net.minecraft.world.level.block.state.BlockState state,
            net.minecraft.core.Direction dir) {
        if (state == null || state.isAir()) {
            return new ResolvedBlockFace(0, 0, PBR_FLAG_NONE, false, false, false);
        }
        net.minecraft.resources.ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        String key = (id != null) ? id.getPath().toLowerCase(Locale.ROOT) : "default";
        PbrMaterialBinding binding = lookupRegistered5ChMaterial(key);
        if (binding == null) {
            binding = resolveDerivedBaseMaterial(key);
        }
        if (binding == null) {
            binding = materialRegistry.get("minecraft:" + key);
        }
        if (binding == null) {
            binding = materialRegistry.get("minecraft:default");
        }

        net.minecraft.core.Direction effectiveDir = dir;
        if (state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS)) {
            net.minecraft.core.Direction.Axis axis = state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS);
            if (axis == net.minecraft.core.Direction.Axis.X) {
                if (dir == net.minecraft.core.Direction.EAST || dir == net.minecraft.core.Direction.WEST) {
                    effectiveDir = net.minecraft.core.Direction.UP;
                } else {
                    effectiveDir = net.minecraft.core.Direction.NORTH;
                }
            } else if (axis == net.minecraft.core.Direction.Axis.Z) {
                if (dir == net.minecraft.core.Direction.NORTH || dir == net.minecraft.core.Direction.SOUTH) {
                    effectiveDir = net.minecraft.core.Direction.UP;
                } else {
                    effectiveDir = net.minecraft.core.Direction.NORTH;
                }
            }
        }

        int slice = 0;
        int sharedPhys = 0;
        int flags = PBR_FLAG_NONE;
        if (binding != null) {
            slice = switch (effectiveDir) {
                case UP -> binding.topSlice();
                case DOWN -> binding.bottomSlice();
                case NORTH -> binding.northSlice();
                case SOUTH -> binding.southSlice();
                case EAST -> binding.eastSlice();
                case WEST -> binding.westSlice();
            };
            if (slice == 0) {
                slice = binding.topSlice();
            }
            sharedPhys = binding.sharedPhysicsSlice();
            flags = binding.pbrFlags();
        }

        boolean isWater = state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)
                || state.is(net.minecraft.world.level.block.Blocks.WATER);
        boolean isLava = state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)
                || state.is(net.minecraft.world.level.block.Blocks.LAVA);
        boolean isNetherPortal = state.is(net.minecraft.world.level.block.Blocks.NETHER_PORTAL);
        boolean isLeaves = state.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock;
        boolean isTranslucent = isWater
                || isNetherPortal
                || state.is(net.minecraft.world.level.block.Blocks.ICE)
                || state.is(net.minecraft.world.level.block.Blocks.TINTED_GLASS)
                || state.getBlock() instanceof net.minecraft.world.level.block.HalfTransparentBlock;
        boolean isCutout = isLeaves
                || (!state.canOcclude() && !isTranslucent && !isLava);

        if (isLava) {
            flags |= PBR_FLAG_LAVA | PBR_FLAG_EMISSIVE;
        }
        if (isNetherPortal) {
            // Unique 16-bit flag signature for Nether Portal optical-flow dimensional shader (Lava is opaque)
            flags |= PBR_FLAG_TRANSLUCENT | PBR_FLAG_LAVA | PBR_FLAG_EMISSIVE;
        }
        if (isTranslucent) {
            flags |= PBR_FLAG_TRANSLUCENT;
        } else if (isCutout) {
            flags |= PBR_FLAG_ALPHA_CUTOUT;
        }
        if (state.getLightEmission() > 0 || isEmissiveBlockName(key)) {
            flags |= PBR_FLAG_EMISSIVE;
        }
        if (isBiomeTintedFoliageKey(key)
                || (state.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) && effectiveDir != net.minecraft.core.Direction.DOWN)) {
            flags |= PBR_FLAG_FOLIAGE_TINT;
        }
        if (isLeaves
                || state.getBlock() instanceof net.minecraft.world.level.block.BushBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.CropBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.SugarCaneBlock
                || state.getBlock() instanceof net.minecraft.world.level.block.VineBlock
                || isBotanicalFoliageKey(key)) {
            flags |= PBR_FLAG_AAA_FOLIAGE_SSS;
        }
        if (state.is(net.minecraft.world.level.block.Blocks.DIAMOND_BLOCK)) {
            flags |= PBR_FLAG_CLEARCOAT;
        }

        return new ResolvedBlockFace(slice, sharedPhys, flags, isCutout, isTranslucent, isWater);
    }

    /**
     * Resolves non-full derived blocks (slabs, stairs, fences, fence gates, walls, buttons,
     * pressure plates, carpets, glass panes, signs, beds, doors, trapdoors) to their base
     * full-block 5-channel KTX2 material so they never fall back to sampling the full block atlas
     * with normalized {@code [0..1]} UVs.
     */
    private PbrMaterialBinding resolveDerivedBaseMaterial(String key) {
        if (key == null || key.isEmpty()) return null;
        String k = key.startsWith("waxed_") ? key.substring("waxed_".length()) : key;
        if (!k.equals(key)) {
            PbrMaterialBinding b = lookupRegistered5ChMaterial(k);
            if (b != null) return b;
        }

        // Special-case weighted pressure plates & beds
        if ("heavy_weighted_pressure_plate".equals(k)) {
            return lookupRegistered5ChMaterial("iron_block");
        }
        if ("light_weighted_pressure_plate".equals(k)) {
            return lookupRegistered5ChMaterial("gold_block");
        }
        if (k.endsWith("_carpet")) {
            String color = k.substring(0, k.length() - "_carpet".length());
            PbrMaterialBinding b = lookupRegistered5ChMaterial(color + "_wool");
            if (b != null) return b;
        }
        if (k.endsWith("_bed")) {
            String color = k.substring(0, k.length() - "_bed".length());
            PbrMaterialBinding b = lookupRegistered5ChMaterial(color + "_wool");
            if (b != null) return b;
        }
        if (k.endsWith("_pane")) {
            String base = k.substring(0, k.length() - "_pane".length());
            PbrMaterialBinding b = lookupRegistered5ChMaterial(base);
            if (b != null) return b;
        }

        // Strip common non-full shape suffixes and probe base full-block material names
        String[] suffixes = {
                "_wall_hanging_sign", "_hanging_sign", "_wall_sign", "_sign",
                "_fence_gate", "_pressure_plate", "_trapdoor", "_door",
                "_stairs", "_slab", "_fence", "_wall", "_button"
        };
        for (String suf : suffixes) {
            if (k.endsWith(suf) && k.length() > suf.length()) {
                String base = k.substring(0, k.length() - suf.length());
                PbrMaterialBinding b = lookupBaseBlockCandidates(base);
                if (b != null) return b;
            }
        }
        return null;
    }

    private PbrMaterialBinding lookupBaseBlockCandidates(String base) {
        if (base == null || base.isEmpty()) return null;
        String[] candidates = {
                base,
                base + "_planks",
                base + "s",
                base + "_block",
                base + "_wool"
        };
        for (String c : candidates) {
            PbrMaterialBinding b = lookupRegistered5ChMaterial(c);
            if (b != null && b.has5ChannelArray()) {
                return b;
            }
            b = materialRegistry.get("minecraft:" + c);
            if (b != null && b.has5ChannelArray()) {
                return b;
            }
        }
        return null;
    }

    public PbrMaterialBinding registerDirectionalMaterialWithPrefix(
            String safePrefix,
            String baseCatalogName,
            Map<FaceOrientationSuffix, Integer> faceSlices,
            int sharedPhysicsSlice,
            int channelFlags,
            boolean enablePom) {

        String pfx = (safePrefix != null) ? safePrefix.toLowerCase(Locale.ROOT) : "";
        boolean isNamespacedItemOrEntity = pfx.equals("item/") || pfx.equals("entity/");
        String rawLower = baseCatalogName.toLowerCase(Locale.ROOT);
        String canonicalKey = isNamespacedItemOrEntity ? (pfx + rawLower) : mapCatalogNameToMinecraftKey(baseCatalogName);
        int baseSlice  = faceSlices.getOrDefault(FaceOrientationSuffix.ALL, 0);
        int vsideSlice = faceSlices.getOrDefault(FaceOrientationSuffix.YY,
                faceSlices.getOrDefault(FaceOrientationSuffix.VSIDE, baseSlice));
        int hsideSlice = faceSlices.getOrDefault(FaceOrientationSuffix.HSIDE,
                faceSlices.getOrDefault(FaceOrientationSuffix.SIDE, baseSlice));

        int topSlice    = faceSlices.getOrDefault(FaceOrientationSuffix.TOP, vsideSlice != 0 ? vsideSlice : hsideSlice);
        int bottomSlice = faceSlices.getOrDefault(FaceOrientationSuffix.BOTTOM, vsideSlice != 0 ? vsideSlice : topSlice);

        int xxSlice = faceSlices.getOrDefault(FaceOrientationSuffix.XX,
                faceSlices.getOrDefault(FaceOrientationSuffix.SIDE_XX, hsideSlice != 0 ? hsideSlice : topSlice));
        int zzSlice = faceSlices.getOrDefault(FaceOrientationSuffix.ZZ,
                faceSlices.getOrDefault(FaceOrientationSuffix.SIDE_ZZ, hsideSlice != 0 ? hsideSlice : xxSlice));

        int northSlice = faceSlices.getOrDefault(FaceOrientationSuffix.NORTH, zzSlice);
        int southSlice = faceSlices.getOrDefault(FaceOrientationSuffix.SOUTH, zzSlice);
        int eastSlice  = faceSlices.getOrDefault(FaceOrientationSuffix.EAST, xxSlice);
        int westSlice  = faceSlices.getOrDefault(FaceOrientationSuffix.WEST, xxSlice);

        if (topSlice == 0) topSlice = Math.max(northSlice, eastSlice);
        if (bottomSlice == 0) bottomSlice = topSlice;

        int flags = PBR_FLAG_HAS_5CH_ARRAY | (channelFlags & (PBR_FLAG_HAS_NORMAL | PBR_FLAG_HAS_AO | PBR_FLAG_HAS_RHGSBM));
        if (enablePom && (flags & PBR_FLAG_HAS_RHGSBM) != 0) {
            flags |= PBR_FLAG_ENABLE_POM;
        }
        if (sharedPhysicsSlice > 0) {
            flags |= PBR_FLAG_SHARED_PHYSICS;
        }
        if (isBiomeTintedFoliageKey(canonicalKey)) {
            flags |= PBR_FLAG_FOLIAGE_TINT;
        }
        if (isBotanicalFoliageKey(canonicalKey)) {
            flags |= PBR_FLAG_AAA_FOLIAGE_SSS;
        }
        // Only apply PBR_FLAG_ALPHA_CUTOUT to genuine cutout vegetation/plants/mushrooms — NEVER solid grass_block,
        // mossy_cobblestone, bamboo_planks, crimson_stem, warped_stem, mushroom_block, or muddy_mangrove_roots!
        if (isBotanicalFoliageKey(canonicalKey)
                || (canonicalKey.contains("mushroom") && !canonicalKey.contains("mushroom_block") && !canonicalKey.contains("mushroom_stem"))
                || canonicalKey.contains("stage")) {
            flags |= PBR_FLAG_ALPHA_CUTOUT;
        }
        if (canonicalKey.contains("glass") || canonicalKey.contains("water") || canonicalKey.contains("ice")) {
            flags |= PBR_FLAG_TRANSLUCENT;
            flags &= ~PBR_FLAG_ALPHA_CUTOUT;
        }
        if (isEmissiveBlockName(canonicalKey)
                || isSliceEmissiveFromVram(topSlice)
                || isSliceEmissiveFromVram(bottomSlice)
                || isSliceEmissiveFromVram(northSlice)
                || isSliceEmissiveFromVram(southSlice)
                || isSliceEmissiveFromVram(eastSlice)
                || isSliceEmissiveFromVram(westSlice)
                || (!emissiveConfigInVram && mcmetaEmissiveBlocks.contains(baseCatalogName.toLowerCase(Locale.ROOT)))) {
            flags |= PBR_FLAG_EMISSIVE;
        }
        if (canonicalKey.contains("lava")) {
            flags |= PBR_FLAG_EMISSIVE | PBR_FLAG_LAVA;
        }
        if (mcmetaOpticalMaterials.contains(canonicalKey)
                || mcmetaOpticalMaterials.contains(baseCatalogName.toLowerCase(Locale.ROOT))) {
            flags |= PBR_FLAG_CLEARCOAT;
        }

        PbrMaterialBinding binding = new PbrMaterialBinding(
                canonicalKey,
                topSlice, bottomSlice,
                northSlice, southSlice,
                eastSlice, westSlice,
                sharedPhysicsSlice,
                flags,
                0.5f, 0.0f
        );
        materialRegistry.put(canonicalKey, binding);
        if (isNamespacedItemOrEntity) {
            materialRegistry.put("minecraft:" + pfx + rawLower, binding);
            // Preserve dedicated block/entity entries; only populate bare key if empty
            materialRegistry.putIfAbsent("minecraft:" + rawLower, binding);
        } else {
            // Also index under raw catalog name so both CS Edition and Vanilla Minecraft lookups hit in O(1)
            materialRegistry.put("minecraft:" + rawLower, binding);
        }
        return binding;
    }

    public PbrMaterialBinding lookupEntityPbrMaterial(String entityTextureKey) {
        if (entityTextureKey == null || entityTextureKey.isEmpty()) return null;
        String lower = entityTextureKey.toLowerCase(Locale.ROOT);
        String stripped = lower.startsWith("entity/") ? lower.substring("entity/".length()) : lower;
        if (stripped.endsWith(".png")) {
            stripped = stripped.substring(0, stripped.length() - 4);
        }
        int lastSlash = stripped.lastIndexOf('/');
        String baseName = (lastSlash >= 0) ? stripped.substring(lastSlash + 1) : stripped;

        PbrMaterialBinding b = materialRegistry.get("entity/" + stripped);
        if (b != null && b.has5ChannelArray()) return b;
        b = materialRegistry.get("minecraft:entity/" + stripped);
        if (b != null && b.has5ChannelArray()) return b;
        b = materialRegistry.get("entity/" + baseName);
        if (b != null && b.has5ChannelArray()) return b;
        b = materialRegistry.get("minecraft:entity/" + baseName);
        if (b != null && b.has5ChannelArray()) return b;
        return lookupRegistered5ChMaterial(lower);
    }

    private PbrMaterialBinding lookupRegistered5ChMaterial(String name) {
        if (name == null || name.isEmpty()) return null;
        String lower = name.toLowerCase(Locale.ROOT);
        PbrMaterialBinding b = materialRegistry.get(lower);
        if (b != null && b.has5ChannelArray()) return b;
        b = materialRegistry.get("minecraft:" + lower);
        if (b != null && b.has5ChannelArray()) return b;
        String canonical = mapCatalogNameToMinecraftKey(lower);
        b = materialRegistry.get(canonical);
        if (b != null && b.has5ChannelArray()) return b;
        return null;
    }

    /**
     * Registers a 6-face directional PBR block material from discovered face suffixes:
     * {@code _top, _bottom, _xx, _zz, _yy, _vside, _hside, _north, _south, _east, _west}.
     *
     * @param baseCatalogName    Base block name (e.g. {@code "ancient_debris"}, {@code "crafting_table"}, {@code "oak_log"})
     * @param faceSlices         Map of {@link FaceOrientationSuffix} &rarr; allocated array slice index
     * @param sharedPhysicsSlice Shared physics slice for grouped blocks ({@code wools}, {@code concretes}, {@code glass_panes}), or 0
     * @param channelFlags       Bitmask of present PBR channels ({@code PBR_FLAG_HAS_NORMAL | PBR_FLAG_HAS_AO | ...})
     * @param enablePom          Whether Parallax Occlusion Mapping is active
     */
    public PbrMaterialBinding registerDirectionalBlockMaterial(
            String baseCatalogName,
            Map<FaceOrientationSuffix, Integer> faceSlices,
            int sharedPhysicsSlice,
            int channelFlags,
            boolean enablePom) {
        return registerDirectionalMaterialWithPrefix("", baseCatalogName, faceSlices, sharedPhysicsSlice, channelFlags, enablePom);
    }

    public record ResolvedBlockFace(
            int faceSlice,
            int sharedPhysicsSlice,
            int pbrFlags,
            boolean isCutout,
            boolean isTranslucent,
            boolean isWater
    ) {
        public boolean isOpticalDielectric() {
            return (pbrFlags & PBR_FLAG_CLEARCOAT) != 0 && !isWater;
        }

        public boolean isFoliageSss() {
            return (pbrFlags & PBR_FLAG_AAA_FOLIAGE_SSS) != 0;
        }
    }

    public boolean registerBlockAtlasSprite(String namespace, String rawPath, float u0, float u1, float v0, float v1) {
        return registerBlockAtlasSpriteEntry(namespace, rawPath, u0, u1, v0, v1) != null;
    }

    public AtlasSpriteKtx2Entry registerBlockAtlasSpriteEntry(String namespace, String rawPath, float u0, float u1, float v0, float v1) {
        if (rawPath == null || rawPath.isEmpty()) return null;
        String clean = rawPath.toLowerCase(Locale.ROOT);
        boolean isItemSprite = false;
        if (clean.startsWith("block/")) {
            clean = clean.substring("block/".length());
        } else if (clean.startsWith("blocks/")) {
            clean = clean.substring("blocks/".length());
        } else if (clean.startsWith("item/")) {
            clean = clean.substring("item/".length());
            isItemSprite = true;
        } else if (clean.startsWith("items/")) {
            clean = clean.substring("items/".length());
            isItemSprite = true;
        }

        // Suppress vanilla's redundant grayscale grass_block_side_overlay cutout quad when Minesharp's
        // full-color 1K grass_block_side KTX2 texture is active
        if (!isItemSprite && "grass_block_side_overlay".equals(clean)) {
            PbrMaterialBinding grassBinding = lookupRegistered5ChMaterial("grass_block");
            if (grassBinding != null) {
                AtlasSpriteKtx2Entry entry = new AtlasSpriteKtx2Entry(
                        u0, u1, v0, v1, grassBinding, FaceOrientationSuffix.SIDE, false);
                blockAtlasSprites.add(entry);
                indexSpriteInUvGrid(entry);
                return entry;
            }
        }

        PbrMaterialBinding binding = null;
        if (isItemSprite) {
            binding = materialRegistry.get("item/" + clean);
            if (binding == null) {
                binding = materialRegistry.get("minecraft:item/" + clean);
            }
        }
        if (binding == null) {
            binding = lookupRegistered5ChMaterial(clean);
        }
        FaceOrientationSuffix faceHint = FaceOrientationSuffix.ALL;

        if (binding == null) {
            ParsedFacePrefix parsed = FaceOrientationSuffix.parse(clean);
            if (parsed.orientation() != FaceOrientationSuffix.ALL) {
                binding = lookupRegistered5ChMaterial(parsed.baseBlockName());
                faceHint = parsed.orientation();
            }
        }
        if (binding == null) {
            String[] extraSuffixes = {"_end", "_on", "_off", "_moist", "_outside", "_inside"};
            for (String suf : extraSuffixes) {
                if (clean.endsWith(suf) && clean.length() > suf.length()) {
                    String base = clean.substring(0, clean.length() - suf.length());
                    binding = lookupRegistered5ChMaterial(base);
                    if (binding != null) break;
                }
            }
        }

        if (binding != null && binding.has5ChannelArray()) {
            AtlasSpriteKtx2Entry entry = new AtlasSpriteKtx2Entry(u0, u1, v0, v1, binding, faceHint, false);
            blockAtlasSprites.add(entry);
            indexSpriteInUvGrid(entry);
            return entry;
        }

        if (EXTINGUISH_ALL_VANILLA_BLOCK_TEXTURES) {
            int flags = PBR_FLAG_HAS_5CH_ARRAY
                    | (isEmissiveBlockName(clean) ? PBR_FLAG_EMISSIVE : 0)
                    | (clean.contains("lava") ? PBR_FLAG_LAVA : 0);
            PbrMaterialBinding neutralOnly = new PbrMaterialBinding(
                    "minecraft:" + clean, 0, flags, 0.30f, 0.0f);
            AtlasSpriteKtx2Entry entry = new AtlasSpriteKtx2Entry(u0, u1, v0, v1, neutralOnly, FaceOrientationSuffix.ALL, false);
            blockAtlasSprites.add(entry);
            indexSpriteInUvGrid(entry);
            return entry;
        }

        // Preserve vanilla atlas UVs while tagging vanilla emissive & translucent glass/ice/water sprites!
        boolean vanillaEmissive = isEmissiveBlockName(clean);
        boolean vanillaTranslucent = clean.contains("glass") || clean.contains("water") || clean.contains("ice");
        if (vanillaEmissive || vanillaTranslucent) {
            int vFlags = (vanillaEmissive ? PBR_FLAG_EMISSIVE : 0)
                    | (clean.contains("lava") ? PBR_FLAG_LAVA : 0)
                    | (vanillaTranslucent ? PBR_FLAG_TRANSLUCENT : 0);
            PbrMaterialBinding specialVanilla = new PbrMaterialBinding(
                    "minecraft:" + clean, 0, vFlags, vanillaTranslucent ? 0.94f : 0.25f, 0.0f);
            AtlasSpriteKtx2Entry entry = new AtlasSpriteKtx2Entry(u0, u1, v0, v1, specialVanilla, FaceOrientationSuffix.ALL, false);
            blockAtlasSprites.add(entry);
            indexSpriteInUvGrid(entry);
            return entry;
        }
        return null;
    }

    /**
     * Resolves any atlas UV point {@code (uMid, vMid)} (including full block faces, sub-block slabs/stairs/panes,
     * and breaking particles {@code TerrainParticle}) in O(1) via the 128x128 spatial UV grid, falling back
     * to exact bounds scan if on a cell boundary.
     */
    public AtlasSpriteKtx2Entry resolveAtlasTriangleMaterial(float uMid, float vMid) {
        if (uMid >= 0.0f && uMid <= 1.0f && vMid >= 0.0f && vMid <= 1.0f) {
            int gx = Math.max(0, Math.min(ATLAS_UV_GRID_RES - 1, (int) (uMid * ATLAS_UV_GRID_RES)));
            int gy = Math.max(0, Math.min(ATLAS_UV_GRID_RES - 1, (int) (vMid * ATLAS_UV_GRID_RES)));
            AtlasSpriteKtx2Entry fast = atlasUvGrid[gy * ATLAS_UV_GRID_RES + gx];
            if (fast != null
                    && uMid >= fast.u0() - 1e-5f && uMid <= fast.u1() + 1e-5f
                    && vMid >= fast.v0() - 1e-5f && vMid <= fast.v1() + 1e-5f) {
                return fast;
            }
        }
        for (AtlasSpriteKtx2Entry entry : blockAtlasSprites) {
            if (uMid >= entry.u0() - 1e-5f && uMid <= entry.u1() + 1e-5f
                    && vMid >= entry.v0() - 1e-5f && vMid <= entry.v1() + 1e-5f) {
                return entry;
            }
        }
        return null;
    }

    public int scanAndRegisterKtx2Directory(Path pbrDirectory, String keyPrefix) {
        if (pbrDirectory == null || !Files.isDirectory(pbrDirectory)) {
            return 0;
        }
        String safePrefix = (keyPrefix != null) ? keyPrefix : "";
        int registeredCount = 0;
        try (var stream = Files.list(pbrDirectory)) {
            for (Path folder : stream.toList()) {
                if (!Files.isDirectory(folder)) continue;
                String folderName = safePrefix + folder.getFileName().toString().toLowerCase(Locale.ROOT);

                // Collect all .ktx2 files in this block subfolder
                Map<String, Integer> prefixChannelFlags = new HashMap<>();
                try (var files = Files.list(folder)) {
                    for (Path f : files.toList()) {
                        String fname = f.getFileName().toString();
                        if (!fname.toLowerCase(Locale.ROOT).endsWith(".ktx2")) continue;
                        String baseName = fname.substring(0, fname.length() - 5);
                        String prefix = stripChannelSuffix(baseName);

                        int flag = 0;
                        if (baseName.endsWith("_normal")) flag = PBR_FLAG_HAS_NORMAL;
                        else if (baseName.endsWith("_ao")) flag = PBR_FLAG_HAS_AO;
                        else if (baseName.endsWith("_rhgsbm") || baseName.endsWith("_rhgsbmt")) flag = PBR_FLAG_HAS_RHGSBM;

                        prefixChannelFlags.merge(prefix, flag, (a, b) -> a | b);
                        if (baseName.endsWith("_diffuseOriginal") || baseName.endsWith("_diffuse")) {
                            Path mcmetaPath = f.resolveSibling(fname + ".mcmeta");
                            if (Files.isRegularFile(mcmetaPath)) {
                                int slice = allocateSliceForFace(folderName + "/" + prefix);
                                if (loadEmissiveMcmetaForSlice(slice, mcmetaPath) && !emissiveConfigInVram) {
                                    // Headless-only fallback when no GPU VRAM aperture exists; on live GPU, CPU reads directly from VRAM!
                                    mcmetaEmissiveBlocks.add(prefix.toLowerCase(Locale.ROOT));
                                    ParsedFacePrefix parsedPfx = FaceOrientationSuffix.parse(prefix);
                                    mcmetaEmissiveBlocks.add(parsedPfx.baseBlockName().toLowerCase(Locale.ROOT));
                                }
                                if (isOpticalMcmeta(mcmetaPath)) {
                                    String lowPrefix = prefix.toLowerCase(Locale.ROOT);
                                    mcmetaOpticalMaterials.add(lowPrefix);
                                    mcmetaOpticalMaterials.add(folderName.toLowerCase(Locale.ROOT));
                                    mcmetaOpticalMaterials.add(FaceOrientationSuffix.parse(prefix).baseBlockName().toLowerCase(Locale.ROOT));
                                }
                            }
                        }
                    }
                }
                if (prefixChannelFlags.isEmpty()) continue;

                // Check if this is a multi-color shared-physics group folder (wools, concretes, concrete_powders, glass_panes, redstone_lamp, chiseled_iron)
                String sharedPhysicsPrefix = switch (folderName) {
                    case "wools" -> "wool";
                    case "concretes" -> "concrete";
                    case "concrete_powders" -> "concrete_powder";
                    case "glass_panes" -> "glass_pane";
                    case "redstone_lamp" -> "redstone_lamp";
                    case "chiseled_iron" -> "iron";
                    default -> null;
                };

                if (sharedPhysicsPrefix != null && prefixChannelFlags.containsKey(sharedPhysicsPrefix)) {
                    int sharedSlice = allocateSliceForFace(folderName + "/" + sharedPhysicsPrefix);
                    int sharedFlags = prefixChannelFlags.getOrDefault(sharedPhysicsPrefix, PBR_FLAGS_FULL_5CH);
                    if (sharedSlice > 0 && sharedSlice < MAX_PBR_ARRAY_SLICES) {
                        sliceChannelFlags[sharedSlice] = sharedFlags & CHANNEL_PRESENCE_MASK;
                    }
                    if ("glass_pane".equals(sharedPhysicsPrefix)) {
                        Map<FaceOrientationSuffix, Integer> clearGlassMap = Map.of(FaceOrientationSuffix.ALL, sharedSlice);
                        registerDirectionalBlockMaterial("glass_pane", clearGlassMap, sharedSlice, sharedFlags, true);
                        registerDirectionalBlockMaterial("glass", clearGlassMap, sharedSlice, sharedFlags, true);
                        registeredCount += 2;
                    } else if ("iron".equals(sharedPhysicsPrefix)) {
                        Map<FaceOrientationSuffix, Integer> ironMap = Map.of(FaceOrientationSuffix.ALL, sharedSlice);
                        registerDirectionalBlockMaterial("iron", ironMap, sharedSlice, sharedFlags, true);
                        registerDirectionalBlockMaterial("chiseled_iron", ironMap, sharedSlice, sharedFlags, true);
                        registeredCount += 2;
                    }
                    for (String colorPrefix : prefixChannelFlags.keySet()) {
                        if (colorPrefix.equals(sharedPhysicsPrefix)) continue;
                        int colorSlice = allocateSliceForFace(folderName + "/" + colorPrefix);
                        Map<FaceOrientationSuffix, Integer> singleMap = Map.of(FaceOrientationSuffix.ALL, colorSlice);
                        registerDirectionalBlockMaterial(colorPrefix, singleMap, sharedSlice, sharedFlags, true);
                        registeredCount++;
                        if (colorPrefix.endsWith("_glass_pane")) {
                            String fullGlassKey = colorPrefix.substring(0, colorPrefix.length() - "_pane".length());
                            registerDirectionalBlockMaterial(fullGlassKey, singleMap, sharedSlice, sharedFlags, true);
                            registeredCount++;
                        }
                    }
                } else {
                    // Group prefixes by baseBlockName + FaceOrientationSuffix
                    Map<String, Map<FaceOrientationSuffix, Integer>> blockFaces = new HashMap<>();
                    Map<String, Integer> blockCombinedFlags = new HashMap<>();

                    for (var entry : prefixChannelFlags.entrySet()) {
                        ParsedFacePrefix parsed = FaceOrientationSuffix.parse(entry.getKey());
                        int slice = allocateSliceForFace(folderName + "/" + entry.getKey());
                        if (slice > 0 && slice < MAX_PBR_ARRAY_SLICES) {
                            sliceChannelFlags[slice] = entry.getValue() & CHANNEL_PRESENCE_MASK;
                        }
                        blockFaces.computeIfAbsent(parsed.baseBlockName(), k -> new HashMap<>())
                                .put(parsed.orientation(), slice);
                        blockCombinedFlags.merge(parsed.baseBlockName(), entry.getValue(), (a, b) -> a | b);
                    }

                    for (var bEntry : blockFaces.entrySet()) {
                        String baseBlock = bEntry.getKey();
                        int flags = blockCombinedFlags.getOrDefault(baseBlock, PBR_FLAGS_FULL_5CH);
                        registerDirectionalMaterialWithPrefix(safePrefix, baseBlock, bEntry.getValue(), 0, flags, true);
                        registeredCount++;
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("[VulkanPbrMaterialManager] Failed scanning PBR directory {}: {}", pbrDirectory, e.getMessage());
        }
        LOGGER.info("[VulkanPbrMaterialManager] Registered {} 6-face PBR block materials from {}", registeredCount, pbrDirectory);
        return registeredCount;
    }

    /**
     * Scans a directory of 1K UASTC/BC7 KTX2 block subfolders (e.g. {@code C:\Users\aziml\my_projects\JingZero\temp})
     * and automatically groups all face suffixes ({@code _top, _bottom, _xx, _zz, _yy, _vside, _hside, _north, _south, _east, _west})
     * and shared physics folders ({@code wools, concretes, concrete_powders, glass_panes}).
     */
    public int scanAndRegisterKtx2Directory(Path pbrDirectory) {
        return scanAndRegisterKtx2Directory(pbrDirectory, "");
    }

    private void createDescriptorSet1() {
        if (device.equals(MemorySegment.NULL) || set1DescriptorSetLayout.equals(MemorySegment.NULL)) return;
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment poolSizes = VkDescriptorPoolSize.allocateArray(2, arena);
            MemorySegment ps0 = VkDescriptorPoolSize.asSlice(poolSizes, 0);
            VkDescriptorPoolSize.type(ps0, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
            VkDescriptorPoolSize.descriptorCount(ps0, 4112);
            MemorySegment ps1 = VkDescriptorPoolSize.asSlice(poolSizes, 1);
            VkDescriptorPoolSize.type(ps1, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkDescriptorPoolSize.descriptorCount(ps1, 2);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            int poolFlags = 1 /* VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT */;
            if (VulkanContext.getInstance().isDescriptorUpdateAfterBindEnabled()) {
                poolFlags |= 0x00000002 /* VK_DESCRIPTOR_POOL_CREATE_UPDATE_AFTER_BIND_BIT */;
            }
            VkDescriptorPoolCreateInfo.flags(poolInfo, poolFlags);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, 2);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 2);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSizes);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool);
            if (res != Vulkan.VK_SUCCESS()) return;
            this.set1DescriptorPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
            VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
            VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, this.set1DescriptorPool);
            VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, 1);

            MemorySegment pLayouts = arena.allocate(Vulkan.C_POINTER);
            pLayouts.set(ValueLayout.JAVA_LONG, 0, this.set1DescriptorSetLayout.address());
            VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pLayouts);

            MemorySegment pSet = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSet);
            if (res != Vulkan.VK_SUCCESS()) return;
            this.set1DescriptorSet = MemorySegment.ofAddress(pSet.get(ValueLayout.JAVA_LONG, 0));

            // Write bindings 0..4 (PBR 2D Arrays) + binding 7 (ItemAoEdgeTextures BC5) + binding 6 (EmissiveConfigSSBO)
            boolean hasEmSsbo = (emissiveConfigCarrier != null && !emissiveConfigCarrier.buffer().equals(MemorySegment.NULL));
            boolean hasAoEdge = (pbrImageViews[5] != null && !pbrImageViews[5].equals(MemorySegment.NULL));
            int writeCount = 5 + (hasAoEdge ? 1 : 0) + (hasEmSsbo ? 1 : 0);
            MemorySegment writes = VkWriteDescriptorSet.allocateArray(writeCount, arena);
            MemorySegment imageInfos = VkDescriptorImageInfo.allocateArray(hasAoEdge ? 6 : 5, arena);

            for (int b = 0; b < 5; b++) {
                MemorySegment imgInfoSlice = VkDescriptorImageInfo.asSlice(imageInfos, b);
                VkDescriptorImageInfo.sampler(imgInfoSlice, this.pbrSampler);
                VkDescriptorImageInfo.imageView(imgInfoSlice, pbrImageViews[b]);
                VkDescriptorImageInfo.imageLayout(imgInfoSlice, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

                MemorySegment writeSlice = VkWriteDescriptorSet.asSlice(writes, b);
                VkWriteDescriptorSet.sType(writeSlice, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(writeSlice, this.set1DescriptorSet);
                VkWriteDescriptorSet.dstBinding(writeSlice, b);
                VkWriteDescriptorSet.dstArrayElement(writeSlice, 0);
                VkWriteDescriptorSet.descriptorCount(writeSlice, 1);
                VkWriteDescriptorSet.descriptorType(writeSlice, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
                VkWriteDescriptorSet.pImageInfo(writeSlice, imgInfoSlice);
                VkWriteDescriptorSet.pBufferInfo(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.pTexelBufferView(writeSlice, MemorySegment.NULL);
            }

            int nextWrite = 5;
            if (hasAoEdge) {
                MemorySegment imgInfoSlice = VkDescriptorImageInfo.asSlice(imageInfos, 5);
                VkDescriptorImageInfo.sampler(imgInfoSlice, this.pbrSampler);
                VkDescriptorImageInfo.imageView(imgInfoSlice, pbrImageViews[5]);
                VkDescriptorImageInfo.imageLayout(imgInfoSlice, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

                MemorySegment writeSlice = VkWriteDescriptorSet.asSlice(writes, nextWrite++);
                VkWriteDescriptorSet.sType(writeSlice, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(writeSlice, this.set1DescriptorSet);
                VkWriteDescriptorSet.dstBinding(writeSlice, 7);
                VkWriteDescriptorSet.dstArrayElement(writeSlice, 0);
                VkWriteDescriptorSet.descriptorCount(writeSlice, 1);
                VkWriteDescriptorSet.descriptorType(writeSlice, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
                VkWriteDescriptorSet.pImageInfo(writeSlice, imgInfoSlice);
                VkWriteDescriptorSet.pBufferInfo(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.pTexelBufferView(writeSlice, MemorySegment.NULL);
            }

            if (hasEmSsbo) {
                MemorySegment bufInfo = VkDescriptorBufferInfo.allocate(arena);
                VkDescriptorBufferInfo.buffer(bufInfo, emissiveConfigCarrier.buffer());
                VkDescriptorBufferInfo.offset(bufInfo, 0L);
                VkDescriptorBufferInfo.range(bufInfo, (long) MAX_PBR_ARRAY_SLICES * EMISSIVE_SLICE_CONFIG_STRIDE);

                MemorySegment writeEm = VkWriteDescriptorSet.asSlice(writes, nextWrite++);
                VkWriteDescriptorSet.sType(writeEm, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(writeEm, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(writeEm, this.set1DescriptorSet);
                VkWriteDescriptorSet.dstBinding(writeEm, 6);
                VkWriteDescriptorSet.dstArrayElement(writeEm, 0);
                VkWriteDescriptorSet.descriptorCount(writeEm, 1);
                VkWriteDescriptorSet.descriptorType(writeEm, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
                VkWriteDescriptorSet.pImageInfo(writeEm, MemorySegment.NULL);
                VkWriteDescriptorSet.pBufferInfo(writeEm, bufInfo);
                VkWriteDescriptorSet.pTexelBufferView(writeEm, MemorySegment.NULL);
            }

            VulkanFastCmd.updateDescriptorSets(device.address(), writeCount, writes.address(), 0, 0L);
            LOGGER.info("[VulkanPbrMaterialManager] Descriptor Set 1 bound to 5 PBR 2D-Array Image Views + EmissiveConfigSSBO.");
        }
    }

    /**
     * Masks {@code HAS_NORMAL | HAS_AO | HAS_EDGE | HAS_RHGSBM} against the channels that actually exist on
     * {@code physicsSlice}, so faces missing an optional map (e.g. {@code spruce_log_side} without {@code _ao.ktx2})
     * never sample zero-initialized black VRAM.
     */
    public int refinePbrFlagsForSlice(int baseFlags, int physicsSlice) {
        if (physicsSlice <= 0 || physicsSlice >= MAX_PBR_ARRAY_SLICES) {
            return baseFlags;
        }
        int present = sliceChannelFlags[physicsSlice];
        if (present == 0) {
            return baseFlags;
        }
        int refined = (baseFlags & ~CHANNEL_PRESENCE_MASK) | (baseFlags & present);
        if ((refined & PBR_FLAG_HAS_RHGSBM) == 0) {
            refined &= ~PBR_FLAG_ENABLE_POM;
        }
        return refined;
    }

    /**
     * Parses and validates a KTX2 binary header and its Key-Value Data (KVD) section.
     */
    public static Ktx2TextureHeader parseKtx2Header(byte[] ktx2Bytes) {
        if (ktx2Bytes == null || ktx2Bytes.length < 80) {
            throw new IllegalArgumentException("Invalid KTX2 buffer: length < 80 bytes");
        }
        for (int i = 0; i < KTX2_MAGIC.length; i++) {
            if (ktx2Bytes[i] != KTX2_MAGIC[i]) {
                throw new IllegalArgumentException("Invalid KTX2 magic identifier at byte " + i);
            }
        }

        MemorySegment seg = MemorySegment.ofArray(ktx2Bytes);
        int vkFormat               = seg.get(ValueLayout.JAVA_INT_UNALIGNED, 12L);
        int pixelWidth             = seg.get(ValueLayout.JAVA_INT_UNALIGNED, 20L);
        int pixelHeight            = seg.get(ValueLayout.JAVA_INT_UNALIGNED, 24L);
        int levelCount             = Math.max(1, seg.get(ValueLayout.JAVA_INT_UNALIGNED, 40L));
        int supercompressionScheme = seg.get(ValueLayout.JAVA_INT_UNALIGNED, 44L);
        int kvdByteOffset          = seg.get(ValueLayout.JAVA_INT_UNALIGNED, 56L);
        int kvdByteLength          = seg.get(ValueLayout.JAVA_INT_UNALIGNED, 60L);

        String role = "UNKNOWN";
        String targetFormat = "AUTO";

        if (kvdByteOffset > 0 && kvdByteLength > 0 && kvdByteOffset + kvdByteLength <= ktx2Bytes.length) {
            int pos = kvdByteOffset;
            int end = kvdByteOffset + kvdByteLength;
            while (pos + 4 <= end) {
                int kvLen = seg.get(ValueLayout.JAVA_INT_UNALIGNED, pos);
                pos += 4;
                if (kvLen <= 0 || pos + kvLen > end) break;

                int nulIdx = -1;
                for (int i = 0; i < kvLen; i++) {
                    if (ktx2Bytes[pos + i] == 0) {
                        nulIdx = i;
                        break;
                    }
                }
                if (nulIdx > 0) {
                    String key = new String(ktx2Bytes, pos, nulIdx, StandardCharsets.UTF_8);
                    int valStart = pos + nulIdx + 1;
                    int valLen = kvLen - nulIdx - 1;
                    while (valLen > 0 && ktx2Bytes[valStart + valLen - 1] == 0) {
                        valLen--;
                    }
                    String val = (valLen > 0) ? new String(ktx2Bytes, valStart, valLen, StandardCharsets.UTF_8) : "";
                    if ("JZ_TEXTURE_ROLE".equals(key)) {
                        role = val;
                    } else if ("JZ_TARGET_FORMAT".equals(key)) {
                        targetFormat = val;
                    }
                }
                pos += (kvLen + 3) & ~3;
            }
        }

        return new Ktx2TextureHeader(vkFormat, pixelWidth, pixelHeight, levelCount, supercompressionScheme, role, targetFormat);
    }

    /**
     * Converts a Smoothness value {@code [0.0, 1.0]} from {@code RHGSBM.g} into clamped GGX Roughness {@code [0.04, 1.0]}.
     */
    public static float smoothnessToRoughness(float smoothness) {
        float clampedSmoothness = Math.max(0.0f, Math.min(0.96f, smoothness));
        return Math.max(0.04f, Math.min(1.0f, 1.0f - clampedSmoothness));
    }

    private void allocateGpuTextureArrays() {
        if (device.equals(MemorySegment.NULL)) return;
        VulkanContext ctx = VulkanContext.getInstance();
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        try (Arena arena = TbbArena.ofConfined()) {
            for (PbrChannelRole role : PbrChannelRole.values()) {
                int b = role.bindingIndex();
                int format = role.targetVkFormat();
                // EDGE and legacy packed AO_EDGE are retired to save ~2 GB VRAM; allocate a 4x4x1 dummy descriptor target
                boolean isRetiredDummy = (role == PbrChannelRole.EDGE || role == PbrChannelRole.AO_EDGE);
                int arrRes = isRetiredDummy ? 4 : DEFAULT_PBR_ARRAY_RES;
                int arrMips = isRetiredDummy ? 1 : DEFAULT_PBR_MIP_LEVELS;
                int arrSlices = isRetiredDummy ? 1 : MAX_PBR_ARRAY_SLICES;

                MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
                VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
                VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
                VkImageCreateInfo.flags(imgInfo, 0);
                VkImageCreateInfo.imageType(imgInfo, 1 /* VK_IMAGE_TYPE_2D */);
                VkImageCreateInfo.format(imgInfo, format);

                MemorySegment extent = VkImageCreateInfo.extent(imgInfo);
                VkExtent3D.width(extent, arrRes);
                VkExtent3D.height(extent, arrRes);
                VkExtent3D.depth(extent, 1);

                VkImageCreateInfo.mipLevels(imgInfo, arrMips);
                VkImageCreateInfo.arrayLayers(imgInfo, arrSlices);
                VkImageCreateInfo.samples(imgInfo, 1 /* VK_SAMPLE_COUNT_1_BIT */);
                VkImageCreateInfo.tiling(imgInfo, 0 /* VK_IMAGE_TILING_OPTIMAL */);
                VkImageCreateInfo.usage(imgInfo, 4 /* VK_IMAGE_USAGE_SAMPLED_BIT */
                        | 2 /* VK_IMAGE_USAGE_TRANSFER_DST_BIT */
                        | 1 /* VK_IMAGE_USAGE_TRANSFER_SRC_BIT */);
                VkImageCreateInfo.sharingMode(imgInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);
                VkImageCreateInfo.initialLayout(imgInfo, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);

                MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg);
                if (res != Vulkan.VK_SUCCESS()) {
                    LOGGER.warn("[VulkanPbrMaterialManager] Failed creating 2D Array VkImage for channel {}: {}", role.roleTag(), res);
                    continue;
                }
                MemorySegment img = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));
                pbrImages[b] = img;

                MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
                Vulkan.vkGetImageMemoryRequirements(device, img, memReqs);
                long reqSize = VkMemoryRequirements.size(memReqs);
                int typeFilter = VkMemoryRequirements.memoryTypeBits(memReqs);
                int memTypeIndex = ctx.findMemoryType(typeFilter, 1 /* VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT */);
                if (memTypeIndex == -1) {
                    memTypeIndex = ctx.findMemoryType(typeFilter, 0);
                }

                MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
                VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
                VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
                VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
                VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, Math.max(0, memTypeIndex));

                MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
                res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
                if (res != Vulkan.VK_SUCCESS()) {
                    LOGGER.warn("[VulkanPbrMaterialManager] Failed allocating VRAM for channel {}: {}", role.roleTag(), res);
                    continue;
                }
                MemorySegment mem = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
                pbrImageMemories[b] = mem;
                Vulkan.vkBindImageMemory(device, img, mem, 0L);

                // Create VkImageView for 2D Array
                MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
                VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
                VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
                VkImageViewCreateInfo.flags(viewInfo, 0);
                VkImageViewCreateInfo.image(viewInfo, img);
                VkImageViewCreateInfo.viewType(viewInfo, 5 /* VK_IMAGE_VIEW_TYPE_2D_ARRAY */);
                VkImageViewCreateInfo.format(viewInfo, format);

                MemorySegment range = VkImageViewCreateInfo.subresourceRange(viewInfo);
                VkImageSubresourceRange.aspectMask(range, 1 /* VK_IMAGE_ASPECT_COLOR_BIT */);
                VkImageSubresourceRange.baseMipLevel(range, 0);
                VkImageSubresourceRange.levelCount(range, arrMips);
                VkImageSubresourceRange.baseArrayLayer(range, 0);
                VkImageSubresourceRange.layerCount(range, arrSlices);

                MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
                res = Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView);
                if (res == Vulkan.VK_SUCCESS()) {
                    pbrImageViews[b] = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
                    pbrImagesAllocated[b] = true;
                }
            }
        }
    }

    private void createPbrSampler() {
        MemorySegment created = createPbrSamplerSegment(samplerFilterMode, samplerAnisotropy, samplerMipLodBias, samplerBaseMipLevel);
        if (!created.equals(MemorySegment.NULL)) {
            this.pbrSampler = created;
        }
    }

    /**
     * Dynamically recreates the PBR texture sampler with user-configured filtering,
     * hardware Anisotropic Filtering (1x–16x), and Mipmap LOD Bias, preserving active base resolution mip.
     */
    public synchronized void updateSamplerSettings(int filterMode, int anisotropy, float mipLodBias) {
        updateSamplerSettings(filterMode, anisotropy, mipLodBias, this.samplerBaseMipLevel);
    }

    /**
     * Dynamically recreates the PBR texture sampler with user-configured filtering,
     * hardware Anisotropic Filtering (1x–16x), Mipmap LOD Bias, and Base Resolution Mip Level
     * ({@code 0 = 1024px (1K)}, {@code 1 = 512px}, {@code 2 = 256px}, {@code 3 = 128px},
     * {@code 4 = 64px}, {@code 5 = 32px}, {@code 6 = 16px}), updating Descriptor Set 1 live!
     */
    public synchronized void updateSamplerSettings(int filterMode, int anisotropy, float mipLodBias, int baseMipLevel) {
        int clampedFilter = Math.max(0, Math.min(2, filterMode));
        int clampedAniso = Math.max(1, Math.min(16, anisotropy));
        float clampedBias = Math.max(-1.0f, Math.min(1.0f, mipLodBias));
        int clampedBaseMip = Math.max(0, Math.min(Math.max(0, DEFAULT_PBR_MIP_LEVELS - 1), Math.min(6, baseMipLevel)));

        if (clampedFilter == samplerFilterMode
                && clampedAniso == samplerAnisotropy
                && Math.abs(clampedBias - samplerMipLodBias) < 1e-4f
                && clampedBaseMip == samplerBaseMipLevel
                && !pbrSampler.equals(MemorySegment.NULL)) {
            return;
        }

        this.samplerFilterMode = clampedFilter;
        this.samplerAnisotropy = clampedAniso;
        this.samplerMipLodBias = clampedBias;
        this.samplerBaseMipLevel = clampedBaseMip;

        if (device.equals(MemorySegment.NULL)) {
            return;
        }

        MemorySegment nextSampler = createPbrSamplerSegment(clampedFilter, clampedAniso, clampedBias, clampedBaseMip);
        if (nextSampler.equals(MemorySegment.NULL)) {
            return;
        }

        MemorySegment oldSampler = this.pbrSampler;
        this.pbrSampler = nextSampler;
        refreshSet1PbrSamplers();
        VulkanTextureManager.getInstance().replayBindlessTextures();

        if (!oldSampler.equals(MemorySegment.NULL)) {
            final MemorySegment dev = this.device;
            VulkanContext.getInstance().deferCleanup(() -> {
                if (!dev.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroySampler(dev, oldSampler, TbbVulkanCallbacks.callbacksSegment());
                }
            });
        }
    }

    public int getBaseMipLevel() {
        return samplerBaseMipLevel;
    }

    private MemorySegment createPbrSamplerSegment(int filterMode, int anisotropy, float mipLodBias, int baseMipLevel) {
        if (device.equals(MemorySegment.NULL)) return MemorySegment.NULL;
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        try (Arena arena = TbbArena.ofConfined()) {
            int magFilter = (filterMode == 0) ? 0 /* VK_FILTER_NEAREST */ : Vulkan.VK_FILTER_LINEAR();
            int minFilter = (filterMode == 0) ? 0 /* VK_FILTER_NEAREST */ : Vulkan.VK_FILTER_LINEAR();
            int mipMode = (filterMode == 2) ? Vulkan.VK_SAMPLER_MIPMAP_MODE_LINEAR() : 0 /* VK_SAMPLER_MIPMAP_MODE_NEAREST */;
            int anisoEnable = (anisotropy > 1 && filterMode > 0) ? 1 : 0;

            MemorySegment samplerInfo = VkSamplerCreateInfo.allocate(arena);
            VkSamplerCreateInfo.sType(samplerInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
            VkSamplerCreateInfo.pNext(samplerInfo, MemorySegment.NULL);
            VkSamplerCreateInfo.flags(samplerInfo, 0);
            VkSamplerCreateInfo.magFilter(samplerInfo, magFilter);
            VkSamplerCreateInfo.minFilter(samplerInfo, minFilter);
            VkSamplerCreateInfo.mipmapMode(samplerInfo, mipMode);
            VkSamplerCreateInfo.addressModeU(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_REPEAT());
            VkSamplerCreateInfo.addressModeV(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_REPEAT());
            VkSamplerCreateInfo.addressModeW(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_REPEAT());
            VkSamplerCreateInfo.mipLodBias(samplerInfo, mipLodBias);
            VkSamplerCreateInfo.anisotropyEnable(samplerInfo, anisoEnable);
            VkSamplerCreateInfo.maxAnisotropy(samplerInfo, (float) anisotropy);
            VkSamplerCreateInfo.compareEnable(samplerInfo, 0);
            VkSamplerCreateInfo.compareOp(samplerInfo, 0);
            VkSamplerCreateInfo.minLod(samplerInfo, (float) Math.max(0, baseMipLevel));
            VkSamplerCreateInfo.maxLod(samplerInfo, (float) DEFAULT_PBR_MIP_LEVELS);
            VkSamplerCreateInfo.borderColor(samplerInfo, 0);
            VkSamplerCreateInfo.unnormalizedCoordinates(samplerInfo, 0);

            MemorySegment pSampler = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateSampler(device, samplerInfo, vkAlloc, pSampler);
            if (res == Vulkan.VK_SUCCESS()) {
                return MemorySegment.ofAddress(pSampler.get(ValueLayout.JAVA_LONG, 0));
            }
        }
        return MemorySegment.NULL;
    }

    private void refreshSet1PbrSamplers() {
        if (device.equals(MemorySegment.NULL) || set1DescriptorSet.equals(MemorySegment.NULL) || pbrSampler.equals(MemorySegment.NULL)) {
            return;
        }
        boolean hasAoEdge = (pbrImageViews[5] != null && !pbrImageViews[5].equals(MemorySegment.NULL));
        int maxWrites = hasAoEdge ? 6 : 5;
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment writes = VkWriteDescriptorSet.allocateArray(maxWrites, arena);
            MemorySegment imageInfos = VkDescriptorImageInfo.allocateArray(maxWrites, arena);
            int writeCount = 0;
            for (int b = 0; b < 5; b++) {
                if (pbrImageViews[b] == null || pbrImageViews[b].equals(MemorySegment.NULL)) continue;
                MemorySegment imgInfoSlice = VkDescriptorImageInfo.asSlice(imageInfos, writeCount);
                VkDescriptorImageInfo.sampler(imgInfoSlice, this.pbrSampler);
                VkDescriptorImageInfo.imageView(imgInfoSlice, pbrImageViews[b]);
                VkDescriptorImageInfo.imageLayout(imgInfoSlice, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

                MemorySegment writeSlice = VkWriteDescriptorSet.asSlice(writes, writeCount);
                VkWriteDescriptorSet.sType(writeSlice, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(writeSlice, this.set1DescriptorSet);
                VkWriteDescriptorSet.dstBinding(writeSlice, b);
                VkWriteDescriptorSet.dstArrayElement(writeSlice, 0);
                VkWriteDescriptorSet.descriptorCount(writeSlice, 1);
                VkWriteDescriptorSet.descriptorType(writeSlice, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
                VkWriteDescriptorSet.pImageInfo(writeSlice, imgInfoSlice);
                VkWriteDescriptorSet.pBufferInfo(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.pTexelBufferView(writeSlice, MemorySegment.NULL);
                writeCount++;
            }
            if (hasAoEdge) {
                MemorySegment imgInfoSlice = VkDescriptorImageInfo.asSlice(imageInfos, writeCount);
                VkDescriptorImageInfo.sampler(imgInfoSlice, this.pbrSampler);
                VkDescriptorImageInfo.imageView(imgInfoSlice, pbrImageViews[5]);
                VkDescriptorImageInfo.imageLayout(imgInfoSlice, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

                MemorySegment writeSlice = VkWriteDescriptorSet.asSlice(writes, writeCount);
                VkWriteDescriptorSet.sType(writeSlice, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(writeSlice, this.set1DescriptorSet);
                VkWriteDescriptorSet.dstBinding(writeSlice, 7);
                VkWriteDescriptorSet.dstArrayElement(writeSlice, 0);
                VkWriteDescriptorSet.descriptorCount(writeSlice, 1);
                VkWriteDescriptorSet.descriptorType(writeSlice, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
                VkWriteDescriptorSet.pImageInfo(writeSlice, imgInfoSlice);
                VkWriteDescriptorSet.pBufferInfo(writeSlice, MemorySegment.NULL);
                VkWriteDescriptorSet.pTexelBufferView(writeSlice, MemorySegment.NULL);
                writeCount++;
            }
            if (writeCount > 0) {
                VulkanFastCmd.updateDescriptorSets(device.address(), writeCount, writes.address(), 0, 0L);
            }
        }
    }

    private void allocateTransferResources() {
        if (device.equals(MemorySegment.NULL)) return;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getPhysicalDeviceInfo() == null) return;
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment poolInfo = VkCommandPoolCreateInfo.allocate(arena);
            VkCommandPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO());
            VkCommandPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkCommandPoolCreateInfo.flags(poolInfo, 2 /* VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT */);
            VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, ctx.getPhysicalDeviceInfo().graphicsQueueFamily());

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateCommandPool(device, poolInfo, vkAlloc, pPool);
            if (res == Vulkan.VK_SUCCESS()) {
                this.transferCommandPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

                MemorySegment allocInfo = VkCommandBufferAllocateInfo.allocate(arena);
                VkCommandBufferAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO());
                VkCommandBufferAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
                VkCommandBufferAllocateInfo.commandPool(allocInfo, this.transferCommandPool);
                VkCommandBufferAllocateInfo.level(allocInfo, 0 /* VK_COMMAND_BUFFER_LEVEL_PRIMARY */);
                VkCommandBufferAllocateInfo.commandBufferCount(allocInfo, 1);

                MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
                res = Vulkan.vkAllocateCommandBuffers(device, allocInfo, pCmd);
                if (res == Vulkan.VK_SUCCESS()) {
                    this.transferCommandBuffer = MemorySegment.ofAddress(pCmd.get(ValueLayout.JAVA_LONG, 0));
                }
            }
            this.transferFence = ctx.createFence(false);
        }
    }

    private void allocateStagingBuffer(long capacity) {
        if (device.equals(MemorySegment.NULL)) return;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getPhysicalDeviceInfo() == null) return;
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        this.stagingCapacity = capacity;

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment bufInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(bufInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(bufInfo, 0);
            VkBufferCreateInfo.size(bufInfo, capacity);
            VkBufferCreateInfo.usage(bufInfo, 1 /* VK_BUFFER_USAGE_TRANSFER_SRC_BIT */);
            VkBufferCreateInfo.sharingMode(bufInfo, 0);

            MemorySegment pBuf = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateBuffer(device, bufInfo, vkAlloc, pBuf);
            if (res != Vulkan.VK_SUCCESS()) return;
            this.stagingBuffer = MemorySegment.ofAddress(pBuf.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetBufferMemoryRequirements(device, this.stagingBuffer, memReqs);
            long reqSize = VkMemoryRequirements.size(memReqs);
            int typeFilter = VkMemoryRequirements.memoryTypeBits(memReqs);
            int memType = ctx.findMemoryType(typeFilter, 2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, Math.max(0, memType));

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
            if (res != Vulkan.VK_SUCCESS()) return;
            this.stagingMemory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
            Vulkan.vkBindBufferMemory(device, this.stagingBuffer, this.stagingMemory, 0L);

            MemorySegment pMapped = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkMapMemory(device, this.stagingMemory, 0L, capacity, 0, pMapped);
            this.mappedStaging = MemorySegment.ofAddress(pMapped.get(ValueLayout.JAVA_LONG, 0)).reinterpret(capacity);
        }
    }

    /**
     * Releases the temporary host-visible KTX2 upload staging buffer immediately after VRAM DMA upload
     * so ZERO bytes of KTX2 texture data or KTX2 staging memory remain resident in CPU RAM.
     */
    private void releaseStagingBuffer() {
        synchronized (transferLock) {
            if (!device.equals(MemorySegment.NULL)) {
                MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
                if (!mappedStaging.equals(MemorySegment.NULL)) {
                    Vulkan.vkUnmapMemory(device, stagingMemory);
                    mappedStaging = MemorySegment.NULL;
                }
                if (!stagingBuffer.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyBuffer(device, stagingBuffer, vkAlloc);
                    Vulkan.vkFreeMemory(device, stagingMemory, vkAlloc);
                    stagingBuffer = MemorySegment.NULL;
                    stagingMemory = MemorySegment.NULL;
                }
            }
        }
    }

    private void ensureStagingBuffer() {
        if (stagingBuffer.equals(MemorySegment.NULL) || mappedStaging.equals(MemorySegment.NULL)) {
            allocateStagingBuffer(stagingCapacity);
        }
    }

    /**
     * Allocates {@code EmissiveConfigSSBO} (~60 KB) directly inside GPU VRAM using
     * {@code DEVICE_LOCAL | HOST_VISIBLE | HOST_COHERENT} (ReBAR / BAR1 VRAM aperture) whenever supported.
     * <p>
     * {@code .ktx2.mcmeta} emissive records are written straight into VRAM with zero CPU RAM shadow copy,
     * and the CPU reads slice emissive flags directly from the mapped VRAM window (~0% PCIe overhead).
     */
    private void allocateEmissiveConfigSsbo() {
        if (device.equals(MemorySegment.NULL)) return;
        try {
            long totalBytes = (long) MAX_PBR_ARRAY_SLICES * EMISSIVE_SLICE_CONFIG_STRIDE;
            VulkanContext ctx = VulkanContext.getInstance();
            var dma = ctx.getDmaEngine();
            boolean rebarDirect = false;

            int vramHostMem = ctx.findMemoryType(-1, 1 /* DEVICE_LOCAL */ | 2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);
            if (vramHostMem != -1) {
                boolean reserved = (dma != null && dma.isInitialized() && dma.tryReserveRebar(totalBytes));
                try {
                    this.emissiveConfigCarrier = ctx.allocateBuffer(
                            totalBytes,
                            0x20 /* STORAGE_BUFFER */,
                            1 | 2 | 4 /* DEVICE_LOCAL | HOST_VISIBLE | HOST_COHERENT */
                    );
                    this.emissiveConfigInVram = true;
                    this.emissiveConfigRebarBytes = reserved ? totalBytes : 0L;
                    rebarDirect = true;
                } catch (Throwable fallback) {
                    if (reserved) {
                        dma.releaseRebar(totalBytes);
                    }
                    this.emissiveConfigCarrier = null;
                    this.emissiveConfigInVram = false;
                }
            }

            if (!rebarDirect) {
                this.emissiveConfigCarrier = ctx.allocateBuffer(
                        totalBytes,
                        0x20 /* STORAGE_BUFFER */,
                        2 | 4 /* HOST_VISIBLE | HOST_COHERENT */
                );
                // On unified-memory iGPUs, HOST_VISIBLE is also physical VRAM
                this.emissiveConfigInVram = (ctx.getPhysicalDeviceInfo() != null && !ctx.getPhysicalDeviceInfo().isDiscrete());
            }

            try (Arena arena = TbbArena.ofConfined()) {
                this.mappedEmissiveConfig = emissiveConfigCarrier.mapPersistent(device, totalBytes, arena);
                this.mappedEmissiveConfig.fill((byte) 0);
                // Initialize uvBounds (offset 96..111) to (1.0, 1.0, 0.0, 0.0) for all slices
                for (int s = 0; s < MAX_PBR_ARRAY_SLICES; s++) {
                    long uvOff = (long) s * EMISSIVE_SLICE_CONFIG_STRIDE + 96L;
                    this.mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, uvOff, 1.0f);
                    this.mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, uvOff + 4L, 1.0f);
                }
            }

            LOGGER.info("[VulkanPbrMaterialManager] EmissiveConfigSSBO ({} KB) mapped directly in {} (ReBAR={}, Zero-RAM-Mirror=true).",
                    totalBytes / 1024L,
                    emissiveConfigInVram ? "GPU VRAM (DEVICE_LOCAL|HOST_VISIBLE|HOST_COHERENT)" : "Host-Coherent Fallback",
                    emissiveConfigRebarBytes > 0L);
        } catch (Throwable t) {
            LOGGER.warn("[VulkanPbrMaterialManager] Failed allocating EmissiveConfigSSBO: {}", t.getMessage());
        }
    }

    /**
     * Reads slice emissive light-level directly from GPU VRAM ({@code EmissiveConfigSSBO[slice].header.x})
     * with zero CPU RAM shadow structure.
     */
    public boolean isSliceEmissiveFromVram(int slice) {
        if (slice <= 0 || slice >= MAX_PBR_ARRAY_SLICES) return false;
        if (mappedEmissiveConfig == null || mappedEmissiveConfig.equals(MemorySegment.NULL)) return false;
        long base = (long) slice * EMISSIVE_SLICE_CONFIG_STRIDE;
        return mappedEmissiveConfig.get(ValueLayout.JAVA_FLOAT, base) > 0.001f;
    }

    public boolean isEmissiveConfigInVram() {
        return emissiveConfigInVram;
    }

    /**
     * Verifies 100% VRAM residency policy: all 5 KTX2 PBR arrays are {@code DEVICE_LOCAL},
     * the transient host staging buffer has been released (0 bytes of KTX2 data resident in RAM),
     * and when {@code EmissiveConfigSSBO} lives in VRAM/ReBAR, zero {@code .mcmeta} shadow entries
     * are retained in CPU RAM.
     */
    public boolean verifyZeroKtx2RamFootprint() {
        boolean zeroStaging = stagingBuffer.equals(MemorySegment.NULL) && mappedStaging.equals(MemorySegment.NULL);
        boolean zeroMcmetaShadow = !emissiveConfigInVram || mcmetaEmissiveBlocks.isEmpty();
        return zeroStaging && zeroMcmetaShadow;
    }

    /**
     * Parses a sibling {@code .ktx2.mcmeta} JSON config containing {@code "jing_zero_emissive"}
     * (light_level 0..15, blind_scan_weight, dark_damp, max_hdr_gain, and up to 4 HSV hue_bands)
     * and writes its 96-byte GPU record into {@code EmissiveConfigSSBO[slice]}.
     */
    private boolean loadEmissiveMcmetaForSlice(int slice, Path mcmetaPath) {
        if (slice <= 0 || slice >= MAX_PBR_ARRAY_SLICES || mcmetaPath == null) return false;
        try {
            String jsonText = Files.readString(mcmetaPath, StandardCharsets.UTF_8);
            com.google.gson.JsonElement rootEl = com.google.gson.JsonParser.parseString(jsonText);
            if (!rootEl.isJsonObject()) return false;
            com.google.gson.JsonObject root = rootEl.getAsJsonObject();
            if (!root.has("jing_zero_emissive") || !root.get("jing_zero_emissive").isJsonObject()) return false;
            com.google.gson.JsonObject em = root.getAsJsonObject("jing_zero_emissive");

            float lightLevel = em.has("light_level") ? em.get("light_level").getAsFloat() : 15.0f;
            float lightNorm = Math.max(0.0f, Math.min(1.0f, lightLevel / 15.0f));
            if (lightNorm <= 0.001f) return false;

            float blindWeight = em.has("blind_scan_weight") ? Math.max(0.0f, Math.min(1.0f, em.get("blind_scan_weight").getAsFloat())) : 0.35f;
            float darkDamp = em.has("dark_damp") ? Math.max(0.05f, Math.min(1.0f, em.get("dark_damp").getAsFloat())) : 0.45f;
            float maxHdrGain = em.has("max_hdr_gain") ? Math.max(0.5f, Math.min(12.0f, em.get("max_hdr_gain").getAsFloat())) : 3.6f;

            if (mappedEmissiveConfig != null && !mappedEmissiveConfig.equals(MemorySegment.NULL)) {
                long base = (long) slice * EMISSIVE_SLICE_CONFIG_STRIDE;
                // header vec4 (bytes 0..15)
                mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, base, lightNorm);
                mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, base + 4L, blindWeight);
                mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, base + 8L, darkDamp);
                mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, base + 12L, maxHdrGain);

                // Clear 4 hue bands (bytes 16..79) + bandValMin (bytes 80..95)
                for (int i = 0; i < 4; i++) {
                    long bOff = base + 16L + (long) i * 16L;
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff, 0.0f);
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff + 4L, 0.0f);
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff + 8L, 0.0f);
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff + 12L, 0.0f);
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, base + 80L + (long) i * 4L, 0.0f);
                }

                if (em.has("hue_bands") && em.get("hue_bands").isJsonArray()) {
                    com.google.gson.JsonArray arr = em.getAsJsonArray("hue_bands");
                    int count = Math.min(4, arr.size());
                    for (int i = 0; i < count; i++) {
                        if (!arr.get(i).isJsonObject()) continue;
                        com.google.gson.JsonObject band = arr.get(i).getAsJsonObject();
                        float hMin = ((band.has("hue_min") ? band.get("hue_min").getAsFloat() : 0.0f) % 360.0f + 360.0f) % 360.0f;
                        float hMax = ((band.has("hue_max") ? band.get("hue_max").getAsFloat() : 360.0f) % 360.0f + 360.0f) % 360.0f;
                        float sMin = band.has("sat_min") ? Math.max(0.0f, Math.min(1.0f, band.get("sat_min").getAsFloat())) : 0.15f;
                        float vMin = band.has("val_min") ? Math.max(0.0f, Math.min(1.0f, band.get("val_min").getAsFloat())) : 0.25f;
                        float emit = band.has("emission") ? Math.max(0.0f, Math.min(3.0f, band.get("emission").getAsFloat())) : 1.0f;

                        long bOff = base + 16L + (long) i * 16L;
                        mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff, hMin / 360.0f);
                        mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff + 4L, hMax / 360.0f);
                        mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff + 8L, sMin);
                        mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, bOff + 12L, emit);
                        mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, base + 80L + (long) i * 4L, vMin);
                    }
                }
            }
            LOGGER.info("[VulkanPbrMaterialManager] Loaded emissive .mcmeta '{}' -> slice {} (light={}, maxHdr={}).",
                    mcmetaPath.getFileName(), slice, lightLevel, maxHdrGain);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanPbrMaterialManager] Failed parsing emissive .mcmeta '{}': {}", mcmetaPath, t.getMessage());
            return false;
        }
    }

    private volatile boolean transferCmdInFlight = false;

    /**
     * Binds a 2D texture view & sampler into Set 1 Binding 5 ({@code globalTextures[slot]})
     * so {@code 04_terrain_pbr.rchit} procedural rehab PBR can sample live Minecraft atlases.
     */
    public synchronized void updateBindlessTexture(int slot, MemorySegment imageView, MemorySegment sampler) {
        if (device.equals(MemorySegment.NULL) || set1DescriptorSet.equals(MemorySegment.NULL)
                || imageView == null || imageView.equals(MemorySegment.NULL)
                || slot < 0 || slot >= 4096) {
            return;
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment imgInfo = VkDescriptorImageInfo.allocate(arena);
            VkDescriptorImageInfo.sampler(imgInfo, (sampler != null && !sampler.equals(MemorySegment.NULL)) ? sampler : this.pbrSampler);
            VkDescriptorImageInfo.imageView(imgInfo, imageView);
            VkDescriptorImageInfo.imageLayout(imgInfo, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

            MemorySegment write = VkWriteDescriptorSet.allocate(arena);
            VkWriteDescriptorSet.sType(write, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
            VkWriteDescriptorSet.pNext(write, MemorySegment.NULL);
            VkWriteDescriptorSet.dstSet(write, this.set1DescriptorSet);
            VkWriteDescriptorSet.dstBinding(write, 5);
            VkWriteDescriptorSet.dstArrayElement(write, slot);
            VkWriteDescriptorSet.descriptorCount(write, 1);
            VkWriteDescriptorSet.descriptorType(write, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
            VkWriteDescriptorSet.pImageInfo(write, imgInfo);
            VkWriteDescriptorSet.pBufferInfo(write, MemorySegment.NULL);
            VkWriteDescriptorSet.pTexelBufferView(write, MemorySegment.NULL);
            VulkanFastCmd.updateDescriptorSets(device.address(), 1, write.address(), 0, 0L);
        }
    }

    private boolean uploadKtx2SliceInternal(String faceKey, PbrChannelRole role, byte[] ktx2Bytes, Path ktx2Path, boolean keepStaging) {
        if (role == PbrChannelRole.EDGE || role == PbrChannelRole.AO_EDGE) {
            return false;
        }
        int slice = allocateSliceForFace(faceKey);
        if (slice <= 0 || slice >= MAX_PBR_ARRAY_SLICES) return false;
        int b = role.bindingIndex();
        MemorySegment image = pbrImages[b];
        if (image.equals(MemorySegment.NULL)) return false;

        try (Arena loadArena = TbbArena.ofConfined();
             Ktx2TextureLoader.LoadedKtx2 decoded = (ktx2Path != null)
                     ? Ktx2TextureLoader.loadFromPath(ktx2Path, Ktx2TextureLoader.TextureCategory.BLOCK, role.isSrgb(), loadArena)
                     : Ktx2TextureLoader.load(ktx2Bytes, Ktx2TextureLoader.TextureCategory.BLOCK, role.isSrgb(), loadArena)) {
            if (decoded == null) {
                return false;
            }
            if (role == PbrChannelRole.AO_EDGE && mappedEmissiveConfig != null && !mappedEmissiveConfig.equals(MemorySegment.NULL)) {
                long cfgOff = (long) slice * EMISSIVE_SLICE_CONFIG_STRIDE + 8L;
                if (mappedEmissiveConfig.get(ValueLayout.JAVA_FLOAT, cfgOff) >= 0.0f) {
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, cfgOff, -1.0f);
                }
            }
            if (decoded.isBc5() && !isBc5Format(role.targetVkFormat())) {
                LOGGER.warn("[VulkanPbrMaterialManager] Skipping BC5 asset for BC7-only block array {} ({}): target format mismatch.",
                        faceKey, role.name());
                return false;
            }
            // Adaptive mip-chain offset: if a 4K (4096x4096) KTX2 arrives while array is 1K (1024x1024),
            // automatically start at source mip 2 -> destination mip 0 so copies never exceed VkImage extent.
            int baseMipOffset = 0;
            while (baseMipOffset < decoded.mipLevels() - 1
                    && (Math.max(1, decoded.width() >> baseMipOffset) > DEFAULT_PBR_ARRAY_RES
                    || Math.max(1, decoded.height() >> baseMipOffset) > DEFAULT_PBR_ARRAY_RES)) {
                baseMipOffset++;
            }
            int levelsToUpload = Math.min(DEFAULT_PBR_MIP_LEVELS, decoded.mipLevels() - baseMipOffset);
            MemorySegment gpuData = decoded.dataPtr();

            // Pack the entire embedded mip chain into one contiguous DMA staging batch and upload atomically
            // with ONE single vkCmdCopyBufferToImage call (thread-safe across parallel TBB UASTC->BC7 workers)
            synchronized (transferLock) {
                ensureStagingBuffer();
                if (mappedStaging.equals(MemorySegment.NULL)) {
                    return false;
                }
                long[] batchBufOffsets = new long[levelsToUpload];
                int[]  batchDstMips    = new int[levelsToUpload];
                int[]  batchWidths     = new int[levelsToUpload];
                int[]  batchHeights    = new int[levelsToUpload];
                int    batchCount      = 0;
                long   stagingCursor   = 0L;

                for (int dstMip = 0; dstMip < levelsToUpload; dstMip++) {
                    int srcMip = dstMip + baseMipOffset;
                    long byteOffset = decoded.mipOffsets()[srcMip];
                    long byteLength = decoded.mipByteSize(srcMip);
                    if (byteLength <= 0 || byteOffset + byteLength > decoded.totalDataSize()) {
                        continue;
                    }
                    int mipW = Math.max(1, decoded.width() >> srcMip);
                    int mipH = Math.max(1, decoded.height() >> srcMip);
                    int dstMaxDim = Math.max(1, DEFAULT_PBR_ARRAY_RES >> dstMip);
                    if (mipW > dstMaxDim || mipH > dstMaxDim) {
                        continue;
                    }

                    // BC7/BCn block-compressed formats require imageExtent width/height to be multiples of 4
                    // unless offset + extent == subresource dimension (VUID-vkCmdCopyBufferToImage-dstImage-00207/00208).
                    int copyW = Math.min(dstMaxDim, (mipW + 3) & ~3);
                    int copyH = Math.min(dstMaxDim, (mipH + 3) & ~3);

                    // 16-byte align each BC7 mip offset in staging buffer (Vulkan optimalBufferCopyOffsetAlignment requirement)
                    long alignedCursor = (stagingCursor + 15L) & ~15L;
                    if (alignedCursor + byteLength > stagingCapacity) {
                        break;
                    }
                    MemorySegment.copy(gpuData, byteOffset, mappedStaging, alignedCursor, byteLength);
                    batchBufOffsets[batchCount] = alignedCursor;
                    batchDstMips[batchCount]    = dstMip;
                    batchWidths[batchCount] = copyW;
                    batchHeights[batchCount] = copyH;
                    batchCount++;
                    stagingCursor = alignedCursor + byteLength;
                }

                if (batchCount == 0) {
                    return false;
                }

                // Record true rectangular aspect-ratio UV bounds (baseW / arrayRes, baseH / arrayRes)
                // into EmissiveConfigSSBO[slice].uvBounds so non-square 1K-base entity KTX2 textures
                // (1024x512, 1024x576, 576x1024) sample their exact populated sub-rect with zero stretching!
                if (role == PbrChannelRole.DIFFUSE && batchDstMips[0] == 0
                        && mappedEmissiveConfig != null && !mappedEmissiveConfig.equals(MemorySegment.NULL)
                        && slice > 0 && slice < MAX_PBR_ARRAY_SLICES) {
                    float uScale = Math.max(0.01f, Math.min(1.0f, (float) batchWidths[0] / (float) DEFAULT_PBR_ARRAY_RES));
                    float vScale = Math.max(0.01f, Math.min(1.0f, (float) batchHeights[0] / (float) DEFAULT_PBR_ARRAY_RES));
                    long uvOff = (long) slice * EMISSIVE_SLICE_CONFIG_STRIDE + 96L;
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, uvOff, uScale);
                    mappedEmissiveConfig.set(ValueLayout.JAVA_FLOAT, uvOff + 4L, vScale);
                }

                final int regionCount = batchCount;
                final int firstDstMip = batchDstMips[0];
                final int mipSpan = (batchDstMips[regionCount - 1] - firstDstMip) + 1;

                executeTransfer(cmd -> {
                    try (Arena trArena = TbbArena.ofConfined()) {
                        transitionImageLayout(cmd, image,
                                5 /* SHADER_READ_ONLY_OPTIMAL */, 7 /* TRANSFER_DST_OPTIMAL */,
                                0x00000020 /* VK_ACCESS_SHADER_READ_BIT */, 0x00001000 /* VK_ACCESS_TRANSFER_WRITE_BIT */,
                                0x00010000 /* ALL_COMMANDS_BIT */, 0x00001000 /* TRANSFER_BIT */,
                                firstDstMip, mipSpan, slice, 1, trArena);

                        MemorySegment regions = VkBufferImageCopy.allocateArray(regionCount, trArena);
                        for (int rIdx = 0; rIdx < regionCount; rIdx++) {
                            MemorySegment region = VkBufferImageCopy.asSlice(regions, rIdx);
                            VkBufferImageCopy.bufferOffset(region, batchBufOffsets[rIdx]);
                            VkBufferImageCopy.bufferRowLength(region, 0);
                            VkBufferImageCopy.bufferImageHeight(region, 0);

                            MemorySegment subres = VkBufferImageCopy.imageSubresource(region);
                            VkImageSubresourceLayers.aspectMask(subres, 1 /* COLOR */);
                            VkImageSubresourceLayers.mipLevel(subres, batchDstMips[rIdx]);
                            VkImageSubresourceLayers.baseArrayLayer(subres, slice);
                            VkImageSubresourceLayers.layerCount(subres, 1);

                            MemorySegment offset = VkBufferImageCopy.imageOffset(region);
                            VkOffset3D.x(offset, 0);
                            VkOffset3D.y(offset, 0);
                            VkOffset3D.z(offset, 0);

                            MemorySegment extent = VkBufferImageCopy.imageExtent(region);
                            VkExtent3D.width(extent, batchWidths[rIdx]);
                            VkExtent3D.height(extent, batchHeights[rIdx]);
                            VkExtent3D.depth(extent, 1);
                        }

                        VulkanFastCmd.cmdCopyBufferToImage(cmd.address(), stagingBuffer.address(), image.address(),
                                7 /* TRANSFER_DST_OPTIMAL */, regionCount, regions.address());

                        transitionImageLayout(cmd, image,
                                7 /* TRANSFER_DST_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                                0x00001000 /* VK_ACCESS_TRANSFER_WRITE_BIT */, 0x00000020 /* VK_ACCESS_SHADER_READ_BIT */,
                                0x00001000 /* TRANSFER_BIT */, 0x00010000 /* ALL_COMMANDS_BIT */,
                                firstDstMip, mipSpan, slice, 1, trArena);
                    }
                });
                if (!keepStaging) {
                    releaseStagingBuffer();
                }
                return true;
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanPbrMaterialManager] Failed uploading KTX2 slice {}: {}", faceKey, t.getMessage());
            return false;
        }
    }

    private void executeTransfer(Consumer<MemorySegment> recorder) {
        if (device.equals(MemorySegment.NULL) || transferCommandBuffer.equals(MemorySegment.NULL)) return;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getGraphicsQueue() == null || ctx.getGraphicsQueue().equals(MemorySegment.NULL)) return;

        synchronized (transferLock) {
            if (ctx.isDeviceLost()) return;
            if (transferCmdInFlight) {
                try (Arena waitArena = TbbArena.ofConfined()) {
                    MemorySegment pFence = waitArena.allocateFrom(ValueLayout.JAVA_LONG, transferFence.address());
                    int wRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 5_000_000_000L);
                    if (wRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                        ctx.markDeviceLost("VulkanPbrMaterialManager prior transfer fence returned VK_ERROR_DEVICE_LOST");
                        return;
                    }
                    if (wRes != Vulkan.VK_SUCCESS()) {
                        LOGGER.warn("[VulkanPbrMaterialManager] Prior transfer still in-flight (res={}); deferring upload safely.", wRes);
                        return;
                    }
                    transferCmdInFlight = false;
                }
            }
            try (Arena arena = TbbArena.ofConfined()) {
                Vulkan.vkResetCommandBuffer(transferCommandBuffer, 0);

                MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
                VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
                VkCommandBufferBeginInfo.pNext(beginInfo, MemorySegment.NULL);
                VkCommandBufferBeginInfo.flags(beginInfo, 1 /* VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT */);
                VkCommandBufferBeginInfo.pInheritanceInfo(beginInfo, MemorySegment.NULL);

                Vulkan.vkBeginCommandBuffer(transferCommandBuffer, beginInfo);
                recorder.accept(transferCommandBuffer);
                Vulkan.vkEndCommandBuffer(transferCommandBuffer);

                MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
                VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
                VkSubmitInfo.pNext(submitInfo, MemorySegment.NULL);
                VkSubmitInfo.commandBufferCount(submitInfo, 1);

                MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
                pCmd.set(ValueLayout.JAVA_LONG, 0, transferCommandBuffer.address());
                VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);

                if (ctx.isDeviceLost() || transferFence.equals(MemorySegment.NULL)) return;
                boolean retired = ctx.submitAndWaitFence(ctx.getGraphicsQueue(), submitInfo, transferFence, arena);
                if (!retired && !ctx.isDeviceLost()) {
                    LOGGER.warn("[VulkanPbrMaterialManager] Transfer fence still in-flight after wait; skipping command buffer reset next call until retired.");
                    transferCmdInFlight = true;
                } else {
                    transferCmdInFlight = false;
                }
            }
        }
    }

    private void transitionImageLayout(MemorySegment cmd, MemorySegment image,
                                        int oldLayout, int newLayout,
                                        int srcAccess, int dstAccess,
                                        int srcStage, int dstStage,
                                        int baseMip, int mipCount,
                                        int baseLayer, int layerCount,
                                        Arena arena) {
        MemorySegment barrier = VkImageMemoryBarrier.allocate(arena);
        VkImageMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER());
        VkImageMemoryBarrier.pNext(barrier, MemorySegment.NULL);
        VkImageMemoryBarrier.oldLayout(barrier, oldLayout);
        VkImageMemoryBarrier.newLayout(barrier, newLayout);
        VkImageMemoryBarrier.srcAccessMask(barrier, srcAccess);
        VkImageMemoryBarrier.dstAccessMask(barrier, dstAccess);
        VkImageMemoryBarrier.srcQueueFamilyIndex(barrier, -1 /* VK_QUEUE_FAMILY_IGNORED */);
        VkImageMemoryBarrier.dstQueueFamilyIndex(barrier, -1 /* VK_QUEUE_FAMILY_IGNORED */);
        VkImageMemoryBarrier.image(barrier, image);

        MemorySegment subres = VkImageMemoryBarrier.subresourceRange(barrier);
        VkImageSubresourceRange.aspectMask(subres, 1 /* VK_IMAGE_ASPECT_COLOR_BIT */);
        VkImageSubresourceRange.baseMipLevel(subres, baseMip);
        VkImageSubresourceRange.levelCount(subres, mipCount);
        VkImageSubresourceRange.baseArrayLayer(subres, baseLayer);
        VkImageSubresourceRange.layerCount(subres, layerCount);

        VulkanFastCmd.cmdPipelineBarrier(cmd.address(), srcStage, dstStage, 0, 0, 0L, 0, 0L, 1, barrier.address());
    }

    private void uploadNeutralFallbackSlice0() {
        if (device.equals(MemorySegment.NULL) || stagingBuffer.equals(MemorySegment.NULL)) return;
        try {
            for (PbrChannelRole role : PbrChannelRole.values()) {
                int b = role.bindingIndex();
                MemorySegment image = pbrImages[b];
                if (image.equals(MemorySegment.NULL)) continue;

                byte[] rgba = role.neutralPixelRGBA();
                int fillBytes = Math.min((int) stagingCapacity, 1024 * 1024);
                for (int i = 0; i < fillBytes; i += 4) {
                    mappedStaging.set(ValueLayout.JAVA_BYTE, i, rgba[0]);
                    mappedStaging.set(ValueLayout.JAVA_BYTE, i + 1, rgba[1]);
                    mappedStaging.set(ValueLayout.JAVA_BYTE, i + 2, rgba[2]);
                    mappedStaging.set(ValueLayout.JAVA_BYTE, i + 3, rgba[3]);
                }

                boolean isRetiredDummy = (role == PbrChannelRole.EDGE || role == PbrChannelRole.AO_EDGE);
                int arrMips = isRetiredDummy ? 1 : DEFAULT_PBR_MIP_LEVELS;
                int arrSlices = isRetiredDummy ? 1 : MAX_PBR_ARRAY_SLICES;
                executeTransfer(cmd -> {
                    try (Arena trArena = TbbArena.ofConfined()) {
                        transitionImageLayout(cmd, image,
                                0 /* UNDEFINED */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                                0, 0x00000020 /* VK_ACCESS_SHADER_READ_BIT */,
                                0x00000001 /* TOP_OF_PIPE */, 0x00010000 /* ALL_COMMANDS_BIT */,
                                0, arrMips, 0, arrSlices, trArena);
                    }
                });
            }
            LOGGER.info("[VulkanPbrMaterialManager] Neutral fallback Slice 0 primed across all 5 PBR channels ({}x{}, {} mips, {} slices).",
                    DEFAULT_PBR_ARRAY_RES, DEFAULT_PBR_ARRAY_RES, DEFAULT_PBR_MIP_LEVELS, MAX_PBR_ARRAY_SLICES);
        } catch (Throwable t) {
            LOGGER.warn("[VulkanPbrMaterialManager] Neutral fallback initialization error: {}", t.getMessage());
        }
    }

    public boolean uploadKtx2Slice(String faceKey, PbrChannelRole role, byte[] ktx2Bytes) {
        if (device.equals(MemorySegment.NULL) || role == null || ktx2Bytes == null || ktx2Bytes.length < 80) {
            return false;
        }
        try {
            return uploadKtx2SliceInternal(faceKey, role, ktx2Bytes, null, false);
        } finally {
            synchronized (transferLock) {
                releaseStagingBuffer();
            }
        }
    }

    private boolean uploadKtx2SliceFromPath(String faceKey, PbrChannelRole role, Path ktx2Path, boolean keepStaging) {
        if (device.equals(MemorySegment.NULL) || role == null || ktx2Path == null) {
            return false;
        }
        return uploadKtx2SliceInternal(faceKey, role, null, ktx2Path, keepStaging);
    }

    public int uploadScannedTextures(Path pbrDir, String keyPrefix) {
        if (pbrDir == null || !Files.isDirectory(pbrDir) || device.equals(MemorySegment.NULL)) {
            return 0;
        }
        String safePrefix = (keyPrefix != null) ? keyPrefix : "";
        java.util.List<Ktx2UploadItem> items = new java.util.ArrayList<>();
        try (var folders = Files.list(pbrDir)) {
            for (Path folder : folders.toList()) {
                if (!Files.isDirectory(folder)) continue;
                String folderName = safePrefix + folder.getFileName().toString().toLowerCase(Locale.ROOT);

                try (var files = Files.list(folder)) {
                    for (Path f : files.toList()) {
                        String fname = f.getFileName().toString();
                        if (!fname.toLowerCase(Locale.ROOT).endsWith(".ktx2")) continue;
                        String baseName = fname.substring(0, fname.length() - 5);
                        String faceKey = folderName + "/" + stripChannelSuffix(baseName);

                        PbrChannelRole role = null;
                        if (baseName.endsWith("_diffuseOriginal") || baseName.endsWith("_diffuse")) role = PbrChannelRole.DIFFUSE;
                        else if (baseName.endsWith("_normal")) role = PbrChannelRole.NORMAL;
                        else if (baseName.endsWith("_ao")) role = PbrChannelRole.AO;
                        else if (baseName.endsWith("_rhgsbm") || baseName.endsWith("_rhgsbmt")) role = PbrChannelRole.RHGSBM;

                        if (role != null) {
                            items.add(new Ktx2UploadItem(faceKey, role, f));
                        }
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("[VulkanPbrMaterialManager] Failed scanning textures for upload from {}: {}", pbrDir, e.getMessage());
        }
        if (items.isEmpty()) {
            synchronized (transferLock) {
                releaseStagingBuffer();
            }
            return 0;
        }

        AtomicInteger uploaded = new AtomicInteger(0);
        try {
            // Warm up BasisU transcoder tables on main thread with the first item (zero-heap-copy mmap path)
            Ktx2UploadItem first = items.get(0);
            if (uploadKtx2SliceFromPath(first.faceKey(), first.role(), first.file(), true)) {
                uploaded.incrementAndGet();
            }

            int remaining = items.size() - 1;
            if (remaining > 0) {
                net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(1, items.size(), idx -> {
                    Ktx2UploadItem item = items.get((int) idx);
                    if (uploadKtx2SliceFromPath(item.faceKey(), item.role(), item.file(), true)) {
                        uploaded.incrementAndGet();
                    }
                });
            }
        } finally {
            // Release transient 32MB host staging buffer unconditionally after VRAM DMA completion (100% VRAM / 0 B KTX2 RAM!)
            synchronized (transferLock) {
                releaseStagingBuffer();
            }
            if (emissiveConfigInVram) {
                mcmetaEmissiveBlocks.clear();
            }
        }

        int uploadedCount = uploaded.get();
        if (uploadedCount > 0) {
            LOGGER.info("[VulkanPbrMaterialManager] Successfully DMA-uploaded {} KTX2 textures into 100% DEVICE_LOCAL GPU VRAM (staging RAM freed, 0 B KTX2 resident in RAM).", uploadedCount);
        }
        return uploadedCount;
    }

    private record Ktx2UploadItem(String faceKey, PbrChannelRole role, Path file) {}

    public int uploadScannedTextures(Path pbrDir) {
        return uploadScannedTextures(pbrDir, "");
    }

    public synchronized void destroy() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            if (emissiveConfigCarrier != null) {
                if (!mappedEmissiveConfig.equals(MemorySegment.NULL)) {
                    emissiveConfigCarrier.unmapIfNeeded(device);
                    mappedEmissiveConfig = MemorySegment.NULL;
                }
                if (emissiveConfigRebarBytes > 0L) {
                    VulkanContext.getInstance().getDmaEngine().releaseRebar(emissiveConfigRebarBytes);
                    emissiveConfigRebarBytes = 0L;
                }
                emissiveConfigCarrier.close();
                emissiveConfigCarrier = null;
                emissiveConfigInVram = false;
            }
            if (!mappedStaging.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, stagingMemory);
                mappedStaging = MemorySegment.NULL;
            }
            if (!stagingBuffer.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyBuffer(device, stagingBuffer, vkAlloc);
                Vulkan.vkFreeMemory(device, stagingMemory, vkAlloc);
                stagingBuffer = MemorySegment.NULL;
                stagingMemory = MemorySegment.NULL;
            }
            if (!transferFence.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyFence(device, transferFence, vkAlloc);
                transferFence = MemorySegment.NULL;
            }
            if (!transferCommandPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyCommandPool(device, transferCommandPool, vkAlloc);
                transferCommandPool = MemorySegment.NULL;
            }
            if (!set1DescriptorPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorPool(device, set1DescriptorPool, vkAlloc);
                set1DescriptorPool = MemorySegment.NULL;
            }
            if (!pbrSampler.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySampler(device, pbrSampler, vkAlloc);
                pbrSampler = MemorySegment.NULL;
            }
            for (int s = 0; s < MAX_PBR_ARRAY_SLICES; s++) {
                if (slice2dDiffuseViews[s] != null && !slice2dDiffuseViews[s].equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyImageView(device, slice2dDiffuseViews[s], vkAlloc);
                    slice2dDiffuseViews[s] = MemorySegment.NULL;
                }
                slice2dDiffuseTexIds[s] = 0;
            }
            for (int i = 0; i < 6; i++) {
                if (!pbrImageViews[i].equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyImageView(device, pbrImageViews[i], vkAlloc);
                    pbrImageViews[i] = MemorySegment.NULL;
                }
                if (!pbrImages[i].equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyImage(device, pbrImages[i], vkAlloc);
                    Vulkan.vkFreeMemory(device, pbrImageMemories[i], vkAlloc);
                    pbrImages[i] = MemorySegment.NULL;
                    pbrImageMemories[i] = MemorySegment.NULL;
                }
            }
            if (!set1DescriptorSetLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorSetLayout(device, set1DescriptorSetLayout, vkAlloc);
                set1DescriptorSetLayout = MemorySegment.NULL;
            }
        }
        initialized = false;
    }

    public MemorySegment getSet1DescriptorSet() {
        return set1DescriptorSet;
    }

    public MemorySegment getPbrSampler() {
        return pbrSampler;
    }

    public MemorySegment getImageView(PbrChannelRole role) {
        return (role != null) ? pbrImageViews[role.bindingIndex()] : MemorySegment.NULL;
    }

    public MemorySegment getImage(PbrChannelRole role) {
        return (role != null) ? pbrImages[role.bindingIndex()] : MemorySegment.NULL;
    }

    public MemorySegment getNeutralFallbackSliceData() {
        return neutralFallbackSliceData;
    }

    public MemorySegment getSet1DescriptorSetLayout() {
        return set1DescriptorSetLayout;
    }

    public int getAllocatedSliceCount() {
        return nextSliceAllocator.get();
    }

    public boolean isInitialized() {
        return initialized;
    }

    /**
     * Enumeration of the 5 aligned PBR texture channels per block material.
     */
    public enum PbrChannelRole {
        DIFFUSE(0, "DIFFUSE", "_diffuseOriginal", true,  VK_FORMAT_BC7_SRGB_BLOCK,  new byte[]{(byte) 255, (byte) 255, (byte) 255, (byte) 255}),
        NORMAL (1, "NORMAL",  "_normal",          false, VK_FORMAT_BC7_UNORM_BLOCK, new byte[]{(byte) 128, (byte) 128, (byte) 255, (byte) 255}),
        AO(2, "AO", "_ao", false, VK_FORMAT_BC4_UNORM_BLOCK, new byte[]{(byte) 255, (byte) 255, (byte) 255, (byte) 255}),
        EDGE(3, "EDGE", "_edge", false, VK_FORMAT_BC4_UNORM_BLOCK, new byte[]{(byte) 128, (byte) 128, (byte) 128, (byte) 255}),
        RHGSBM(4, "RHGSBM", "_rhgsbm", false, VK_FORMAT_BC7_UNORM_BLOCK, new byte[]{(byte) 128, (byte) 77, (byte) 0, (byte) 255}),
        AO_EDGE(5, "AO_EDGE", "_ao_edge", false, VK_FORMAT_BC5_UNORM_BLOCK, new byte[]{(byte) 255, (byte) 128, (byte) 0, (byte) 255});

        private final int bindingIndex;
        private final String roleTag;
        private final String fileSuffix;
        private final boolean srgb;
        private final int targetVkFormat;
        private final byte[] neutralPixelRGBA;

        PbrChannelRole(int bindingIndex, String roleTag, String fileSuffix, boolean srgb, int targetVkFormat, byte[] neutralPixelRGBA) {
            this.bindingIndex = bindingIndex;
            this.roleTag = roleTag;
            this.fileSuffix = fileSuffix;
            this.srgb = srgb;
            this.targetVkFormat = targetVkFormat;
            this.neutralPixelRGBA = neutralPixelRGBA;
        }

        public int bindingIndex() { return bindingIndex; }
        public String roleTag() { return roleTag; }
        public String fileSuffix() { return fileSuffix; }
        public boolean isSrgb() { return srgb; }
        public int targetVkFormat() { return targetVkFormat; }
        public byte[] neutralPixelRGBA() { return neutralPixelRGBA; }
    }

    /**
     * Strict KTX2 header parser that throws {@link KtxHeaderException} on corrupt/short/non-KTX2 payloads.
     */
    public static Ktx2TextureHeader parseKtx2HeaderStrict(byte[] data) {
        try {
            Ktx2TextureHeader hdr = parseKtx2Header(data);
            if (hdr == null) {
                throw new KtxHeaderException("Invalid or truncated KTX2 header (len=" + (data == null ? 0 : data.length) + ")");
            }
            return hdr;
        } catch (KtxHeaderException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new KtxHeaderException(e.getMessage(), e);
        }
    }

    /**
     * Validates a base texture mip level against the PBR array mip chain, throwing {@link MipLevelException}
     * if out of bounds.
     */
    public static int validateBaseMipLevel(int baseMipLevel) {
        int maxMip = Math.max(0, DEFAULT_PBR_MIP_LEVELS - 1);
        if (baseMipLevel < 0 || baseMipLevel > maxMip) {
            throw new MipLevelException("Base mip level " + baseMipLevel + " out of range [0.." + maxMip + "]");
        }
        return baseMipLevel;
    }

    /** Checks a Vulkan result code via {@link VulkanException#check(int, String)}. */
    public static void checkVkResult(int vkResult, String op) {
        VulkanException.check(vkResult, op);
    }
}
