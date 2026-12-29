package net.chiretallyn.jing_zero.vulkan.texture;

import net.chiretallyn.ktx.KTX;
import net.chiretallyn.ktx.KtxLoader;
import net.chiretallyn.ktx.types.ktxTexture2;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Locale;

/**
 * Unified Metadata-Driven KTX2 Loader &amp; UASTC Transcoder (libktx Panama FFM).
 * <p>
 * Enforces JingZero's KTX2 asset policy:
 * <ul>
 *   <li>All KTX2 containers may be UASTC-encoded (with optional Zstd supercompression) or pre-compressed with Zstd.</li>
 *   <li>KTX2 Key-Value Data ({@code JZ_TEXTURE_ROLE} / {@code JZ_TARGET_FORMAT}) selects the GPU target format:
 *     <ul>
 *       <li><b>Environment textures</b> (skyboxes, HDR probes, moon): <b>BC6H</b> ({@code VK_FORMAT_BC6H_UFLOAT_BLOCK = 143}).</li>
 *       <li><b>Block, Entity &amp; Item textures</b>: <b>BC7</b> ({@code VK_FORMAT_BC7_SRGB_BLOCK = 146} for color/albedo,
 *           {@code VK_FORMAT_BC7_UNORM_BLOCK = 145} for linear normal/AO/edge/RHGSBM data maps) or <b>BC5</b>
 *           ({@code VK_FORMAT_BC5_UNORM_BLOCK = 141} for 2-channel tangent-space normal or packed AO+Edge maps).</li>
 *     </ul>
 *   </li>
 * </ul>
 */
public final class Ktx2TextureLoader {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Ktx2Loader");

    public static final int VK_FORMAT_BC4_UNORM_BLOCK = 139;
    public static final int VK_FORMAT_BC4_SNORM_BLOCK = 140;
    public static final int VK_FORMAT_BC5_UNORM_BLOCK = 141;
    public static final int VK_FORMAT_BC5_SNORM_BLOCK = 142;
    public static final int VK_FORMAT_BC6H_UFLOAT_BLOCK = 143;
    public static final int VK_FORMAT_BC6H_SFLOAT_BLOCK = 144;
    public static final int VK_FORMAT_BC7_UNORM_BLOCK   = 145;
    public static final int VK_FORMAT_BC7_SRGB_BLOCK    = 146;

    // Future-ready Basis Universal UASTC HDR -> BC6H transcode target enum (libktx 4.4.x-HDR / BasisU 1.50+)
    private static final int KTX_TTF_BC6HU = 24;

    public enum TextureCategory {
        ENVIRONMENT,
        BLOCK,
        ENTITY,
        ITEM
    }

    /**
     * Zero-heap-copy KTX2 loader operating directly on a native/mapped {@link MemorySegment}.
     * Only the tiny header + KVD bytes (at most 4 KB) are inspected for metadata; all compressed BC7/BC6H
     * mip levels stay off-heap and are uploaded straight to GPU {@code DEVICE_LOCAL} VRAM for hardware decode.
     */
    public static LoadedKtx2 loadFromSegment(MemorySegment nativeBytes, TextureCategory defaultCategory, boolean srgbColor, Arena arena) {
        if (nativeBytes == null || nativeBytes.equals(MemorySegment.NULL) || nativeBytes.byteSize() < 80L) {
            return null;
        }
        KtxLoader.ensureLoaded();

        // Parse JingZero metadata (JZ_TEXTURE_ROLE, JZ_TARGET_FORMAT) from KVD section without copying mip payload to heap
        VulkanPbrMaterialManager.Ktx2TextureHeader meta;
        try {
            long totalLen = nativeBytes.byteSize();
            int kvdEnd = (int) Math.min(totalLen,
                    Math.max(80L, Integer.toUnsignedLong(nativeBytes.get(ValueLayout.JAVA_INT, 56L))
                            + Integer.toUnsignedLong(nativeBytes.get(ValueLayout.JAVA_INT, 60L))));
            int headerSliceLen = (int) Math.min(totalLen, Math.max(80, Math.min(kvdEnd, 16384)));
            byte[] headerOnly = new byte[headerSliceLen];
            MemorySegment.copy(nativeBytes, ValueLayout.JAVA_BYTE, 0L, headerOnly, 0, headerSliceLen);
            meta = VulkanPbrMaterialManager.parseKtx2Header(headerOnly);
        } catch (Throwable t) {
            LOGGER.error("[Ktx2TextureLoader] Invalid KTX2 header: {}", t.getMessage());
            return null;
        }

        String metaRole = (meta.textureRole() != null && !"UNKNOWN".equalsIgnoreCase(meta.textureRole()))
                ? meta.textureRole().toUpperCase(Locale.ROOT)
                : defaultCategory.name();
        String metaTarget = (meta.targetFormatName() != null)
                ? meta.targetFormatName().toUpperCase(Locale.ROOT)
                : "";

        boolean wantBc6h = isEnvironmentOrBc6h(metaRole, metaTarget, defaultCategory);
        boolean wantBc4 = !wantBc6h && !srgbColor && isBc4Target(metaTarget);
        boolean wantBc5 = !wantBc6h && !wantBc4 && !srgbColor && isBc5Target(metaTarget);
        boolean wantSrgb = srgbColor || metaTarget.contains("SRGB");
        String targetLabel = wantBc6h
                ? "BC6H"
                : (wantBc4 ? "BC4_UNORM" : (wantBc5 ? "BC5_UNORM" : (wantSrgb ? "BC7_SRGB" : "BC7_UNORM")));

        MemorySegment pTex = arena.allocate(ValueLayout.ADDRESS);
        int createRes = KTX.ktxTexture2_CreateFromMemory(
                nativeBytes,
                nativeBytes.byteSize(),
                1 /* KTX_TEXTURE_CREATE_LOAD_IMAGE_DATA_BIT */,
                pTex
        );
        if (createRes != 0) {
            LOGGER.error("[Ktx2TextureLoader] ktxTexture2_CreateFromMemory failed: res={}", createRes);
            return null;
        }

        MemorySegment ktxTex = ktxTexture2.reinterpret(pTex.get(ValueLayout.ADDRESS, 0), arena, null);
        boolean transcoded = false;
        try {
            if (KTX.ktxTexture2_NeedsTranscoding(ktxTex)) {
                int transcodeRes;
                if (wantBc6h) {
                    // Attempt UASTC HDR -> BC6H first (supported in BasisU 1.50+ / libktx HDR builds)
                    transcodeRes = KTX.ktxTexture2_TranscodeBasis(ktxTex, KTX_TTF_BC6HU, 0);
                    if (transcodeRes != 0) {
                        // Current libktx 4.4.2 BasisU transcoder supports UASTC LDR -> BC7; fall back safely
                        LOGGER.debug("[Ktx2TextureLoader] UASTC->BC6H returned {} (libktx 4.4.2 LDR UASTC), transcoding to BC7_RGBA.", transcodeRes);
                        transcodeRes = KTX.ktxTexture2_TranscodeBasis(
                                ktxTex,
                                KTX.KTX_TTF_BC7_RGBA(),
                                KTX.KTX_TF_HIGH_QUALITY()
                        );
                    }
                } else if (wantBc4) {
                    // Single-channel AO or Edge UASTC -> BC4_R
                    transcodeRes = KTX.ktxTexture2_TranscodeBasis(
                            ktxTex,
                            KTX.KTX_TTF_BC4_R(),
                            0
                    );
                } else if (wantBc5) {
                    // 2-channel Normal or packed AO+Edge UASTC -> BC5_RG
                    transcodeRes = KTX.ktxTexture2_TranscodeBasis(
                            ktxTex,
                            KTX.KTX_TTF_BC5_RG(),
                            0
                    );
                } else {
                    // Block / Entity / Item UASTC -> BC7
                    transcodeRes = KTX.ktxTexture2_TranscodeBasis(
                            ktxTex,
                            KTX.KTX_TTF_BC7_RGBA(),
                            0
                    );
                }

                if (transcodeRes != 0) {
                    LOGGER.error("[Ktx2TextureLoader] UASTC transcode failed (role={}, target={}, res={})",
                            metaRole, targetLabel, transcodeRes);
                    KTX.ktxTexture2_Destroy(ktxTex);
                    return null;
                }
                transcoded = true;
            }

            int width = ktxTexture2.baseWidth(ktxTex);
            int height = ktxTexture2.baseHeight(ktxTex);
            int levels = Math.max(1, ktxTexture2.numLevels(ktxTex));
            int vkFormat = ktxTexture2.vkFormat(ktxTex);

            // Normalize Vulkan format according to metadata & color space policy
            if (vkFormat == 0) {
                vkFormat = wantBc6h
                        ? VK_FORMAT_BC6H_UFLOAT_BLOCK
                        : (wantBc4 ? VK_FORMAT_BC4_UNORM_BLOCK
                        : (wantBc5 ? VK_FORMAT_BC5_UNORM_BLOCK
                        : (wantSrgb ? VK_FORMAT_BC7_SRGB_BLOCK : VK_FORMAT_BC7_UNORM_BLOCK)));
            } else if (!wantBc6h && !wantBc4 && !wantBc5 && (vkFormat == VK_FORMAT_BC7_UNORM_BLOCK || vkFormat == VK_FORMAT_BC7_SRGB_BLOCK)) {
                vkFormat = wantSrgb ? VK_FORMAT_BC7_SRGB_BLOCK : VK_FORMAT_BC7_UNORM_BLOCK;
            } else if (wantBc4 && (vkFormat != VK_FORMAT_BC4_UNORM_BLOCK && vkFormat != VK_FORMAT_BC4_SNORM_BLOCK)) {
                vkFormat = VK_FORMAT_BC4_UNORM_BLOCK;
            } else if (wantBc5 && (vkFormat != VK_FORMAT_BC5_UNORM_BLOCK && vkFormat != VK_FORMAT_BC5_SNORM_BLOCK)) {
                vkFormat = VK_FORMAT_BC5_UNORM_BLOCK;
            }

            long totalDataSize = ktxTexture2.dataSize(ktxTex);
            MemorySegment dataPtr = ktxTexture2.pData(ktxTex).reinterpret(totalDataSize);

            long[] mipOffsets = new long[levels];
            MemorySegment pOffset = arena.allocate(ValueLayout.JAVA_LONG);
            for (int m = 0; m < levels; m++) {
                KTX.ktxTexture2_GetImageOffset(ktxTex, m, 0, 0, pOffset);
                mipOffsets[m] = pOffset.get(ValueLayout.JAVA_LONG, 0);
            }

            String finalTargetLabel = switch (vkFormat) {
                case VK_FORMAT_BC4_UNORM_BLOCK -> "BC4_UNORM";
                case VK_FORMAT_BC4_SNORM_BLOCK -> "BC4_SNORM";
                case VK_FORMAT_BC5_UNORM_BLOCK -> "BC5_UNORM";
                case VK_FORMAT_BC5_SNORM_BLOCK -> "BC5_SNORM";
                case VK_FORMAT_BC6H_UFLOAT_BLOCK -> "BC6H_UFLOAT";
                case VK_FORMAT_BC6H_SFLOAT_BLOCK -> "BC6H_SFLOAT";
                case VK_FORMAT_BC7_SRGB_BLOCK    -> "BC7_SRGB";
                case VK_FORMAT_BC7_UNORM_BLOCK   -> "BC7_UNORM";
                default -> targetLabel;
            };

            return new LoadedKtx2(
                    ktxTex, width, height, levels, vkFormat,
                    totalDataSize, dataPtr, mipOffsets,
                    transcoded, metaRole, finalTargetLabel
            );
        } catch (Throwable t) {
            KTX.ktxTexture2_Destroy(ktxTex);
            LOGGER.error("[Ktx2TextureLoader] Failed decoding KTX2 (role={}): {}", metaRole, t.getMessage());
            return null;
        }
    }

    private Ktx2TextureLoader() {}

    /**
     * Loads a KTX2 payload directly from a {@link java.nio.file.Path} with zero intermediate Java
     * {@code byte[]} heap copy whenever the path resides on the local filesystem ({@code FileChannel.map}
     * backed by {@code TbbArena.ofConfined()}), falling back to stream read only for virtual JAR filesystems.
     */
    public static LoadedKtx2 loadFromPath(java.nio.file.Path ktx2Path, TextureCategory defaultCategory, boolean srgbColor, Arena arena) {
        if (ktx2Path == null) return null;
        try {
            if (java.nio.file.FileSystems.getDefault().equals(ktx2Path.getFileSystem())) {
                try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(
                        ktx2Path, java.nio.file.StandardOpenOption.READ)) {
                    long size = ch.size();
                    if (size < 80L) return null;
                    MemorySegment mapped = ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0L, size, arena);
                    return loadFromSegment(mapped, defaultCategory, srgbColor, arena);
                }
            }
            byte[] bytes = java.nio.file.Files.readAllBytes(ktx2Path);
            return load(bytes, defaultCategory, srgbColor, arena);
        } catch (Throwable t) {
            LOGGER.error("[Ktx2TextureLoader] Failed reading KTX2 from {}: {}", ktx2Path, t.getMessage());
            return null;
        }
    }

    /**
     * Loads a KTX2 byte payload through libktx, inspects {@code JZ_TEXTURE_ROLE} and {@code JZ_TARGET_FORMAT}
     * metadata, transcodes UASTC payloads to BC6H (Environment) or BC7 (Block/Entity/Item), and returns
     * GPU-ready compressed mipmap data.
     */
    public static LoadedKtx2 load(byte[] ktx2Bytes, TextureCategory defaultCategory, boolean srgbColor, Arena arena) {
        if (ktx2Bytes == null || ktx2Bytes.length < 80) {
            return null;
        }
        MemorySegment nativeBytes = arena.allocate(ktx2Bytes.length, 16L);
        MemorySegment.copy(MemorySegment.ofArray(ktx2Bytes), 0L, nativeBytes, 0L, ktx2Bytes.length);
        return loadFromSegment(nativeBytes, defaultCategory, srgbColor, arena);
    }

    private static boolean isBc4Target(String targetFmt) {
        return targetFmt != null && targetFmt.contains("BC4");
    }

    private static boolean isBc5Target(String targetFmt) {
        return targetFmt != null && targetFmt.contains("BC5");
    }

    private static boolean isEnvironmentOrBc6h(String role, String targetFmt, TextureCategory fallback) {
        if (targetFmt.contains("BC6H")) return true;
        if (targetFmt.contains("BC7") || targetFmt.contains("BC5") || targetFmt.contains("BC4")) return false;
        if (role.contains("ENV") || role.contains("SKY") || role.contains("HDR") || role.contains("MOON")) {
            return true;
        }
        if (role.contains("BLOCK") || role.contains("ENTITY") || role.contains("ITEM")
                || role.contains("DIFFUSE") || role.contains("NORMAL")
                || role.contains("AO") || role.contains("EDGE") || role.contains("RHGSBM")) {
            return false;
        }
        return fallback == TextureCategory.ENVIRONMENT;
    }

    public static final class LoadedKtx2 implements AutoCloseable {
        private final MemorySegment ktxTex;
        private final int width;
        private final int height;
        private final int mipLevels;
        private final int vkFormat;
        private final long totalDataSize;
        private final MemorySegment dataPtr;
        private final long[] mipOffsets;
        private final boolean transcodedFromUastc;
        private final String resolvedRole;
        private final String resolvedTarget;
        private boolean closed = false;

        LoadedKtx2(MemorySegment ktxTex, int width, int height, int mipLevels, int vkFormat,
                   long totalDataSize, MemorySegment dataPtr, long[] mipOffsets,
                   boolean transcodedFromUastc, String resolvedRole, String resolvedTarget) {
            this.ktxTex = ktxTex;
            this.width = width;
            this.height = height;
            this.mipLevels = mipLevels;
            this.vkFormat = vkFormat;
            this.totalDataSize = totalDataSize;
            this.dataPtr = dataPtr;
            this.mipOffsets = mipOffsets;
            this.transcodedFromUastc = transcodedFromUastc;
            this.resolvedRole = resolvedRole;
            this.resolvedTarget = resolvedTarget;
        }

        public int width() { return width; }
        public int height() { return height; }
        public int mipLevels() { return mipLevels; }
        public int vkFormat() { return vkFormat; }
        public long totalDataSize() { return totalDataSize; }
        public MemorySegment dataPtr() { return dataPtr; }
        public long[] mipOffsets() { return mipOffsets; }
        public boolean transcodedFromUastc() { return transcodedFromUastc; }
        public String resolvedRole() { return resolvedRole; }
        public String resolvedTarget() { return resolvedTarget; }

        public boolean isBc5() {
            return vkFormat == VK_FORMAT_BC5_UNORM_BLOCK || vkFormat == VK_FORMAT_BC5_SNORM_BLOCK;
        }

        public long mipByteSize(int mip) {
            if (mip < 0 || mip >= mipOffsets.length) return 0L;
            int mipW = Math.max(1, width >> mip);
            int mipH = Math.max(1, height >> mip);
            long blocksX = (mipW + 3L) / 4L;
            long blocksY = (mipH + 3L) / 4L;
            long bytesPerBlock = (vkFormat == VK_FORMAT_BC4_UNORM_BLOCK || vkFormat == VK_FORMAT_BC4_SNORM_BLOCK) ? 8L : 16L;
            long bcSize = blocksX * blocksY * bytesPerBlock;
            long start = mipOffsets[mip];
            if (start >= 0L && start + bcSize <= totalDataSize) {
                return bcSize;
            }
            return Math.max(0L, totalDataSize - start);
        }

        @Override
        public void close() {
            if (!closed && ktxTex != null && !ktxTex.equals(MemorySegment.NULL)) {
                closed = true;
                KTX.ktxTexture2_Destroy(ktxTex);
            }
        }
    }

    /**
     * Decodes a KTX2 diffuse texture's alpha channel into a binary solid mask at the exact requested
     * mip level ({@code targetMipLevel}: 0=1024px, 1=512px, 2=256px, 3=128px, 4=64px, 5=32px, 6=16px).
     * Automatically loads libktx via {@link KtxLoader#ensureLoaded()} so startup item extrusion never
     * silently falls back to vanilla 16x16 sprites.
     */
    public static AlphaMaskGrid decodeSolidAlphaMaskAtMip(byte[] ktx2Bytes, int targetMipLevel, int alphaThreshold) {
        if (ktx2Bytes == null || ktx2Bytes.length < 64) {
            return null;
        }
        try {
            KtxLoader.ensureLoaded();
        } catch (Throwable t) {
            LOGGER.debug("[Ktx2TextureLoader] libktx unavailable for mip alpha mask decode: {}", t.getMessage());
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment nativeBytes = arena.allocate(ktx2Bytes.length);
            MemorySegment.copy(ktx2Bytes, 0, nativeBytes, ValueLayout.JAVA_BYTE, 0, ktx2Bytes.length);

            MemorySegment pTex = arena.allocate(ValueLayout.ADDRESS);
            int createRes = KTX.ktxTexture2_CreateFromMemory(
                    nativeBytes,
                    nativeBytes.byteSize(),
                    1 /* KTX_TEXTURE_CREATE_LOAD_IMAGE_DATA_BIT */,
                    pTex
            );
            if (createRes != 0) {
                return null;
            }
            MemorySegment ktxTex = ktxTexture2.reinterpret(pTex.get(ValueLayout.ADDRESS, 0), arena, null);
            try {
                if (KTX.ktxTexture2_NeedsTranscoding(ktxTex)) {
                    int tr = KTX.ktxTexture2_TranscodeBasis(ktxTex, KTX.KTX_TTF_RGBA32(), 0);
                    if (tr != 0) {
                        return null;
                    }
                }
                int vkFmt = ktxTexture2.vkFormat(ktxTex);
                if (vkFmt != 0 && vkFmt != 37 && vkFmt != 43) {
                    return null;
                }
                int baseW = ktxTexture2.baseWidth(ktxTex);
                int baseH = ktxTexture2.baseHeight(ktxTex);
                int levels = Math.max(1, ktxTexture2.numLevels(ktxTex));
                if (baseW <= 0 || baseH <= 0) {
                    return null;
                }

                int chosenMip = Math.max(0, Math.min(levels - 1, targetMipLevel));
                int mipW = Math.max(1, baseW >> chosenMip);
                int mipH = Math.max(1, baseH >> chosenMip);

                long totalDataSize = ktxTexture2.dataSize(ktxTex);
                MemorySegment dataPtr = ktxTexture2.pData(ktxTex).reinterpret(totalDataSize);
                MemorySegment pOffset = arena.allocate(ValueLayout.JAVA_LONG);
                if (KTX.ktxTexture2_GetImageOffset(ktxTex, chosenMip, 0, 0, pOffset) != 0) {
                    return null;
                }
                long offset = pOffset.get(ValueLayout.JAVA_LONG, 0);
                long needed = (long) mipW * mipH * 4L;
                if (offset < 0L || offset + needed > totalDataSize) {
                    return null;
                }

                boolean[] solid = new boolean[mipW * mipH];
                for (int y = 0; y < mipH; y++) {
                    long rowBase = offset + (long) y * mipW * 4L;
                    int dstRow = y * mipW;
                    for (int x = 0; x < mipW; x++) {
                        int alpha = dataPtr.get(ValueLayout.JAVA_BYTE, rowBase + (long) x * 4L + 3L) & 0xFF;
                        solid[dstRow + x] = alpha >= alphaThreshold;
                    }
                }
                return new AlphaMaskGrid(mipW, mipH, solid);
            } finally {
                KTX.ktxTexture2_Destroy(ktxTex);
            }
        } catch (Throwable t) {
            LOGGER.debug("[Ktx2TextureLoader] decodeSolidAlphaMaskAtMip(mip={}) failed: {}", targetMipLevel, t.getMessage());
            return null;
        }
    }

    /**
     * Decodes a KTX2 texture at {@code targetMipLevel} into tightly packed RGBA8 bytes on CPU
     * (used by emissive-region scanners such as Wither dual-eye spotlight localization).
     */
    public static RgbaImage decodeRgbaAtMip(byte[] ktx2Bytes, int targetMipLevel) {
        if (ktx2Bytes == null || ktx2Bytes.length < 64) {
            return null;
        }
        try {
            KtxLoader.ensureLoaded();
        } catch (Throwable t) {
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment nativeBytes = arena.allocate(ktx2Bytes.length);
            MemorySegment.copy(ktx2Bytes, 0, nativeBytes, ValueLayout.JAVA_BYTE, 0, ktx2Bytes.length);
            MemorySegment pTex = arena.allocate(ValueLayout.ADDRESS);
            if (KTX.ktxTexture2_CreateFromMemory(nativeBytes, nativeBytes.byteSize(), 1, pTex) != 0) {
                return null;
            }
            MemorySegment ktxTex = ktxTexture2.reinterpret(pTex.get(ValueLayout.ADDRESS, 0), arena, null);
            try {
                if (KTX.ktxTexture2_NeedsTranscoding(ktxTex)) {
                    if (KTX.ktxTexture2_TranscodeBasis(ktxTex, KTX.KTX_TTF_RGBA32(), 0) != 0) {
                        return null;
                    }
                }
                int vkFmt = ktxTexture2.vkFormat(ktxTex);
                if (vkFmt != 0 && vkFmt != 37 && vkFmt != 43) {
                    return null;
                }
                int baseW = ktxTexture2.baseWidth(ktxTex);
                int baseH = ktxTexture2.baseHeight(ktxTex);
                int levels = Math.max(1, ktxTexture2.numLevels(ktxTex));
                if (baseW <= 0 || baseH <= 0) return null;
                int chosenMip = Math.max(0, Math.min(levels - 1, targetMipLevel));
                int mipW = Math.max(1, baseW >> chosenMip);
                int mipH = Math.max(1, baseH >> chosenMip);
                long totalDataSize = ktxTexture2.dataSize(ktxTex);
                MemorySegment dataPtr = ktxTexture2.pData(ktxTex).reinterpret(totalDataSize);
                MemorySegment pOffset = arena.allocate(ValueLayout.JAVA_LONG);
                if (KTX.ktxTexture2_GetImageOffset(ktxTex, chosenMip, 0, 0, pOffset) != 0) {
                    return null;
                }
                long offset = pOffset.get(ValueLayout.JAVA_LONG, 0);
                long needed = (long) mipW * mipH * 4L;
                if (offset < 0L || offset + needed > totalDataSize) {
                    return null;
                }
                byte[] rgba = new byte[(int) needed];
                MemorySegment.copy(dataPtr, ValueLayout.JAVA_BYTE, offset, rgba, 0, (int) needed);
                return new RgbaImage(mipW, mipH, rgba);
            } finally {
                KTX.ktxTexture2_Destroy(ktxTex);
            }
        } catch (Throwable t) {
            return null;
        }
    }

    public record RgbaImage(int width, int height, byte[] rgba) {
    }

    /**
     * Decodes a KTX2 diffuse texture's alpha channel into a downsampled binary solid mask
     * (at most {@code maxGrid x maxGrid}) for CPU-side 3D item extrusion matching the 1K KTX2 silhouette.
     */
    public static AlphaMaskGrid decodeSolidAlphaMask(byte[] ktx2Bytes, int maxGrid, int alphaThreshold) {
        if (ktx2Bytes == null || ktx2Bytes.length < 64) {
            return null;
        }
        try {
            KtxLoader.ensureLoaded();
        } catch (Throwable t) {
            LOGGER.debug("[Ktx2TextureLoader] libktx unavailable for alpha mask decode: {}", t.getMessage());
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment nativeBytes = arena.allocate(ktx2Bytes.length);
            MemorySegment.copy(ktx2Bytes, 0, nativeBytes, ValueLayout.JAVA_BYTE, 0, ktx2Bytes.length);

            MemorySegment pTex = arena.allocate(ValueLayout.ADDRESS);
            int createRes = KTX.ktxTexture2_CreateFromMemory(
                    nativeBytes,
                    nativeBytes.byteSize(),
                    1 /* KTX_TEXTURE_CREATE_LOAD_IMAGE_DATA_BIT */,
                    pTex
            );
            if (createRes != 0) {
                return null;
            }
            MemorySegment ktxTex = ktxTexture2.reinterpret(pTex.get(ValueLayout.ADDRESS, 0), arena, null);
            try {
                if (KTX.ktxTexture2_NeedsTranscoding(ktxTex)) {
                    int tr = KTX.ktxTexture2_TranscodeBasis(ktxTex, KTX.KTX_TTF_RGBA32(), 0);
                    if (tr != 0) {
                        return null;
                    }
                }
                int vkFmt = ktxTexture2.vkFormat(ktxTex);
                // Require uncompressed RGBA8 (37 = R8G8B8A8_UNORM, 43 = R8G8B8A8_SRGB, 0 = transcoded RGBA32)
                if (vkFmt != 0 && vkFmt != 37 && vkFmt != 43) {
                    return null;
                }
                int baseW = ktxTexture2.baseWidth(ktxTex);
                int baseH = ktxTexture2.baseHeight(ktxTex);
                int levels = Math.max(1, ktxTexture2.numLevels(ktxTex));
                if (baseW <= 0 || baseH <= 0) {
                    return null;
                }

                // Choose the finest mip level whose dimensions fit within maxGrid
                int chosenMip = levels - 1;
                for (int m = 0; m < levels; m++) {
                    int mw = Math.max(1, baseW >> m);
                    int mh = Math.max(1, baseH >> m);
                    if (Math.max(mw, mh) <= maxGrid) {
                        chosenMip = m;
                        break;
                    }
                }
                int mipW = Math.max(1, baseW >> chosenMip);
                int mipH = Math.max(1, baseH >> chosenMip);

                long totalDataSize = ktxTexture2.dataSize(ktxTex);
                MemorySegment dataPtr = ktxTexture2.pData(ktxTex).reinterpret(totalDataSize);
                MemorySegment pOffset = arena.allocate(ValueLayout.JAVA_LONG);
                if (KTX.ktxTexture2_GetImageOffset(ktxTex, chosenMip, 0, 0, pOffset) != 0) {
                    return null;
                }
                long offset = pOffset.get(ValueLayout.JAVA_LONG, 0);
                long needed = (long) mipW * mipH * 4L;
                if (offset < 0L || offset + needed > totalDataSize) {
                    return null;
                }

                int step = Math.max(mipW, mipH) > maxGrid ? Math.max(1, Math.max(mipW, mipH) / maxGrid) : 1;
                int gw = Math.max(1, (mipW + step - 1) / step);
                int gh = Math.max(1, (mipH + step - 1) / step);
                boolean[] solid = new boolean[gw * gh];

                for (int gy = 0; gy < gh; gy++) {
                    int y0 = gy * step;
                    int y1 = Math.min(mipH, y0 + step);
                    for (int gx = 0; gx < gw; gx++) {
                        int x0 = gx * step;
                        int x1 = Math.min(mipW, x0 + step);
                        int hits = 0;
                        int total = 0;
                        for (int y = y0; y < y1; y++) {
                            long rowBase = offset + (long) y * mipW * 4L;
                            for (int x = x0; x < x1; x++) {
                                total++;
                                int alpha = dataPtr.get(ValueLayout.JAVA_BYTE, rowBase + (long) x * 4L + 3L) & 0xFF;
                                if (alpha >= alphaThreshold) {
                                    hits++;
                                }
                            }
                        }
                        solid[gy * gw + gx] = hits * 2 >= total;
                    }
                }
                return new AlphaMaskGrid(gw, gh, solid);
            } finally {
                KTX.ktxTexture2_Destroy(ktxTex);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    public record AlphaMaskGrid(int width, int height, boolean[] solid) {
    }
}
