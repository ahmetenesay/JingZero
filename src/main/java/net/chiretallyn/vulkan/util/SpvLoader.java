package net.chiretallyn.vulkan.util;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.vulkan.VkShaderModuleCreateInfo;
import net.chiretallyn.vulkan.Vulkan;
import static net.chiretallyn.vulkan.Vulkan.*;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * High-performance SPIR-V (.spv) shader loader for Vulkan.
 * <p>
 * Directly loads binary SPIR-V bytecode from disk via zero-copy memory mapping,
 * validates magic number, and creates a {@code VkShaderModule}.
 */
public final class SpvLoader {

    public static final int SPV_MAGIC_NUMBER = 0x07230203;

    public record SpvMetadata(
        int magic,
        int versionMajor,
        int versionMinor,
        int generatorId,
        int bound,
        long byteSize
    ) {}

    private SpvLoader() {}

    /**
     * Reads and parses metadata from a SPIR-V binary file without allocating heap buffers.
     */
    public static SpvMetadata readMetadata(Path spvPath) throws IOException {
        try (Arena arena = TbbArena.ofConfined();
             FileChannel channel = FileChannel.open(spvPath, StandardOpenOption.READ)) {
            long size = channel.size();
            if (size < 20) {
                throw new IllegalArgumentException("SPIR-V file is too small to contain a valid header: " + size + " bytes");
            }
            MemorySegment segment = channel.map(FileChannel.MapMode.READ_ONLY, 0, Math.min(20, size), arena);

            int magic = segment.get(ValueLayout.JAVA_INT, 0);
            if (magic != SPV_MAGIC_NUMBER) {
                throw new IllegalArgumentException(String.format("Invalid SPIR-V magic number: 0x%08X (expected 0x%08X)", magic, SPV_MAGIC_NUMBER));
            }

            int versionRaw = segment.get(ValueLayout.JAVA_INT, 4);
            int versionMajor = (versionRaw >> 16) & 0xFF;
            int versionMinor = (versionRaw >> 8) & 0xFF;
            int generatorId = segment.get(ValueLayout.JAVA_INT, 8);
            int bound = segment.get(ValueLayout.JAVA_INT, 12);

            return new SpvMetadata(magic, versionMajor, versionMinor, generatorId, bound, size);
        }
    }

    /**
     * Creates a Vulkan VkShaderModule directly from a .spv file on disk using zero-copy memory mapping.
     *
     * @param device Vulkan logical device handle
     * @param spvPath Path to .spv shader binary
     * @return Raw handle of the created VkShaderModule (as MemorySegment)
     */
    public static MemorySegment createShaderModule(MemorySegment device, Path spvPath) throws IOException {
        try (Arena localArena = TbbArena.ofConfined();
             FileChannel channel = FileChannel.open(spvPath, StandardOpenOption.READ)) {
            
            long fileSize = channel.size();
            if (fileSize % 4 != 0) {
                throw new IllegalArgumentException("SPIR-V code size must be a multiple of 4 bytes: " + fileSize);
            }

            // Map the file directly into off-heap memory (zero CPU copy)
            MemorySegment spvMapped = channel.map(FileChannel.MapMode.READ_ONLY, 0, fileSize, localArena);

            // Populate VkShaderModuleCreateInfo
            MemorySegment createInfo = VkShaderModuleCreateInfo.allocate(localArena);
            VkShaderModuleCreateInfo.sType(createInfo, VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
            VkShaderModuleCreateInfo.pNext(createInfo, MemorySegment.NULL);
            VkShaderModuleCreateInfo.flags(createInfo, 0);
            VkShaderModuleCreateInfo.codeSize(createInfo, fileSize);
            VkShaderModuleCreateInfo.pCode(createInfo, spvMapped);

            MemorySegment pShaderModule = localArena.allocate(C_POINTER);
            int result = vkCreateShaderModule(device, createInfo, MemorySegment.NULL, pShaderModule);
            if (result != VK_SUCCESS()) {
                throw new RuntimeException("vkCreateShaderModule failed with error code: " + result);
            }

            return pShaderModule.get(C_POINTER, 0);
        }
    }

    /**
     * Creates a VkShaderModule from in-memory byte array.
     */
    public static MemorySegment createShaderModule(MemorySegment device, byte[] spvBytes, Arena targetArena) {
        if (spvBytes.length % 4 != 0) {
            throw new IllegalArgumentException("SPIR-V byte array length must be multiple of 4: " + spvBytes.length);
        }

        try (Arena tempArena = TbbArena.ofConfined()) {
            MemorySegment spvSegment = tempArena.allocate(spvBytes.length, 4);
            spvSegment.copyFrom(MemorySegment.ofArray(spvBytes));

            MemorySegment createInfo = VkShaderModuleCreateInfo.allocate(tempArena);
            VkShaderModuleCreateInfo.sType(createInfo, VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
            VkShaderModuleCreateInfo.codeSize(createInfo, spvBytes.length);
            VkShaderModuleCreateInfo.pCode(createInfo, spvSegment);

            MemorySegment pShaderModule = targetArena.allocate(C_POINTER);
            int result = vkCreateShaderModule(device, createInfo, MemorySegment.NULL, pShaderModule);
            if (result != VK_SUCCESS()) {
                throw new RuntimeException("vkCreateShaderModule failed with error code: " + result);
            }

            return pShaderModule.get(C_POINTER, 0);
        }
    }

    /**
     * Destroys the shader module when no longer needed.
     */
    public static void destroyShaderModule(MemorySegment device, MemorySegment shaderModule) {
        if (shaderModule != null && !shaderModule.equals(MemorySegment.NULL)) {
            vkDestroyShaderModule(device, shaderModule, MemorySegment.NULL);
        }
    }
}
