package net.chiretallyn.jing_zero.shader;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.vulkan.VkStridedDeviceAddressRegionKHR;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Bare-Metal Vulkan 1.4 Shader Binding Table (SBT) Generator.
 * <p>
 * Manages Raygen, Miss, Hit, and Callable shader group handle records in unified GPU memory.
 * Enforces strict hardware alignment constraints (shaderGroupHandleAlignment, shaderGroupBaseAlignment)
 * via Panama FFM (Foreign Function & Memory API) and bounds memory lifetimes to Shenandoah GC
 * through {@link VulkanVramCleaner}.
 * <p>
 * Zero LWJGL, Zero JNI overhead.
 */
public final class VulkanSBT {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-VulkanSBT");

    private final int handleSize;
    private final int handleAlignment;
    private final int baseAlignment;

    private int raygenShaderGroupCount = 0;
    private int missShaderGroupCount = 0;
    private int hitShaderGroupCount = 0;
    private int callableShaderGroupCount = 0;

    private int raygenEntrySize = 0;
    private int missEntrySize = 0;
    private int hitEntrySize = 0;
    private int callableEntrySize = 0;

    private MemorySegment sbtBuffer = MemorySegment.NULL;
    private MemorySegment sbtBufferMemory = MemorySegment.NULL;
    private long sbtBufferDeviceAddress = 0L;

    // Strided Regions consumed by vkCmdTraceRaysKHR
    private final MemorySegment raygenRegion;
    private final MemorySegment missRegion;
    private final MemorySegment hitRegion;
    private final MemorySegment callableRegion;

    private final Arena sbtArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();

    /**
     * Constructs a VulkanSBT builder with hardware-queried Ray Tracing pipeline properties.
     *
     * @param handleSize      VkPhysicalDeviceRayTracingPipelinePropertiesKHR.shaderGroupHandleSize (typically 32 bytes)
     * @param handleAlignment VkPhysicalDeviceRayTracingPipelinePropertiesKHR.shaderGroupHandleAlignment (typically 16 or 32 bytes)
     * @param baseAlignment   VkPhysicalDeviceRayTracingPipelinePropertiesKHR.shaderGroupBaseAlignment (typically 64 bytes)
     */
    public VulkanSBT(int handleSize, int handleAlignment, int baseAlignment) {
        this.handleSize = handleSize;
        this.handleAlignment = handleAlignment;
        this.baseAlignment = baseAlignment;

        this.raygenRegion = sbtArena.allocate(VkStridedDeviceAddressRegionKHR.layout());
        this.missRegion = sbtArena.allocate(VkStridedDeviceAddressRegionKHR.layout());
        this.hitRegion = sbtArena.allocate(VkStridedDeviceAddressRegionKHR.layout());
        this.callableRegion = sbtArena.allocate(VkStridedDeviceAddressRegionKHR.layout());
    }

    public static int alignUp(int value, int alignment) {
        return (value + alignment - 1) & ~(alignment - 1);
    }

    public static long alignUp(long value, long alignment) {
        return (value + alignment - 1) & ~(alignment - 1);
    }

    public VulkanSBT setRaygenCount(int count) {
        this.raygenShaderGroupCount = count;
        this.raygenEntrySize = alignUp(handleSize, baseAlignment);
        return this;
    }

    public VulkanSBT setMissCount(int count) {
        this.missShaderGroupCount = count;
        this.missEntrySize = alignUp(handleSize, handleAlignment);
        return this;
    }

    public VulkanSBT setHitCount(int count) {
        this.hitShaderGroupCount = count;
        this.hitEntrySize = alignUp(handleSize, handleAlignment);
        return this;
    }

    public VulkanSBT setCallableCount(int count) {
        this.callableShaderGroupCount = count;
        this.callableEntrySize = alignUp(handleSize, handleAlignment);
        return this;
    }

    public int getRaygenSectionSize() {
        return alignUp(raygenShaderGroupCount * raygenEntrySize, baseAlignment);
    }

    public int getMissSectionSize() {
        return alignUp(missShaderGroupCount * missEntrySize, baseAlignment);
    }

    public int getHitSectionSize() {
        return alignUp(hitShaderGroupCount * hitEntrySize, baseAlignment);
    }

    public int getCallableSectionSize() {
        return alignUp(callableShaderGroupCount * callableEntrySize, baseAlignment);
    }

    public int getTotalBufferSize() {
        return getRaygenSectionSize() + getMissSectionSize() + getHitSectionSize() + getCallableSectionSize();
    }

    /**
     * Builds and writes shader group handles into the SBT memory segment and populates Strided Regions.
     *
     * @param rawHandlesSegment   MemorySegment containing all shader group handles fetched from pipeline
     * @param targetMappedSegment Host-visible or mapped device memory segment for the SBT buffer
     * @param deviceAddress       GPU Virtual Address (vkGetBufferDeviceAddressKHR) of the SBT buffer
     */
    public void populate(MemorySegment rawHandlesSegment, MemorySegment targetMappedSegment, long deviceAddress) {
        this.sbtBufferDeviceAddress = deviceAddress;
        long currentOffset = 0L;

        // 1. Raygen Region (Stride must equal size for Raygen in Vulkan)
        int raygenSectionSize = getRaygenSectionSize();
        if (raygenShaderGroupCount > 0) {
            MemorySegment.copy(rawHandlesSegment, 0L, targetMappedSegment, currentOffset, (long) raygenShaderGroupCount * handleSize);
            setRegion(raygenRegion, deviceAddress + currentOffset, raygenEntrySize, raygenSectionSize);
            currentOffset += raygenSectionSize;
        }

        // 2. Miss Region
        int missSectionSize = getMissSectionSize();
        if (missShaderGroupCount > 0) {
            long sourceOffset = (long) raygenShaderGroupCount * handleSize;
            for (int i = 0; i < missShaderGroupCount; ++i) {
                MemorySegment.copy(rawHandlesSegment, sourceOffset + (long) i * handleSize,
                        targetMappedSegment, currentOffset + (long) i * missEntrySize, handleSize);
            }
            setRegion(missRegion, deviceAddress + currentOffset, missEntrySize, (long) missShaderGroupCount * missEntrySize);
            currentOffset += missSectionSize;
        }

        // 3. Hit Group Region
        int hitSectionSize = getHitSectionSize();
        if (hitShaderGroupCount > 0) {
            long sourceOffset = (long) (raygenShaderGroupCount + missShaderGroupCount) * handleSize;
            for (int i = 0; i < hitShaderGroupCount; ++i) {
                MemorySegment.copy(rawHandlesSegment, sourceOffset + (long) i * handleSize,
                        targetMappedSegment, currentOffset + (long) i * hitEntrySize, handleSize);
            }
            setRegion(hitRegion, deviceAddress + currentOffset, hitEntrySize, (long) hitShaderGroupCount * hitEntrySize);
            currentOffset += hitSectionSize;
        }

        // 4. Callable Region
        int callableSectionSize = getCallableSectionSize();
        if (callableShaderGroupCount > 0) {
            long sourceOffset = (long) (raygenShaderGroupCount + missShaderGroupCount + hitShaderGroupCount) * handleSize;
            for (int i = 0; i < callableShaderGroupCount; ++i) {
                MemorySegment.copy(rawHandlesSegment, sourceOffset + (long) i * handleSize,
                        targetMappedSegment, currentOffset + (long) i * callableEntrySize, handleSize);
            }
            setRegion(callableRegion, deviceAddress + currentOffset, callableEntrySize, (long) callableShaderGroupCount * callableEntrySize);
        }

        LOGGER.info("[VulkanSBT] SBT generated successfully: TotalSize={}B, Raygen={}, Miss={}, Hit={}, Callable={}",
                getTotalBufferSize(), raygenShaderGroupCount, missShaderGroupCount, hitShaderGroupCount, callableShaderGroupCount);
    }

    private static void setRegion(MemorySegment regionStruct, long deviceAddress, long stride, long size) {
        VkStridedDeviceAddressRegionKHR.deviceAddress(regionStruct, deviceAddress);
        VkStridedDeviceAddressRegionKHR.stride(regionStruct, stride);
        VkStridedDeviceAddressRegionKHR.size(regionStruct, size);
    }

    public MemorySegment getRaygenRegion() {
        return raygenRegion;
    }

    public MemorySegment getMissRegion() {
        return missRegion;
    }

    public MemorySegment getHitRegion() {
        return hitRegion;
    }

    public MemorySegment getCallableRegion() {
        return callableRegion;
    }

    public void destroy() {
        sbtArena.close();
    }
}
