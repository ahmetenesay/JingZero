package net.chiretallyn.vulkan.util;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.vulkan.*;
import static net.chiretallyn.vulkan.Vulkan.*;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Zero-copy parser and loader for Khronos KTX v2 (.ktx2) GPU textures.
 * <p>
 * Directly parses the 80-byte KTX2 header and level index table using Panama MemorySegment,
 * enabling direct DMA texture upload into Vulkan {@code VkImage} memory.
 */
public final class Ktx2Loader {

    // Magic identifier: «KTX 20»\r\n\x1a\n
    public static final byte[] KTX2_IDENTIFIER = new byte[] {
        (byte) 0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32, 0x30, (byte) 0xBB, 0x0D, 0x0A, 0x1A, 0x0A
    };

    public record Ktx2Level(
        int levelIndex,
        long byteOffset,
        long byteLength,
        long uncompressedByteLength,
        int width,
        int height
    ) {}

    public record Ktx2Header(
        int vkFormat,
        int typeSize,
        int pixelWidth,
        int pixelHeight,
        int pixelDepth,
        int layerCount,
        int faceCount,
        int levelCount,
        int supercompressionScheme,
        long dfdByteOffset,
        long dfdByteLength,
        long kvdByteOffset,
        long kvdByteLength,
        long sgdByteOffset,
        long sgdByteLength,
        List<Ktx2Level> levels
    ) {
        public boolean isCompressed() {
            return supercompressionScheme != 0;
        }

        public boolean isCubeMap() {
            return faceCount == 6;
        }

        public boolean isArray() {
            return layerCount > 1;
        }
    }

    private Ktx2Loader() {}

    /**
     * Parses a .ktx2 texture file from disk using off-heap memory mapping with zero CPU copying.
     */
    public static Ktx2Header parse(Path ktx2Path) throws IOException {
        try (Arena arena = TbbArena.ofConfined();
             FileChannel channel = FileChannel.open(ktx2Path, StandardOpenOption.READ)) {
            long size = channel.size();
            if (size < 80) {
                throw new IllegalArgumentException("File too small to be a valid KTX2 file: " + size + " bytes");
            }

            MemorySegment mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0, size, arena);
            return parse(mapped);
        }
    }

    /**
     * Parses KTX2 header directly from an existing MemorySegment.
     */
    public static Ktx2Header parse(MemorySegment segment) {
        // 1. Verify 12-byte identifier
        byte[] id = new byte[12];
        MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, 0, id, 0, 12);
        if (!Arrays.equals(id, KTX2_IDENTIFIER)) {
            throw new IllegalArgumentException("Invalid KTX2 identifier (not a valid KTX v2 file)");
        }

        // 2. Read fixed header fields
        int vkFormat = segment.get(ValueLayout.JAVA_INT, 12);
        int typeSize = segment.get(ValueLayout.JAVA_INT, 16);
        int pixelWidth = segment.get(ValueLayout.JAVA_INT, 20);
        int pixelHeight = segment.get(ValueLayout.JAVA_INT, 24);
        int pixelDepth = segment.get(ValueLayout.JAVA_INT, 28);
        int layerCount = segment.get(ValueLayout.JAVA_INT, 32);
        int faceCount = segment.get(ValueLayout.JAVA_INT, 36);
        int levelCount = Math.max(1, segment.get(ValueLayout.JAVA_INT, 40));
        int supercompressionScheme = segment.get(ValueLayout.JAVA_INT, 44);

        long dfdByteOffset = Integer.toUnsignedLong(segment.get(ValueLayout.JAVA_INT, 48));
        long dfdByteLength = Integer.toUnsignedLong(segment.get(ValueLayout.JAVA_INT, 52));
        long kvdByteOffset = Integer.toUnsignedLong(segment.get(ValueLayout.JAVA_INT, 56));
        long kvdByteLength = Integer.toUnsignedLong(segment.get(ValueLayout.JAVA_INT, 60));
        long sgdByteOffset = segment.get(ValueLayout.JAVA_LONG, 64);
        long sgdByteLength = segment.get(ValueLayout.JAVA_LONG, 72);

        // 3. Read Level Index Table (starts at byte offset 80)
        // Each entry has: uint64_t byteOffset, uint64_t byteLength, uint64_t uncompressedByteLength (24 bytes)
        List<Ktx2Level> levels = new ArrayList<>(levelCount);
        long levelOffset = 80L;
        int curW = pixelWidth;
        int curH = pixelHeight;

        for (int i = 0; i < levelCount; i++) {
            long bOffset = segment.get(ValueLayout.JAVA_LONG, levelOffset);
            long bLength = segment.get(ValueLayout.JAVA_LONG, levelOffset + 8);
            long uncompLength = segment.get(ValueLayout.JAVA_LONG, levelOffset + 16);

            levels.add(new Ktx2Level(i, bOffset, bLength, uncompLength, curW, curH));
            levelOffset += 24L;

            curW = Math.max(1, curW / 2);
            curH = Math.max(1, curH / 2);
        }

        return new Ktx2Header(
            vkFormat, typeSize, pixelWidth, pixelHeight, pixelDepth,
            layerCount, faceCount, levelCount, supercompressionScheme,
            dfdByteOffset, dfdByteLength, kvdByteOffset, kvdByteLength,
            sgdByteOffset, sgdByteLength, levels
        );
    }

    /**
     * Fills a {@link VkImageCreateInfo} segment tailored to this KTX2 texture.
     */
    public static void fillVkImageCreateInfo(Ktx2Header header, MemorySegment imageCreateInfo) {
        VkImageCreateInfo.sType(imageCreateInfo, VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
        VkImageCreateInfo.pNext(imageCreateInfo, MemorySegment.NULL);
        VkImageCreateInfo.imageType(imageCreateInfo, header.pixelDepth() > 1 ? VK_IMAGE_TYPE_3D() : VK_IMAGE_TYPE_2D());
        VkImageCreateInfo.format(imageCreateInfo, header.vkFormat());
        
        // Extent3D
        MemorySegment extent = VkImageCreateInfo.extent(imageCreateInfo);
        VkExtent3D.width(extent, header.pixelWidth());
        VkExtent3D.height(extent, Math.max(1, header.pixelHeight()));
        VkExtent3D.depth(extent, Math.max(1, header.pixelDepth()));

        VkImageCreateInfo.mipLevels(imageCreateInfo, header.levelCount());
        VkImageCreateInfo.arrayLayers(imageCreateInfo, Math.max(1, header.layerCount() * header.faceCount()));
        VkImageCreateInfo.samples(imageCreateInfo, VK_SAMPLE_COUNT_1_BIT());
        VkImageCreateInfo.tiling(imageCreateInfo, VK_IMAGE_TILING_OPTIMAL());
        VkImageCreateInfo.usage(imageCreateInfo, VK_IMAGE_USAGE_TRANSFER_DST_BIT() | VK_IMAGE_USAGE_SAMPLED_BIT());
        VkImageCreateInfo.sharingMode(imageCreateInfo, VK_SHARING_MODE_EXCLUSIVE());
        VkImageCreateInfo.initialLayout(imageCreateInfo, VK_IMAGE_LAYOUT_UNDEFINED());

        if (header.isCubeMap()) {
            VkImageCreateInfo.flags(imageCreateInfo, VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT());
        }
    }
}
