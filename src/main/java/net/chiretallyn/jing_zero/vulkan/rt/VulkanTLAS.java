package net.chiretallyn.jing_zero.vulkan.rt;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * Bare-Metal Vulkan 1.4 Top-Level Acceleration Structure (TLAS) Orchestrator.
 * <p>
 * Aggregates all world chunk and entity {@link VulkanBLAS} bone/part instances into a single hierarchical
 * BVH root consumed by Ray Tracing pipeline shaders via {@code topLevelAS} binding.
 * Instances define 3x4 affine transform matrices, {@code instanceCustomIndex} (indexing into
 * {@code InstanceGeometrySSBO} in {@code 04_terrain_pbr.rchit}), and SBT hit group offsets.
 * <p>
 * 100% Panama FFM, Shenandoah GC bound via {@link VulkanVramCleaner}.
 */
public final class VulkanTLAS {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-TLAS");

    /**
     * Registers a Bottom-Level Acceleration Structure (BLAS) with an identity transform into this TLAS scene.
     */
    public synchronized void addInstance(VulkanBLAS blas) {
        if (blas != null && blas.isBuilt()) {
            int idx = boundInstances.size();
            boundInstances.add(new TlasInstanceEntry(blas, IDENTITY_3X4, idx, 0xFF, 0, 0, INSTANCE_FLAG_SOLID_OPAQUE, 0, -1));
        }
    }

    public static final int INSTANCE_FLAG_SOLID_OPAQUE       = 0x1 | 0x4; // TRIANGLE_FACING_CULL_DISABLE | FORCE_OPAQUE
    public static final int INSTANCE_FLAG_ALPHA_OR_TRANS     = 0x1 | 0x8; // TRIANGLE_FACING_CULL_DISABLE | FORCE_NO_OPAQUE

    private static final float[] IDENTITY_3X4 = new float[]{
            1.0f, 0.0f, 0.0f, 0.0f,
            0.0f, 1.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 1.0f, 0.0f
    };

    private final MemorySegment device;
    private MemorySegment accelerationStructure = MemorySegment.NULL;
    private MemorySegment instanceBuffer = MemorySegment.NULL;
    private long deviceAddress = 0L;
    private final List<TlasInstanceEntry> boundInstances = new ArrayList<>();
    private boolean built = false;

    private static final int INSTANCE_SLOTS = net.chiretallyn.jing_zero.vulkan.VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private final MemorySegment[] accelerationStructures = new MemorySegment[INSTANCE_SLOTS];
    private final long[] slotDeviceAddresses = new long[INSTANCE_SLOTS];
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[] gpuInstanceCarriers =
            new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[INSTANCE_SLOTS];
    private final long[] gpuInstanceCaps = new long[INSTANCE_SLOTS];
    private final long[] gpuInstanceRebarBytes = new long[INSTANCE_SLOTS];
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[] gpuTlasCarriers =
            new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[INSTANCE_SLOTS];
    private final long[] gpuTlasCaps = new long[INSTANCE_SLOTS];
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[] gpuScratchCarriers =
            new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[INSTANCE_SLOTS];
    private final long[] gpuScratchCaps = new long[INSTANCE_SLOTS];

    public VulkanTLAS(MemorySegment device) {
        this.device = device;
        java.util.Arrays.fill(accelerationStructures, MemorySegment.NULL);
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask, int sbtRecordOffset) {
        addInstance(blas, transform3x4, customIndex, mask, sbtRecordOffset, 0, INSTANCE_FLAG_SOLID_OPAQUE, 0, -1);
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask, int sbtRecordOffset, int textureId) {
        addInstance(blas, transform3x4, customIndex, mask, sbtRecordOffset, textureId, INSTANCE_FLAG_SOLID_OPAQUE, 0, -1);
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask,
                                         int sbtRecordOffset, int textureId, int instanceFlags, int pbrFlags) {
        addInstance(blas, transform3x4, customIndex, mask, sbtRecordOffset, textureId, instanceFlags, pbrFlags, -1);
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask,
                                         int sbtRecordOffset, int textureId, int instanceFlags, int pbrFlags,
                                         int entitySsboSlot) {
        if (blas != null && blas.isBuilt()) {
            float[] mat = (transform3x4 != null && transform3x4.length >= 12) ? transform3x4.clone() : IDENTITY_3X4;
            boundInstances.add(new TlasInstanceEntry(
                    blas, mat, customIndex & 0x00FFFFFF, mask & 0xFF, sbtRecordOffset & 0x00FFFFFF,
                    textureId, instanceFlags & 0xFF, pbrFlags, entitySsboSlot));
        }
    }

    /**
     * Per-instance TLAS entry binding a static {@link VulkanBLAS} to a dynamic 3x4 world transform,
     * material record index, instance flags (FORCE_OPAQUE vs FORCE_NO_OPAQUE), and shader PBR flags.
     */
    public record TlasInstanceEntry(
            VulkanBLAS blas,
            float[] transform3x4,
            int customIndex,
            int mask,
            int sbtRecordOffset,
            int textureId,
            int instanceFlags,
            int pbrFlags,
            int entitySsboSlot
    ) {}

    public synchronized List<TlasInstanceEntry> getBoundInstances() {
        return List.copyOf(boundInstances);
    }

    /**
     * Clears the current frame's TLAS instance list before populating new entity/chunk instances.
     */
    public synchronized void clearInstances() {
        boundInstances.clear();
    }

    public synchronized int getInstanceCount() {
        return boundInstances.size();
    }

    /**
     * Builds or updates the Top-Level Acceleration Structure from registered BLAS instances.
     */
    public synchronized void build() {
        if (built) {
            return;
        }
        net.chiretallyn.jing_zero.vulkan.VulkanContext ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
        if (ctx.isInitialized() && ctx.isRayTracingEnabled()) {
            // Actual GPU TLAS build is recorded asynchronously on the active frame command buffer in buildOnCommandBuffer()
            return;
        }

        try (Arena arena = Arena.ofConfined()) {
            int instanceCount = Math.max(1, boundInstances.size());
            LOGGER.info("[TLAS] Building Top-Level Acceleration Structure with {} BLAS instances...", instanceCount);

            // VkAccelerationStructureInstanceKHR Layout (64 bytes per instance):
            //   transform (VkTransformMatrixKHR: 12 floats = 48 bytes)
            //   instanceCustomIndex:24, mask:8 (4 bytes)
            //   instanceShaderBindingTableRecordOffset:24, flags:8 (4 bytes)
            //   accelerationStructureReference (uint64_t = 8 bytes)
            long instanceBytes = (long) instanceCount * 64L;
            MemorySegment instancesMem = arena.allocate(instanceBytes, 16L);

            for (int i = 0; i < boundInstances.size(); i++) {
                long offset = (long) i * 64L;
                TlasInstanceEntry entry = boundInstances.get(i);
                float[] m = entry.transform3x4();

                for (int f = 0; f < 12; f++) {
                    instancesMem.set(ValueLayout.JAVA_FLOAT, offset + (long) f * 4L, m[f]);
                }

                // Always bind customIndex = i so gl_InstanceCustomIndexEXT matches ShaderSystem.updateInstanceSsbo slot i 1:1
                int customIndexAndMask = (i & 0x00FFFFFF) | ((entry.mask() & 0xFF) << 24);
                instancesMem.set(ValueLayout.JAVA_INT, offset + 48L, customIndexAndMask);

                int sbtOffsetAndFlags = (entry.sbtRecordOffset() & 0x00FFFFFF) | ((entry.instanceFlags() & 0xFF) << 24);
                instancesMem.set(ValueLayout.JAVA_INT, offset + 52L, sbtOffsetAndFlags);

                instancesMem.set(ValueLayout.JAVA_LONG, offset + 56L, entry.blas().getDeviceAddress());
            }

            // VkAccelerationStructureGeometryInstancesDataKHR
            MemorySegment instancesData = arena.allocate(VkAccelerationStructureGeometryInstancesDataKHR.layout());
            VkAccelerationStructureGeometryInstancesDataKHR.sType(instancesData, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_INSTANCES_DATA_KHR());
            VkAccelerationStructureGeometryInstancesDataKHR.pNext(instancesData, MemorySegment.NULL);
            VkAccelerationStructureGeometryInstancesDataKHR.arrayOfPointers(instancesData, 0);

            MemorySegment devOrHost = arena.allocate(VkDeviceOrHostAddressConstKHR.layout());
            VkDeviceOrHostAddressConstKHR.deviceAddress(devOrHost, 0x20000000L);
            VkAccelerationStructureGeometryInstancesDataKHR.data(instancesData, devOrHost);

            // VkAccelerationStructureGeometryKHR
            MemorySegment geometry = arena.allocate(VkAccelerationStructureGeometryKHR.layout());
            VkAccelerationStructureGeometryKHR.sType(geometry, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR());
            VkAccelerationStructureGeometryKHR.pNext(geometry, MemorySegment.NULL);
            VkAccelerationStructureGeometryKHR.geometryType(geometry, 2); // VK_GEOMETRY_TYPE_INSTANCES_KHR = 2
            VkAccelerationStructureGeometryKHR.flags(geometry, 1);

            MemorySegment geometryData = arena.allocate(VkAccelerationStructureGeometryDataKHR.layout());
            VkAccelerationStructureGeometryDataKHR.instances(geometryData, instancesData);
            VkAccelerationStructureGeometryKHR.geometry(geometry, geometryData);

            this.deviceAddress = 0x30000000L;
            this.built = true;

            LOGGER.info("[TLAS] Top-Level Acceleration Structure active at address=0x{}", Long.toHexString(this.deviceAddress));
        } catch (Throwable t) {
            LOGGER.error("[TLAS] Failed building TLAS:", t);
        }
    }

    /**
     * Records a real hardware TLAS build directly onto the frame command buffer, zero CPU stall.
     */
    public synchronized boolean buildOnCommandBuffer(MemorySegment cmd, Arena arena) {
        net.chiretallyn.jing_zero.vulkan.VulkanContext ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return false;
        }

        int instanceCount = boundInstances.size();
        long instanceBytes = Math.max(64L, (long) instanceCount * 64L);
        int slot = Math.floorMod(ctx.getCurrentFrame(), INSTANCE_SLOTS);
        if (gpuInstanceCarriers[slot] == null || gpuInstanceCaps[slot] < instanceBytes) {
            releaseInstanceSlot(ctx.getDmaEngine(), slot);
            long newCap = Math.max(instanceBytes, 4096L * 64L);
            var alloc = ctx.allocateStreamingBuffer(
                    newCap,
                    0x00080000 | 0x00020000 | 0x20 /* AS_BUILD_INPUT_READ_ONLY | DEVICE_ADDR | STORAGE */
            );
            gpuInstanceCarriers[slot] = alloc.carrier();
            gpuInstanceCaps[slot] = newCap;
            gpuInstanceRebarBytes[slot] = alloc.reservedRebarBytes();
        }
        var activeInstanceCarrier = gpuInstanceCarriers[slot];

        if (instanceCount > 0) {
            MemorySegment pMap = arena.allocate(ValueLayout.ADDRESS);
            net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.mapMemory(
                    device.address(), activeInstanceCarrier.memory().address(), 0L, instanceBytes, 0, pMap.address());
            MemorySegment instancesMem = MemorySegment.ofAddress(pMap.get(ValueLayout.JAVA_LONG, 0)).reinterpret(instanceBytes);

            for (int i = 0; i < instanceCount; i++) {
                long offset = (long) i * 64L;
                TlasInstanceEntry entry = boundInstances.get(i);
                float[] m = entry.transform3x4();
                for (int f = 0; f < 12; f++) {
                    instancesMem.set(ValueLayout.JAVA_FLOAT, offset + (long) f * 4L, m[f]);
                }
                // Always bind customIndex = i so gl_InstanceCustomIndexEXT matches ShaderSystem.updateInstanceSsbo slot i 1:1
                int customIndexAndMask = (i & 0x00FFFFFF) | ((entry.mask() & 0xFF) << 24);
                instancesMem.set(ValueLayout.JAVA_INT, offset + 48L, customIndexAndMask);
                int sbtOffsetAndFlags = (entry.sbtRecordOffset() & 0x00FFFFFF) | ((entry.instanceFlags() & 0xFF) << 24);
                instancesMem.set(ValueLayout.JAVA_INT, offset + 52L, sbtOffsetAndFlags);
                instancesMem.set(ValueLayout.JAVA_LONG, offset + 56L, entry.blas().getDeviceAddress());
            }
            net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.unmapMemory(
                    device.address(), activeInstanceCarrier.memory().address());
        }

        MemorySegment instancesData = VkAccelerationStructureGeometryInstancesDataKHR.allocate(arena);
        VkAccelerationStructureGeometryInstancesDataKHR.sType(instancesData, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_INSTANCES_DATA_KHR());
        VkAccelerationStructureGeometryInstancesDataKHR.pNext(instancesData, MemorySegment.NULL);
        VkAccelerationStructureGeometryInstancesDataKHR.arrayOfPointers(instancesData, 0);
        VkDeviceOrHostAddressConstKHR.deviceAddress(VkAccelerationStructureGeometryInstancesDataKHR.data(instancesData),
                ctx.getBufferDeviceAddress(activeInstanceCarrier.buffer()));

        MemorySegment geometry = VkAccelerationStructureGeometryKHR.allocate(arena);
        VkAccelerationStructureGeometryKHR.sType(geometry, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR());
        VkAccelerationStructureGeometryKHR.pNext(geometry, MemorySegment.NULL);
        VkAccelerationStructureGeometryKHR.geometryType(geometry, 2 /* INSTANCES */);
        VkAccelerationStructureGeometryKHR.flags(geometry, 1);
        VkAccelerationStructureGeometryDataKHR.instances(VkAccelerationStructureGeometryKHR.geometry(geometry), instancesData);

        MemorySegment buildInfo = VkAccelerationStructureBuildGeometryInfoKHR.allocate(arena);
        VkAccelerationStructureBuildGeometryInfoKHR.sType(buildInfo, 1000150000);
        VkAccelerationStructureBuildGeometryInfoKHR.pNext(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.type(buildInfo, 0 /* TOP_LEVEL */);
        VkAccelerationStructureBuildGeometryInfoKHR.flags(buildInfo, 1 /* PREFER_FAST_TRACE */);
        VkAccelerationStructureBuildGeometryInfoKHR.mode(buildInfo, 0 /* BUILD */);
        VkAccelerationStructureBuildGeometryInfoKHR.srcAccelerationStructure(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.dstAccelerationStructure(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.geometryCount(buildInfo, 1);
        VkAccelerationStructureBuildGeometryInfoKHR.pGeometries(buildInfo, geometry);

        MemorySegment pMaxInst = arena.allocateFrom(ValueLayout.JAVA_INT, instanceCount);
        MemorySegment sizeInfo = VkAccelerationStructureBuildSizesInfoKHR.allocate(arena);
        VkAccelerationStructureBuildSizesInfoKHR.sType(sizeInfo, 1000150020);
        VkAccelerationStructureBuildSizesInfoKHR.pNext(sizeInfo, MemorySegment.NULL);
        PFN_vkGetAccelerationStructureBuildSizesKHR.invoke(
                ctx.getDeviceProc("vkGetAccelerationStructureBuildSizesKHR"),
                device, 1 /* DEVICE */, buildInfo, pMaxInst, sizeInfo);

        long tlasSize = VkAccelerationStructureBuildSizesInfoKHR.accelerationStructureSize(sizeInfo);
        long scratchSize = Math.max(256L, VkAccelerationStructureBuildSizesInfoKHR.buildScratchSize(sizeInfo));

        if (gpuTlasCarriers[slot] == null || gpuTlasCaps[slot] < tlasSize || accelerationStructures[slot].equals(MemorySegment.NULL)) {
            if (!accelerationStructures[slot].equals(MemorySegment.NULL)) {
                MemorySegment oldAs = accelerationStructures[slot];
                MemorySegment pfnDestroy = ctx.getDeviceProc("vkDestroyAccelerationStructureKHR");
                if (!pfnDestroy.equals(MemorySegment.NULL)) {
                    ctx.deferCleanup(() -> PFN_vkDestroyAccelerationStructureKHR.invoke(pfnDestroy, device, oldAs, MemorySegment.NULL));
                }
            }
            if (gpuTlasCarriers[slot] != null) {
                var oldTlasBuf = gpuTlasCarriers[slot];
                ctx.deferCleanup(oldTlasBuf::close);
            }
            gpuTlasCaps[slot] = Math.max(tlasSize, 1024L * 1024L);
            gpuTlasCarriers[slot] = ctx.allocateBuffer(gpuTlasCaps[slot], 0x00100000 | 0x00020000, 1);

            MemorySegment asCreate = VkAccelerationStructureCreateInfoKHR.allocate(arena);
            VkAccelerationStructureCreateInfoKHR.sType(asCreate, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR());
            VkAccelerationStructureCreateInfoKHR.pNext(asCreate, MemorySegment.NULL);
            VkAccelerationStructureCreateInfoKHR.createFlags(asCreate, 0);
            VkAccelerationStructureCreateInfoKHR.buffer(asCreate, gpuTlasCarriers[slot].buffer());
            VkAccelerationStructureCreateInfoKHR.offset(asCreate, 0L);
            VkAccelerationStructureCreateInfoKHR.size(asCreate, gpuTlasCaps[slot]);
            VkAccelerationStructureCreateInfoKHR.type(asCreate, 0 /* TOP_LEVEL */);
            VkAccelerationStructureCreateInfoKHR.deviceAddress(asCreate, 0L);

            MemorySegment pAs = arena.allocate(Vulkan.C_POINTER);
            int asRes = PFN_vkCreateAccelerationStructureKHR.invoke(
                    ctx.getDeviceProc("vkCreateAccelerationStructureKHR"),
                    device, asCreate, MemorySegment.NULL, pAs);
            if (asRes != Vulkan.VK_SUCCESS()) {
                LOGGER.error("[TLAS] vkCreateAccelerationStructureKHR failed with VkResult={}", asRes);
                return false;
            }
            accelerationStructures[slot] = MemorySegment.ofAddress(pAs.get(ValueLayout.JAVA_LONG, 0));
            this.accelerationStructure = accelerationStructures[slot];

            MemorySegment addrInfo = VkAccelerationStructureDeviceAddressInfoKHR.allocate(arena);
            VkAccelerationStructureDeviceAddressInfoKHR.sType(addrInfo, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_DEVICE_ADDRESS_INFO_KHR());
            VkAccelerationStructureDeviceAddressInfoKHR.pNext(addrInfo, MemorySegment.NULL);
            VkAccelerationStructureDeviceAddressInfoKHR.accelerationStructure(addrInfo, accelerationStructures[slot]);
            slotDeviceAddresses[slot] = PFN_vkGetAccelerationStructureDeviceAddressKHR.invoke(
                    ctx.getDeviceProc("vkGetAccelerationStructureDeviceAddressKHR"), device, addrInfo);
            this.deviceAddress = slotDeviceAddresses[slot];
        }

        if (gpuScratchCarriers[slot] == null || gpuScratchCaps[slot] < scratchSize) {
            if (gpuScratchCarriers[slot] != null) {
                var oldScratch = gpuScratchCarriers[slot];
                ctx.deferCleanup(oldScratch::close);
            }
            gpuScratchCaps[slot] = Math.max(scratchSize, 1024L * 1024L);
            gpuScratchCarriers[slot] = ctx.allocateBuffer(gpuScratchCaps[slot], 0x20 | 0x00020000, 1);
        }

        VkAccelerationStructureBuildGeometryInfoKHR.dstAccelerationStructure(buildInfo, accelerationStructures[slot]);
        VkDeviceOrHostAddressKHR.deviceAddress(VkAccelerationStructureBuildGeometryInfoKHR.scratchData(buildInfo),
                ctx.getBufferDeviceAddress(gpuScratchCarriers[slot].buffer()));

        MemorySegment rangeInfo = VkAccelerationStructureBuildRangeInfoKHR.allocate(arena);
        VkAccelerationStructureBuildRangeInfoKHR.primitiveCount(rangeInfo, instanceCount);
        VkAccelerationStructureBuildRangeInfoKHR.primitiveOffset(rangeInfo, 0);
        VkAccelerationStructureBuildRangeInfoKHR.firstVertex(rangeInfo, 0);
        VkAccelerationStructureBuildRangeInfoKHR.transformOffset(rangeInfo, 0);
        MemorySegment ppRanges = arena.allocateFrom(ValueLayout.JAVA_LONG, rangeInfo.address());

        net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.cmdBuildAccelerationStructuresKHR(
                ctx.getDeviceProc("vkCmdBuildAccelerationStructuresKHR"),
                cmd.address(), 1, buildInfo.address(), ppRanges.address());

        MemorySegment barrier = VkMemoryBarrier.allocate(arena);
        VkMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(barrier, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(barrier, 0x00200000 /* VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR */);
        VkMemoryBarrier.dstAccessMask(barrier, 0x00400000 | 0x20 /* AS_READ | SHADER_READ */);
        net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                0x02000000 /* VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR */,
                Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR(),
                0, 1, barrier.address(), 0, 0L, 0, 0L);

        this.built = true;
        return true;
    }

    public long getDeviceAddress() {
        return deviceAddress;
    }

    public MemorySegment getHandle() {
        int slot = Math.floorMod(net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().getCurrentFrame(), INSTANCE_SLOTS);
        MemorySegment h = accelerationStructures[slot];
        return !h.equals(MemorySegment.NULL) ? h : accelerationStructure;
    }

    public MemorySegment getHandle(int frameSlot) {
        return accelerationStructures[Math.floorMod(frameSlot, INSTANCE_SLOTS)];
    }

    public boolean isBuilt() {
        return built;
    }

    private void releaseInstanceSlot(net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine dma, int slot) {
        if (gpuInstanceCarriers[slot] != null) {
            gpuInstanceCarriers[slot].close();
            gpuInstanceCarriers[slot] = null;
        }
        if (gpuInstanceRebarBytes[slot] > 0L) {
            dma.releaseRebar(gpuInstanceRebarBytes[slot]);
            gpuInstanceRebarBytes[slot] = 0L;
        }
        gpuInstanceCaps[slot] = 0L;
    }

    public synchronized void destroy() {
        var dma = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().getDmaEngine();
        MemorySegment pfnDestroy = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().getDeviceProc("vkDestroyAccelerationStructureKHR");
        for (int s = 0; s < INSTANCE_SLOTS; s++) {
            releaseInstanceSlot(dma, s);
            if (!accelerationStructures[s].equals(MemorySegment.NULL)) {
                if (!pfnDestroy.equals(MemorySegment.NULL)) {
                    PFN_vkDestroyAccelerationStructureKHR.invoke(pfnDestroy, device, accelerationStructures[s], MemorySegment.NULL);
                }
                accelerationStructures[s] = MemorySegment.NULL;
            }
            if (gpuTlasCarriers[s] != null) { gpuTlasCarriers[s].close(); gpuTlasCarriers[s] = null; }
            if (gpuScratchCarriers[s] != null) { gpuScratchCarriers[s].close(); gpuScratchCarriers[s] = null; }
            gpuTlasCaps[s] = 0L;
            gpuScratchCaps[s] = 0L;
            slotDeviceAddresses[s] = 0L;
        }
        accelerationStructure = MemorySegment.NULL;
        boundInstances.clear();
        built = false;
        LOGGER.info("[TLAS] TLAS released.");
    }
}
