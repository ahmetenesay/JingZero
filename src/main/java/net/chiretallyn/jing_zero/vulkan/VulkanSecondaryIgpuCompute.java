package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.shader.ShadercCompiler;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Vendor-agnostic secondary Vulkan {@code VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU} (iGPU)
 * asynchronous compute offload engine.
 * <p>
 * Discovers any installed integrated GPU (Intel Xe / Core Ultra Graphics, AMD Radeon iGPU, etc.)
 * distinct from the primary discrete GPU (dGPU) on the same {@link VulkanContext} {@code VkInstance},
 * creating a lightweight standalone {@code VkDevice} + single compute queue + host-visible coherent
 * buffers. Runs low-frequency compute jobs such as {@code lod_svo_gen.spv} (Distant Horizons
 * normals, steep-cliff classification, loaded-mask culling, and SVO occupancy packing) silently
 * on the iGPU with zero dGPU frame-time penalty and zero cross-GPU framebuffer PCIe copy!
 */
public final class VulkanSecondaryIgpuCompute implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-iGPUCompute");
    private static final VulkanSecondaryIgpuCompute INSTANCE = new VulkanSecondaryIgpuCompute();

    private static final int VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU = 1;
    private static final int VK_QUEUE_COMPUTE_BIT = 0x00000002;
    private static final int VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT = 0x00000002;
    private static final int VK_MEMORY_PROPERTY_HOST_COHERENT_BIT = 0x00000004;
    private static final int VK_BUFFER_USAGE_STORAGE_BUFFER_BIT = 0x00000020;

    private boolean initAttempted = false;
    private boolean available = false;
    private String adapterName = "None";
    private int vendorId = 0;

    private MemorySegment ownedInstance = MemorySegment.NULL;
    private MemorySegment physDevice = MemorySegment.NULL;
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment computeQueue = MemorySegment.NULL;
    private int computeQueueFamily = -1;
    private MemorySegment commandPool = MemorySegment.NULL;
    private MemorySegment commandBuffer = MemorySegment.NULL;
    private MemorySegment fence = MemorySegment.NULL;

    // DH lod_svo_gen.spv pipeline & host-visible coherent storage buffers
    private MemorySegment descSetLayout = MemorySegment.NULL;
    private MemorySegment pipeLayout = MemorySegment.NULL;
    private MemorySegment descPool = MemorySegment.NULL;
    private MemorySegment descSet = MemorySegment.NULL;
    private MemorySegment computePipeline = MemorySegment.NULL;

    private MemorySegment outCellsBuf = MemorySegment.NULL;
    private MemorySegment outCellsMem = MemorySegment.NULL;
    private MemorySegment outCellsMapped = MemorySegment.NULL;
    private long outCellsBytes = 0L;

    private MemorySegment maskBuf = MemorySegment.NULL;
    private MemorySegment maskMem = MemorySegment.NULL;
    private MemorySegment maskMapped = MemorySegment.NULL;
    private long maskBytes = 0L;

    private MemorySegment realSamplesBuf = MemorySegment.NULL;
    private MemorySegment realSamplesMem = MemorySegment.NULL;
    private MemorySegment realSamplesMapped = MemorySegment.NULL;
    private long realSamplesBytes = 0L;

    private VulkanSecondaryIgpuCompute() {
    }

    public static VulkanSecondaryIgpuCompute getInstance() {
        return INSTANCE;
    }

    public synchronized boolean isAvailable() {
        return available;
    }

    public synchronized String getAdapterName() {
        return adapterName;
    }

    public synchronized int getVendorId() {
        return vendorId;
    }

    /**
     * Probes the primary {@code VkInstance} once for a distinct {@code INTEGRATED_GPU} and creates
     * a minimal secondary compute device + {@code lod_svo_gen.spv} pipeline if present.
     */
    public synchronized boolean ensureInitialized(long cellBufBytes, long maskBufBytes) {
        if (initAttempted) {
            return available;
        }
        initAttempted = true;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx == null || ctx.getVkInstance().equals(MemorySegment.NULL) || ctx.getPhysicalDeviceInfo() == null) {
            return false;
        }
        String primaryName = ctx.getPhysicalDeviceInfo().name();
        int primaryVendor = ctx.getPhysicalDeviceInfo().vendorId();

        try (Arena arena = Arena.ofConfined()) {
            // Create an isolated headless compute VkInstance (bypasses Streamline/surface layers
            // and prevents NVIDIA Optimus implicit layer from calling vkGetDeviceQueue(-1) on Intel/AMD iGPUs).
            MemorySegment appInfo = VkApplicationInfo.allocate(arena);
            appInfo.fill((byte) 0);
            VkApplicationInfo.sType(appInfo, Vulkan.VK_STRUCTURE_TYPE_APPLICATION_INFO());
            VkApplicationInfo.pApplicationName(appInfo, arena.allocateFrom("JingZero-SecondaryCompute"));
            VkApplicationInfo.applicationVersion(appInfo, 1);
            VkApplicationInfo.pEngineName(appInfo, arena.allocateFrom("JingZero"));
            VkApplicationInfo.engineVersion(appInfo, 1);
            int igpuApiVersion = Vulkan.VK_API_VERSION_1_3();
            MemorySegment pLoaderApi = arena.allocate(Vulkan.C_INT);
            if (Vulkan.vkEnumerateInstanceVersion(pLoaderApi) == Vulkan.VK_SUCCESS()) {
                int loaderVer = pLoaderApi.get(ValueLayout.JAVA_INT, 0);
                if (loaderVer >= Vulkan.VK_API_VERSION_1_4()) {
                    igpuApiVersion = Vulkan.VK_API_VERSION_1_4();
                } else if (loaderVer >= Vulkan.VK_API_VERSION_1_3()) {
                    igpuApiVersion = Vulkan.VK_API_VERSION_1_3();
                } else {
                    igpuApiVersion = Vulkan.VK_API_VERSION_1_2();
                }
            }
            VkApplicationInfo.apiVersion(appInfo, igpuApiVersion);

            MemorySegment instInfo = VkInstanceCreateInfo.allocate(arena);
            instInfo.fill((byte) 0);
            VkInstanceCreateInfo.sType(instInfo, Vulkan.VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO());
            VkInstanceCreateInfo.pApplicationInfo(instInfo, appInfo);

            MemorySegment pInst = arena.allocate(Vulkan.C_POINTER);
            MemorySegment instance;
            if (Vulkan.vkCreateInstance(instInfo, MemorySegment.NULL, pInst) == Vulkan.VK_SUCCESS()) {
                this.ownedInstance = MemorySegment.ofAddress(pInst.get(ValueLayout.JAVA_LONG, 0));
                instance = this.ownedInstance;
            } else {
                instance = ctx.getVkInstance();
            }

            MemorySegment pCount = arena.allocate(Vulkan.C_INT);
            if (Vulkan.vkEnumeratePhysicalDevices(instance, pCount, MemorySegment.NULL) != Vulkan.VK_SUCCESS()) {
                close();
                return false;
            }
            int count = pCount.get(ValueLayout.JAVA_INT, 0);
            if (count < 2) {
                LOGGER.info("[VulkanSecondaryIgpuCompute] Single GPU system detected; iGPU compute offload inactive.");
                close();
                return false;
            }
            MemorySegment pDevices = arena.allocate(MemoryLayout.sequenceLayout(count, Vulkan.C_POINTER));
            Vulkan.vkEnumeratePhysicalDevices(instance, pCount, pDevices);

            MemorySegment chosen = MemorySegment.NULL;
            int chosenQueueFam = -1;
            String chosenName = "";
            int chosenVendor = 0;

            for (int i = 0; i < count; i++) {
                MemorySegment cand = pDevices.getAtIndex(Vulkan.C_POINTER, i);
                MemorySegment props = VkPhysicalDeviceProperties.allocate(arena);
                Vulkan.vkGetPhysicalDeviceProperties(cand, props);
                int devType = VkPhysicalDeviceProperties.deviceType(props);
                if (devType != VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU) {
                    continue;
                }
                String candName = VkPhysicalDeviceProperties.deviceName(props).getString(0);
                int candVendor = VkPhysicalDeviceProperties.vendorID(props);
                if (candVendor == primaryVendor && candName.equals(primaryName)) {
                    continue;
                }
                int qFam = findComputeQueueFamily(cand, arena);
                if (qFam < 0) {
                    continue;
                }
                chosen = cand;
                chosenQueueFam = qFam;
                chosenName = candName;
                chosenVendor = candVendor;
                break;
            }

            if (chosen.equals(MemorySegment.NULL)) {
                LOGGER.info("[VulkanSecondaryIgpuCompute] No distinct INTEGRATED_GPU found; falling back to primary GPU.");
                close();
                return false;
            }

            this.physDevice = chosen;
            this.computeQueueFamily = chosenQueueFam;
            this.adapterName = chosenName;
            this.vendorId = chosenVendor;

            // Create minimal secondary VkDevice with a single compute queue
            MemorySegment qPrio = arena.allocateFrom(ValueLayout.JAVA_FLOAT, 1.0f);
            MemorySegment qCreate = VkDeviceQueueCreateInfo.allocate(arena);
            qCreate.fill((byte) 0);
            VkDeviceQueueCreateInfo.sType(qCreate, Vulkan.VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO());
            VkDeviceQueueCreateInfo.queueFamilyIndex(qCreate, chosenQueueFam);
            VkDeviceQueueCreateInfo.queueCount(qCreate, 1);
            VkDeviceQueueCreateInfo.pQueuePriorities(qCreate, qPrio);

            MemorySegment devCreate = VkDeviceCreateInfo.allocate(arena);
            devCreate.fill((byte) 0);
            VkDeviceCreateInfo.sType(devCreate, Vulkan.VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO());
            VkDeviceCreateInfo.queueCreateInfoCount(devCreate, 1);
            VkDeviceCreateInfo.pQueueCreateInfos(devCreate, qCreate);

            MemorySegment pDev = arena.allocate(Vulkan.C_POINTER);
            int devRes = Vulkan.vkCreateDevice(chosen, devCreate, MemorySegment.NULL, pDev);
            if (devRes != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[VulkanSecondaryIgpuCompute] Failed to create secondary iGPU VkDevice (res={}).", devRes);
                return false;
            }
            this.device = MemorySegment.ofAddress(pDev.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pQueue = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkGetDeviceQueue(device, chosenQueueFam, 0, pQueue);
            this.computeQueue = MemorySegment.ofAddress(pQueue.get(ValueLayout.JAVA_LONG, 0));

            // Command pool, command buffer, fence
            MemorySegment poolInfo = VkCommandPoolCreateInfo.allocate(arena);
            poolInfo.fill((byte) 0);
            VkCommandPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO());
            VkCommandPoolCreateInfo.flags(poolInfo, 2 /* RESET_COMMAND_BUFFER */);
            VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, chosenQueueFam);
            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateCommandPool(device, poolInfo, MemorySegment.NULL, pPool) != Vulkan.VK_SUCCESS()) {
                close();
                return false;
            }
            this.commandPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment cmdAlloc = VkCommandBufferAllocateInfo.allocate(arena);
            cmdAlloc.fill((byte) 0);
            VkCommandBufferAllocateInfo.sType(cmdAlloc, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO());
            VkCommandBufferAllocateInfo.commandPool(cmdAlloc, commandPool);
            VkCommandBufferAllocateInfo.level(cmdAlloc, 0 /* PRIMARY */);
            VkCommandBufferAllocateInfo.commandBufferCount(cmdAlloc, 1);
            MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkAllocateCommandBuffers(device, cmdAlloc, pCmd) != Vulkan.VK_SUCCESS()) {
                close();
                return false;
            }
            this.commandBuffer = MemorySegment.ofAddress(pCmd.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment fenceInfo = VkFenceCreateInfo.allocate(arena);
            fenceInfo.fill((byte) 0);
            VkFenceCreateInfo.sType(fenceInfo, Vulkan.VK_STRUCTURE_TYPE_FENCE_CREATE_INFO());
            MemorySegment pFence = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateFence(device, fenceInfo, MemorySegment.NULL, pFence) != Vulkan.VK_SUCCESS()) {
                close();
                return false;
            }
            this.fence = MemorySegment.ofAddress(pFence.get(ValueLayout.JAVA_LONG, 0));

            // Allocate host-visible coherent storage buffers (zero PCIe copy overhead on UMA iGPU!)
            this.outCellsBytes = cellBufBytes;
            this.maskBytes = maskBufBytes;
            this.realSamplesBytes = cellBufBytes;
            MemorySegment[] c0 = createHostCoherentStorageBuffer(cellBufBytes, arena);
            MemorySegment[] c1 = createHostCoherentStorageBuffer(maskBufBytes, arena);
            MemorySegment[] c2 = createHostCoherentStorageBuffer(cellBufBytes, arena);
            if (c0 == null || c1 == null || c2 == null) {
                close();
                return false;
            }
            this.outCellsBuf = c0[0];
            this.outCellsMem = c0[1];
            this.outCellsMapped = c0[2];
            this.maskBuf = c1[0];
            this.maskMem = c1[1];
            this.maskMapped = c1[2];
            this.realSamplesBuf = c2[0];
            this.realSamplesMem = c2[1];
            this.realSamplesMapped = c2[2];

            if (!initLodSvoPipeline(arena)) {
                close();
                return false;
            }

            this.available = true;
            LOGGER.info("[VulkanSecondaryIgpuCompute] Secondary iGPU compute engine ONLINE: '{}' (vendor=0x{}, qFamily={}) — silent DH lod_svo_gen offload active!",
                    chosenName, Integer.toHexString(chosenVendor), chosenQueueFam);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanSecondaryIgpuCompute] Secondary iGPU init skipped: {}", t.getMessage());
            close();
            return false;
        }
    }

    /**
     * Executes DH {@code lod_svo_gen.spv} synchronously on the worker thread via the secondary iGPU
     * (never touches the dGPU or Render Thread!). Returns {@code true} if execution succeeded.
     */
    public synchronized boolean dispatchDhLodCompute(
            int maskMinCx, int maskMinCz, int maskSideChunks, int maskFlags, int[] loadedMaskBits,
            int[] realSamples,
            int gpuOriginX, int gpuOriginZ, int gpuCellSize, int gridSide,
            long seed, int seaLevel, int dimFlags,
            float camX, float camZ, float minBuildY, float distBlocks,
            int lodLevels, int transitionThreshold, int textureMode, int geometryMode) {
        if (!available || device.equals(MemorySegment.NULL) || computePipeline.equals(MemorySegment.NULL)) {
            return false;
        }
        try (Arena arena = Arena.ofConfined()) {
            maskMapped.set(ValueLayout.JAVA_INT, 0L, maskMinCx);
            maskMapped.set(ValueLayout.JAVA_INT, 4L, maskMinCz);
            maskMapped.set(ValueLayout.JAVA_INT, 8L, maskSideChunks);
            maskMapped.set(ValueLayout.JAVA_INT, 12L, maskFlags);
            MemorySegment.copy(loadedMaskBits, 0, maskMapped, ValueLayout.JAVA_INT, 16L, loadedMaskBits.length);

            int sampleInts = (int) Math.min(realSamples.length, realSamplesBytes / 4L);
            MemorySegment.copy(realSamples, 0, realSamplesMapped, ValueLayout.JAVA_INT, 0L, sampleInts);

            Vulkan.vkResetFences(device, 1, arena.allocateFrom(ValueLayout.JAVA_LONG, fence.address()));
            Vulkan.vkResetCommandBuffer(commandBuffer, 0);

            MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
            beginInfo.fill((byte) 0);
            VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
            VkCommandBufferBeginInfo.flags(beginInfo, 1 /* ONE_TIME_SUBMIT */);
            Vulkan.vkBeginCommandBuffer(commandBuffer, beginInfo);

            Vulkan.vkCmdBindPipeline(commandBuffer, 1 /* COMPUTE */, computePipeline);
            Vulkan.vkCmdBindDescriptorSets(commandBuffer, 1, pipeLayout, 0, 1,
                    arena.allocateFrom(ValueLayout.JAVA_LONG, descSet.address()), 0, MemorySegment.NULL);

            MemorySegment pushBuf = arena.allocate(64, 4);
            ByteBuffer bb = pushBuf.asByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
            bb.putInt(gpuOriginX).putInt(gpuOriginZ).putInt(gpuCellSize).putInt(gridSide);
            bb.putInt((int) seed).putInt((int) (seed >>> 32)).putInt(seaLevel).putInt(dimFlags | 4);
            bb.putFloat(camX).putFloat(camZ).putFloat(minBuildY).putFloat(distBlocks);
            bb.putInt(lodLevels).putInt(transitionThreshold).putInt(textureMode).putInt(geometryMode);

            Vulkan.vkCmdPushConstants(commandBuffer, pipeLayout, 0x00000020, 0, 64, pushBuf);
            int groups = (gridSide + 7) / 8;
            Vulkan.vkCmdDispatch(commandBuffer, groups, groups, 1);

            MemorySegment barrier = VkMemoryBarrier.allocate(arena);
            barrier.fill((byte) 0);
            VkMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
            VkMemoryBarrier.srcAccessMask(barrier, 0x00000040 /* SHADER_WRITE */);
            VkMemoryBarrier.dstAccessMask(barrier, 0x00004000 /* HOST_READ */);
            Vulkan.vkCmdPipelineBarrier(commandBuffer, 0x00000800 /* COMPUTE */, 0x00004000 /* HOST */,
                    0, 1, barrier, 0, MemorySegment.NULL, 0, MemorySegment.NULL);

            Vulkan.vkEndCommandBuffer(commandBuffer);

            MemorySegment submit = VkSubmitInfo.allocate(arena);
            submit.fill((byte) 0);
            VkSubmitInfo.sType(submit, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
            VkSubmitInfo.commandBufferCount(submit, 1);
            VkSubmitInfo.pCommandBuffers(submit, arena.allocateFrom(ValueLayout.JAVA_LONG, commandBuffer.address()));

            if (Vulkan.vkQueueSubmit(computeQueue, 1, submit, fence) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            return Vulkan.vkWaitForFences(device, 1,
                    arena.allocateFrom(ValueLayout.JAVA_LONG, fence.address()), 1, 2_000_000_000L) == Vulkan.VK_SUCCESS();
        } catch (Throwable t) {
            return false;
        }
    }

    private int findComputeQueueFamily(MemorySegment phys, Arena arena) {
        MemorySegment pQCount = arena.allocate(Vulkan.C_INT);
        Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(phys, pQCount, MemorySegment.NULL);
        int qCount = pQCount.get(ValueLayout.JAVA_INT, 0);
        if (qCount <= 0) return -1;
        MemorySegment qProps = VkQueueFamilyProperties.allocateArray(qCount, arena);
        Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(phys, pQCount, qProps);
        int fallback = -1;
        for (int q = 0; q < qCount; q++) {
            int flags = VkQueueFamilyProperties.queueFlags(VkQueueFamilyProperties.asSlice(qProps, q));
            if ((flags & VK_QUEUE_COMPUTE_BIT) != 0) {
                if ((flags & 1 /* GRAPHICS */) != 0) {
                    return q; // Prefer unified GRAPHICS|COMPUTE queue on secondary iGPU (prevents implicit Optimus/layer VUID-00384!)
                }
                if (fallback < 0) fallback = q;
            }
        }
        return fallback;
    }

    private MemorySegment[] createHostCoherentStorageBuffer(long sizeBytes, Arena arena) {
        MemorySegment bi = VkBufferCreateInfo.allocate(arena);
        bi.fill((byte) 0);
        VkBufferCreateInfo.sType(bi, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
        VkBufferCreateInfo.size(bi, sizeBytes);
        VkBufferCreateInfo.usage(bi, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        VkBufferCreateInfo.sharingMode(bi, 0 /* EXCLUSIVE */);
        MemorySegment pBuf = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreateBuffer(device, bi, MemorySegment.NULL, pBuf) != Vulkan.VK_SUCCESS()) {
            return null;
        }
        MemorySegment buf = MemorySegment.ofAddress(pBuf.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment req = VkMemoryRequirements.allocate(arena);
        Vulkan.vkGetBufferMemoryRequirements(device, buf, req);
        long allocSize = VkMemoryRequirements.size(req);
        int typeBits = VkMemoryRequirements.memoryTypeBits(req);

        MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
        Vulkan.vkGetPhysicalDeviceMemoryProperties(physDevice, memProps);
        int memTypeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
        int chosenType = -1;
        int wantFlags = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
        for (int i = 0; i < memTypeCount; i++) {
            if ((typeBits & (1 << i)) != 0) {
                MemorySegment mt = VkMemoryType.asSlice(VkPhysicalDeviceMemoryProperties.memoryTypes(memProps), i);
                if ((VkMemoryType.propertyFlags(mt) & wantFlags) == wantFlags) {
                    chosenType = i;
                    break;
                }
            }
        }
        if (chosenType < 0) {
            Vulkan.vkDestroyBuffer(device, buf, MemorySegment.NULL);
            return null;
        }

        MemorySegment ai = VkMemoryAllocateInfo.allocate(arena);
        ai.fill((byte) 0);
        VkMemoryAllocateInfo.sType(ai, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
        VkMemoryAllocateInfo.allocationSize(ai, allocSize);
        VkMemoryAllocateInfo.memoryTypeIndex(ai, chosenType);
        MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkAllocateMemory(device, ai, MemorySegment.NULL, pMem) != Vulkan.VK_SUCCESS()) {
            Vulkan.vkDestroyBuffer(device, buf, MemorySegment.NULL);
            return null;
        }
        MemorySegment mem = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
        if (Vulkan.vkBindBufferMemory(device, buf, mem, 0L) != Vulkan.VK_SUCCESS()) {
            Vulkan.vkFreeMemory(device, mem, MemorySegment.NULL);
            Vulkan.vkDestroyBuffer(device, buf, MemorySegment.NULL);
            return null;
        }
        MemorySegment pMap = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkMapMemory(device, mem, 0L, allocSize, 0, pMap) != Vulkan.VK_SUCCESS()) {
            Vulkan.vkFreeMemory(device, mem, MemorySegment.NULL);
            Vulkan.vkDestroyBuffer(device, buf, MemorySegment.NULL);
            return null;
        }
        MemorySegment mapped = MemorySegment.ofAddress(pMap.get(ValueLayout.JAVA_LONG, 0)).reinterpret(allocSize);
        return new MemorySegment[]{buf, mem, mapped};
    }

    private boolean initLodSvoPipeline(Arena arena) {
        MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(3, arena);
        for (int b = 0; b < 3; b++) {
            MemorySegment sl = VkDescriptorSetLayoutBinding.asSlice(bindings, b);
            sl.fill((byte) 0);
            VkDescriptorSetLayoutBinding.binding(sl, b);
            VkDescriptorSetLayoutBinding.descriptorType(sl, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkDescriptorSetLayoutBinding.descriptorCount(sl, 1);
            VkDescriptorSetLayoutBinding.stageFlags(sl, 0x00000020 /* COMPUTE */);
        }
        MemorySegment dslInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
        dslInfo.fill((byte) 0);
        VkDescriptorSetLayoutCreateInfo.sType(dslInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
        VkDescriptorSetLayoutCreateInfo.bindingCount(dslInfo, 3);
        VkDescriptorSetLayoutCreateInfo.pBindings(dslInfo, bindings);
        MemorySegment pDsl = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreateDescriptorSetLayout(device, dslInfo, MemorySegment.NULL, pDsl) != Vulkan.VK_SUCCESS()) {
            return false;
        }
        this.descSetLayout = MemorySegment.ofAddress(pDsl.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment pcRange = VkPushConstantRange.allocate(arena);
        pcRange.fill((byte) 0);
        VkPushConstantRange.stageFlags(pcRange, 0x00000020);
        VkPushConstantRange.offset(pcRange, 0);
        VkPushConstantRange.size(pcRange, 64);

        MemorySegment plInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        plInfo.fill((byte) 0);
        VkPipelineLayoutCreateInfo.sType(plInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.setLayoutCount(plInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(plInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, descSetLayout.address()));
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(plInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(plInfo, pcRange);
        MemorySegment pPl = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreatePipelineLayout(device, plInfo, MemorySegment.NULL, pPl) != Vulkan.VK_SUCCESS()) {
            return false;
        }
        this.pipeLayout = MemorySegment.ofAddress(pPl.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment poolSize = VkDescriptorPoolSize.allocate(arena);
        poolSize.fill((byte) 0);
        VkDescriptorPoolSize.type(poolSize, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
        VkDescriptorPoolSize.descriptorCount(poolSize, 3);

        MemorySegment dpInfo = VkDescriptorPoolCreateInfo.allocate(arena);
        dpInfo.fill((byte) 0);
        VkDescriptorPoolCreateInfo.sType(dpInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
        VkDescriptorPoolCreateInfo.maxSets(dpInfo, 1);
        VkDescriptorPoolCreateInfo.poolSizeCount(dpInfo, 1);
        VkDescriptorPoolCreateInfo.pPoolSizes(dpInfo, poolSize);
        MemorySegment pDp = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreateDescriptorPool(device, dpInfo, MemorySegment.NULL, pDp) != Vulkan.VK_SUCCESS()) {
            return false;
        }
        this.descPool = MemorySegment.ofAddress(pDp.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment dsAlloc = VkDescriptorSetAllocateInfo.allocate(arena);
        dsAlloc.fill((byte) 0);
        VkDescriptorSetAllocateInfo.sType(dsAlloc, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
        VkDescriptorSetAllocateInfo.descriptorPool(dsAlloc, descPool);
        VkDescriptorSetAllocateInfo.descriptorSetCount(dsAlloc, 1);
        VkDescriptorSetAllocateInfo.pSetLayouts(dsAlloc, arena.allocateFrom(ValueLayout.JAVA_LONG, descSetLayout.address()));
        MemorySegment pDs = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkAllocateDescriptorSets(device, dsAlloc, pDs) != Vulkan.VK_SUCCESS()) {
            return false;
        }
        this.descSet = MemorySegment.ofAddress(pDs.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment bufInfos = VkDescriptorBufferInfo.allocateArray(3, arena);
        MemorySegment bi0 = VkDescriptorBufferInfo.asSlice(bufInfos, 0);
        VkDescriptorBufferInfo.buffer(bi0, outCellsBuf);
        VkDescriptorBufferInfo.offset(bi0, 0L);
        VkDescriptorBufferInfo.range(bi0, outCellsBytes);
        MemorySegment bi1 = VkDescriptorBufferInfo.asSlice(bufInfos, 1);
        VkDescriptorBufferInfo.buffer(bi1, maskBuf);
        VkDescriptorBufferInfo.offset(bi1, 0L);
        VkDescriptorBufferInfo.range(bi1, maskBytes);
        MemorySegment bi2 = VkDescriptorBufferInfo.asSlice(bufInfos, 2);
        VkDescriptorBufferInfo.buffer(bi2, realSamplesBuf);
        VkDescriptorBufferInfo.offset(bi2, 0L);
        VkDescriptorBufferInfo.range(bi2, realSamplesBytes);

        MemorySegment writes = VkWriteDescriptorSet.allocateArray(3, arena);
        for (int wi = 0; wi < 3; wi++) {
            MemorySegment w = VkWriteDescriptorSet.asSlice(writes, wi);
            w.fill((byte) 0);
            VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
            VkWriteDescriptorSet.dstSet(w, descSet);
            VkWriteDescriptorSet.dstBinding(w, wi);
            VkWriteDescriptorSet.descriptorCount(w, 1);
            VkWriteDescriptorSet.descriptorType(w, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkWriteDescriptorSet.pBufferInfo(w, VkDescriptorBufferInfo.asSlice(bufInfos, wi));
        }
        Vulkan.vkUpdateDescriptorSets(device, 3, writes, 0, MemorySegment.NULL);

        boolean preferJit = JZVideoConfig.getInstance().shaderCompileType != 0;
        byte[] spv = ShadercCompiler.loadOrCompileSpv("/shaders/vulkan/compiled/lod_svo_gen.spv", preferJit);
        MemorySegment spvSeg = arena.allocate(spv.length);
        MemorySegment.copy(spv, 0, spvSeg, ValueLayout.JAVA_BYTE, 0, spv.length);

        MemorySegment modInfo = VkShaderModuleCreateInfo.allocate(arena);
        modInfo.fill((byte) 0);
        VkShaderModuleCreateInfo.sType(modInfo, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
        VkShaderModuleCreateInfo.codeSize(modInfo, spv.length);
        VkShaderModuleCreateInfo.pCode(modInfo, spvSeg);
        MemorySegment pMod = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreateShaderModule(device, modInfo, MemorySegment.NULL, pMod) != Vulkan.VK_SUCCESS()) {
            return false;
        }
        MemorySegment compMod = MemorySegment.ofAddress(pMod.get(ValueLayout.JAVA_LONG, 0));
        try {
            MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
            stage.fill((byte) 0);
            VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
            VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
            VkPipelineShaderStageCreateInfo.module(stage, compMod);
            VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));

            MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
            compInfo.fill((byte) 0);
            VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
            VkComputePipelineCreateInfo.stage(compInfo, stage);
            VkComputePipelineCreateInfo.layout(compInfo, pipeLayout);
            VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

            MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateComputePipelines(device, MemorySegment.NULL, 1, compInfo, MemorySegment.NULL, pPipe) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.computePipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
            return true;
        } finally {
            Vulkan.vkDestroyShaderModule(device, compMod, MemorySegment.NULL);
        }
    }

    @Override
    public synchronized void close() {
        available = false;
        if (!device.equals(MemorySegment.NULL)) {
            try {
                Vulkan.vkDeviceWaitIdle(device);
            } catch (Throwable ignored) {
            }
            if (!computePipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, computePipeline, MemorySegment.NULL);
                computePipeline = MemorySegment.NULL;
            }
            if (!descPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorPool(device, descPool, MemorySegment.NULL);
                descPool = MemorySegment.NULL;
            }
            if (!pipeLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, pipeLayout, MemorySegment.NULL);
                pipeLayout = MemorySegment.NULL;
            }
            if (!descSetLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorSetLayout(device, descSetLayout, MemorySegment.NULL);
                descSetLayout = MemorySegment.NULL;
            }
            if (!outCellsBuf.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyBuffer(device, outCellsBuf, MemorySegment.NULL);
                outCellsBuf = MemorySegment.NULL;
            }
            if (!outCellsMem.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, outCellsMem);
                Vulkan.vkFreeMemory(device, outCellsMem, MemorySegment.NULL);
                outCellsMem = MemorySegment.NULL;
            }
            if (!maskBuf.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyBuffer(device, maskBuf, MemorySegment.NULL);
                maskBuf = MemorySegment.NULL;
            }
            if (!maskMem.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, maskMem);
                Vulkan.vkFreeMemory(device, maskMem, MemorySegment.NULL);
                maskMem = MemorySegment.NULL;
            }
            if (!realSamplesBuf.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyBuffer(device, realSamplesBuf, MemorySegment.NULL);
                realSamplesBuf = MemorySegment.NULL;
            }
            if (!realSamplesMem.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, realSamplesMem);
                Vulkan.vkFreeMemory(device, realSamplesMem, MemorySegment.NULL);
                realSamplesMem = MemorySegment.NULL;
            }
            if (!fence.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyFence(device, fence, MemorySegment.NULL);
                fence = MemorySegment.NULL;
            }
            if (!commandPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyCommandPool(device, commandPool, MemorySegment.NULL);
                commandPool = MemorySegment.NULL;
            }
            Vulkan.vkDestroyDevice(device, MemorySegment.NULL);
            device = MemorySegment.NULL;
        }
        if (!ownedInstance.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyInstance(ownedInstance, MemorySegment.NULL);
            ownedInstance = MemorySegment.NULL;
        }
    }
}
