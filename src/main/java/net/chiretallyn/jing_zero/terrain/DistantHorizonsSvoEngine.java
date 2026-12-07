package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.ShadercCompiler;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.chiretallyn.vulkan.*;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * <h1>DistantHorizonsSvoEngine</h1>
 * Built-in Seed-Based Distant Horizons SVO/LOD terrain generator.
 * Evaluates far-horizon elevation, biome material strata, and cliff skirts outside the
 * loaded chunk radius via Vulkan Compute ({@code lod_svo_gen.comp}) when {@code dhLodDevice == 1 (Shader)},
 * or deterministic Java fallback when {@code dhLodDevice == 0 (Embree)}, building macro LOD BLASes
 * registered directly into {@link VulkanTLAS}.
 */
public final class DistantHorizonsSvoEngine {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-DistantHorizons");
    private static final DistantHorizonsSvoEngine INSTANCE = new DistantHorizonsSvoEngine();

    private static final int GRID_SIDE = 48;
    private static final int CELL_SIZE_BLOCKS = 32; // 48 * 32 = 1536m span centered on camera
    private static final int SNAP_BLOCKS = 64;
    private static final long LOD_STATIC_KEY_OPAQUE = 0x4000000000000001L;
    private static final long LOD_STATIC_KEY_WATER = 0x4000000000000002L;

    private volatile boolean enabled = true;
    private volatile int lodDevice = 1; // 0=Embree, 1=Shader
    private volatile int radiusChunks = 32;

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment setLayout = MemorySegment.NULL;
    private MemorySegment descPool = MemorySegment.NULL;
    private MemorySegment descSet = MemorySegment.NULL;
    private MemorySegment pipeLayout = MemorySegment.NULL;
    private MemorySegment computePipeline = MemorySegment.NULL;
    private VulkanVramCleaner.VulkanBufferCarrier cellsBuffer = null;
    private MemorySegment mappedCells = MemorySegment.NULL;
    private boolean gpuInitAttempted = false;

    private int lastOriginX = Integer.MIN_VALUE;
    private int lastOriginZ = Integer.MIN_VALUE;
    private long lastSeed = Long.MIN_VALUE;
    private int lastDimFlags = -1;
    private int lastLoadedInnerBlocks = -1;
    private int lastDeviceMode = -1;
    private int lastRadiusChunks = -1;

    private VulkanBLAS opaqueLodBlas = null;
    private VulkanBLAS waterLodBlas = null;
    private float builtOriginX = 0f;
    private float builtOriginZ = 0f;

    private DistantHorizonsSvoEngine() {
    }

    public static DistantHorizonsSvoEngine getInstance() {
        return INSTANCE;
    }

    private static void generateCpuSeedFallback(
            int originX, int originZ, int cellSizeBlocks, long seed, int seaLevel, int dimFlags, int minBuildY, int[] outCells) {
        for (int gz = 0; gz < GRID_SIDE; gz++) {
            for (int gx = 0; gx < GRID_SIDE; gx++) {
                float wx = originX + (gx + 0.5f) * cellSizeBlocks;
                float wz = originZ + (gz + 0.5f) * cellSizeBlocks;
                double n = Math.sin(wx * 0.008 + seed * 1e-6) * Math.cos(wz * 0.008 - seed * 1e-6);
                float h;
                int matTag;
                int rgba;
                int svoMask;
                if (dimFlags == 2) {
                    double r = Math.hypot(wx, wz);
                    double island = 0.5 + 0.5 * n;
                    if (r < 96.0 || island > 0.56) {
                        h = (float) (48.0 + (island - 0.45) * 32.0);
                        matTag = 6;
                        rgba = 0xFFB8E0DB;
                        svoMask = 0x0E;
                    } else {
                        h = -32.0f;
                        matTag = 6;
                        rgba = 0xFFB8E0DB;
                        svoMask = 0x00;
                    }
                } else if (dimFlags == 1) {
                    h = (float) (48.0 + n * 20.0);
                    matTag = 5;
                    rgba = 0xFF33388C;
                    svoMask = 0x0F;
                } else {
                    h = (float) Math.max(seaLevel, seaLevel + 8.0 + n * 24.0);
                    matTag = (h <= seaLevel) ? 0 : 1;
                    rgba = (h <= seaLevel) ? 0xD8C7753D : 0xFF56AD70;
                    svoMask = 0x07;
                }
                int idx = (gz * GRID_SIDE + gx) * 4;
                outCells[idx] = Float.floatToRawIntBits(h);
                outCells[idx + 1] = rgba;
                outCells[idx + 2] = (matTag & 0xFFFF) | ((Math.max(minBuildY, (int) h - 12) & 0xFFFF) << 16);
                outCells[idx + 3] = svoMask;
            }
        }
    }

    private static VulkanBLAS uploadLodBlas(
            MemorySegment dev,
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int[] idx,
            int vCount, int iCount) {
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment mPos = arena.allocate((long) vCount * 12L, 4L);
            MemorySegment mNorm = arena.allocate((long) vCount * 12L, 4L);
            MemorySegment mUv = arena.allocate((long) vCount * 8L, 4L);
            MemorySegment mRgba = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mLight = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mSlice = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mPhys = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mFlags = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mIdx = arena.allocate((long) iCount * 4L, 4L);

            MemorySegment.copy(pos, 0, mPos, ValueLayout.JAVA_FLOAT, 0, vCount * 3);
            MemorySegment.copy(norm, 0, mNorm, ValueLayout.JAVA_FLOAT, 0, vCount * 3);
            MemorySegment.copy(uv, 0, mUv, ValueLayout.JAVA_FLOAT, 0, vCount * 2);
            MemorySegment.copy(rgba, 0, mRgba, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(light, 0, mLight, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(slice, 0, mSlice, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(phys, 0, mPhys, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(flags, 0, mFlags, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(idx, 0, mIdx, ValueLayout.JAVA_INT, 0, iCount);

            VulkanBLAS blas = new VulkanBLAS(dev);
            blas.buildFromMacroColumnMesh(mPos, mNorm, mUv, mRgba, mLight, mSlice, mPhys, mFlags, vCount, mIdx, iCount / 3);
            return blas;
        }
    }

    private static int appendQuad(
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int[] idx,
            int vBase, int iOff,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float nx, float ny, float nz,
            int col, int lgt, int slc, int phy, int flg) {
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase, x0, y0, z0, u0, v0, nx, ny, nz, col, lgt, slc, phy, flg);
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase + 1, x1, y1, z1, u1, v1, nx, ny, nz, col, lgt, slc, phy, flg);
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase + 2, x2, y2, z2, u2, v2, nx, ny, nz, col, lgt, slc, phy, flg);
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase + 3, x3, y3, z3, u3, v3, nx, ny, nz, col, lgt, slc, phy, flg);
        idx[iOff] = vBase;
        idx[iOff + 1] = vBase + 3;
        idx[iOff + 2] = vBase + 2;
        idx[iOff + 3] = vBase;
        idx[iOff + 4] = vBase + 2;
        idx[iOff + 5] = vBase + 1;
        return iOff + 6;
    }

    private static void setV(
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int vi,
            float x, float y, float z, float u, float v,
            float nx, float ny, float nz,
            int col, int lgt, int slc, int phy, int flg) {
        int p3 = vi * 3;
        pos[p3] = x;
        pos[p3 + 1] = y;
        pos[p3 + 2] = z;
        norm[p3] = nx;
        norm[p3 + 1] = ny;
        norm[p3 + 2] = nz;
        int u2 = vi * 2;
        uv[u2] = u;
        uv[u2 + 1] = v;
        rgba[vi] = col;
        light[vi] = lgt;
        slice[vi] = slc;
        phys[vi] = phy;
        flags[vi] = flg;
    }

    private static int resolveDimFlags(Level level) {
        String key = level.dimension().location().getPath();
        if ("the_nether".equals(key)) return 1;
        if ("the_end".equals(key)) return 2;
        return 0;
    }

    private static long resolveWorldSeed(Level level, int dimFlags) {
        if (level instanceof net.minecraft.server.level.ServerLevel sl) {
            return sl.getSeed();
        }
        try {
            var server = net.minecraft.client.Minecraft.getInstance().getSingleplayerServer();
            if (server != null) {
                return server.overworld().getSeed();
            }
        } catch (Throwable ignored) {
        }
        return ((long) level.dimension().location().toString().hashCode() * 0x517CC1B727220A95L)
                ^ ((long) dimFlags * 0x9E3779B97F4A7C15L);
    }

    public synchronized void configure(boolean enabled, int lodDevice, int radiusChunks) {
        this.enabled = enabled;
        this.lodDevice = (lodDevice == 0) ? 0 : 1;
        this.radiusChunks = Math.max(8, Math.min(96, radiusChunks));
        if (!enabled) {
            releaseLodBlases();
            lastOriginX = Integer.MIN_VALUE;
        }
    }

    public synchronized void updateAndRegister(
            Level level,
            double camX,
            double camZ,
            int loadedRadiusBlocks,
            VulkanTLAS tlas,
            int blocksAtlasId,
            long frameSyncId) {
        if (!enabled || level == null || tlas == null) {
            return;
        }
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return;
        }

        int innerCutBlocks = Math.max(96, loadedRadiusBlocks - 16);
        int outerCutBlocks = innerCutBlocks + radiusChunks * 16;
        int cellSizeBlocks = Math.max(CELL_SIZE_BLOCKS, ((outerCutBlocks * 2 + GRID_SIDE - 1) / GRID_SIDE + 15) & ~15);
        int halfSpan = (GRID_SIDE * cellSizeBlocks) / 2;
        int snapX = ((int) Math.floor(camX / SNAP_BLOCKS)) * SNAP_BLOCKS - halfSpan;
        int snapZ = ((int) Math.floor(camZ / SNAP_BLOCKS)) * SNAP_BLOCKS - halfSpan;
        int dimFlags = resolveDimFlags(level);
        long seed = resolveWorldSeed(level, dimFlags);

        boolean needsRebuild = (snapX != lastOriginX || snapZ != lastOriginZ
                || seed != lastSeed || dimFlags != lastDimFlags
                || Math.abs(innerCutBlocks - lastLoadedInnerBlocks) >= 32
                || lodDevice != lastDeviceMode || radiusChunks != lastRadiusChunks);

        if (needsRebuild) {
            rebuildLodRing(ctx, level, snapX, snapZ, cellSizeBlocks, seed, dimFlags, innerCutBlocks, outerCutBlocks, camX, camZ);
            lastOriginX = snapX;
            lastOriginZ = snapZ;
            lastSeed = seed;
            lastDimFlags = dimFlags;
            lastLoadedInnerBlocks = innerCutBlocks;
            lastDeviceMode = lodDevice;
            lastRadiusChunks = radiusChunks;
        }

        if (opaqueLodBlas != null && opaqueLodBlas.isBuilt()
                && !opaqueLodBlas.getHandle().equals(MemorySegment.NULL)) {
            tlas.touchStaticChunkInstance(
                    LOD_STATIC_KEY_OPAQUE, opaqueLodBlas,
                    builtOriginX, 0f, builtOriginZ,
                    0, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE, 0, frameSyncId);
        }
        if (waterLodBlas != null && waterLodBlas.isBuilt()
                && !waterLodBlas.getHandle().equals(MemorySegment.NULL)) {
            tlas.touchStaticChunkInstance(
                    LOD_STATIC_KEY_WATER, waterLodBlas,
                    builtOriginX, 0f, builtOriginZ,
                    2, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                    VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT, frameSyncId);
        }
    }

    private void rebuildLodRing(
            VulkanContext ctx, Level level,
            int originX, int originZ, int cellSizeBlocks, long seed, int dimFlags,
            int innerCutBlocks, int outerCutBlocks, double camX, double camZ) {
        int cellCount = GRID_SIDE * GRID_SIDE;
        int[] rawCells = new int[cellCount * 4];

        if (lodDevice == 1 && ensureGpuPipeline(ctx)) {
            dispatchComputeLod(ctx, originX, originZ, cellSizeBlocks, seed, level.getSeaLevel(), dimFlags, level.getMinBuildHeight(), rawCells);
        } else {
            generateCpuSeedFallback(originX, originZ, cellSizeBlocks, seed, level.getSeaLevel(), dimFlags, level.getMinBuildHeight(), rawCells);
        }

        buildMeshFromLodGrid(ctx, originX, originZ, cellSizeBlocks, innerCutBlocks,
                outerCutBlocks, camX, camZ, rawCells);
    }

    private boolean ensureGpuPipeline(VulkanContext ctx) {
        if (!computePipeline.equals(MemorySegment.NULL)) {
            return true;
        }
        if (gpuInitAttempted) {
            return false;
        }
        gpuInitAttempted = true;
        this.device = ctx.getDevice();
        if (device == null || device.equals(MemorySegment.NULL)) {
            return false;
        }
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        try (Arena arena = TbbArena.ofConfined()) {
            long bufBytes = (long) GRID_SIDE * GRID_SIDE * 16L;
            this.cellsBuffer = ctx.allocateBuffer(bufBytes, 0x20 /* STORAGE_BUFFER */, 2 | 4 /* HOST_VISIBLE | COHERENT */);
            MemorySegment pMap = arena.allocate(Vulkan.C_POINTER);
            VulkanFastCmd.mapMemory(device.address(), cellsBuffer.memory().address(), 0L, bufBytes, 0, pMap.address());
            this.mappedCells = MemorySegment.ofAddress(pMap.get(ValueLayout.JAVA_LONG, 0)).reinterpret(bufBytes);

            MemorySegment b0 = VkDescriptorSetLayoutBinding.allocate(arena);
            VkDescriptorSetLayoutBinding.binding(b0, 0);
            VkDescriptorSetLayoutBinding.descriptorType(b0, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkDescriptorSetLayoutBinding.descriptorCount(b0, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b0, 0x00000020 /* COMPUTE */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b0, MemorySegment.NULL);

            MemorySegment setInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
            VkDescriptorSetLayoutCreateInfo.sType(setInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
            VkDescriptorSetLayoutCreateInfo.pNext(setInfo, MemorySegment.NULL);
            VkDescriptorSetLayoutCreateInfo.flags(setInfo, 0);
            VkDescriptorSetLayoutCreateInfo.bindingCount(setInfo, 1);
            VkDescriptorSetLayoutCreateInfo.pBindings(setInfo, b0);

            MemorySegment pSetL = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorSetLayout(device, setInfo, vkAlloc, pSetL) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.setLayout = MemorySegment.ofAddress(pSetL.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pLayoutArr = arena.allocateFrom(ValueLayout.JAVA_LONG, setLayout.address());
            MemorySegment pushRange = VkPushConstantRange.allocate(arena);
            VkPushConstantRange.stageFlags(pushRange, 0x00000020);
            VkPushConstantRange.offset(pushRange, 0);
            VkPushConstantRange.size(pushRange, 48);

            MemorySegment plInfo = VkPipelineLayoutCreateInfo.allocate(arena);
            VkPipelineLayoutCreateInfo.sType(plInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
            VkPipelineLayoutCreateInfo.pNext(plInfo, MemorySegment.NULL);
            VkPipelineLayoutCreateInfo.flags(plInfo, 0);
            VkPipelineLayoutCreateInfo.setLayoutCount(plInfo, 1);
            VkPipelineLayoutCreateInfo.pSetLayouts(plInfo, pLayoutArr);
            VkPipelineLayoutCreateInfo.pushConstantRangeCount(plInfo, 1);
            VkPipelineLayoutCreateInfo.pPushConstantRanges(plInfo, pushRange);

            MemorySegment pPipeL = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreatePipelineLayout(device, plInfo, vkAlloc, pPipeL) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.pipeLayout = MemorySegment.ofAddress(pPipeL.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment poolSize = VkDescriptorPoolSize.allocate(arena);
            VkDescriptorPoolSize.type(poolSize, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkDescriptorPoolSize.descriptorCount(poolSize, 1);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkDescriptorPoolCreateInfo.flags(poolInfo, 0);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, 1);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 1);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSize);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.descPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
            VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
            VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, descPool);
            VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, 1);
            VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pLayoutArr);

            MemorySegment pSet = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSet) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.descSet = MemorySegment.ofAddress(pSet.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment bufInfo = VkDescriptorBufferInfo.allocate(arena);
            VkDescriptorBufferInfo.buffer(bufInfo, cellsBuffer.buffer());
            VkDescriptorBufferInfo.offset(bufInfo, 0L);
            VkDescriptorBufferInfo.range(bufInfo, bufBytes);

            MemorySegment write = VkWriteDescriptorSet.allocate(arena);
            VkWriteDescriptorSet.sType(write, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
            VkWriteDescriptorSet.pNext(write, MemorySegment.NULL);
            VkWriteDescriptorSet.dstSet(write, descSet);
            VkWriteDescriptorSet.dstBinding(write, 0);
            VkWriteDescriptorSet.dstArrayElement(write, 0);
            VkWriteDescriptorSet.descriptorCount(write, 1);
            VkWriteDescriptorSet.descriptorType(write, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkWriteDescriptorSet.pImageInfo(write, MemorySegment.NULL);
            VkWriteDescriptorSet.pBufferInfo(write, bufInfo);
            VkWriteDescriptorSet.pTexelBufferView(write, MemorySegment.NULL);
            Vulkan.vkUpdateDescriptorSets(device, 1, write, 0, MemorySegment.NULL);

            boolean preferJit = JZVideoConfig.getInstance().shaderCompileType != 0;
            byte[] spv = ShadercCompiler.loadOrCompileSpv("/shaders/vulkan/compiled/lod_svo_gen.spv", preferJit);
            MemorySegment spvSeg = arena.allocate(spv.length);
            MemorySegment.copy(spv, 0, spvSeg, ValueLayout.JAVA_BYTE, 0, spv.length);

            MemorySegment modInfo = VkShaderModuleCreateInfo.allocate(arena);
            VkShaderModuleCreateInfo.sType(modInfo, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
            VkShaderModuleCreateInfo.pNext(modInfo, MemorySegment.NULL);
            VkShaderModuleCreateInfo.flags(modInfo, 0);
            VkShaderModuleCreateInfo.codeSize(modInfo, spv.length);
            VkShaderModuleCreateInfo.pCode(modInfo, spvSeg);

            MemorySegment pMod = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateShaderModule(device, modInfo, vkAlloc, pMod) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            MemorySegment compMod = MemorySegment.ofAddress(pMod.get(ValueLayout.JAVA_LONG, 0));

            try {
                MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
                VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
                VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
                VkPipelineShaderStageCreateInfo.flags(stage, 0);
                VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
                VkPipelineShaderStageCreateInfo.module(stage, compMod);
                VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
                VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

                MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
                VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
                VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
                VkComputePipelineCreateInfo.flags(compInfo, 0);
                VkComputePipelineCreateInfo.stage(compInfo, stage);
                VkComputePipelineCreateInfo.layout(compInfo, pipeLayout);
                VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
                VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

                MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
                MemorySegment cache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
                if (Vulkan.vkCreateComputePipelines(device, cache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
                    this.computePipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
                    LOGGER.info("[DistantHorizonsSvoEngine] Pure GPU Shader SVO/LOD pipeline initialized ({}x{} grid, {}m cells).",
                            GRID_SIDE, GRID_SIDE, CELL_SIZE_BLOCKS);
                    return true;
                }
            } finally {
                Vulkan.vkDestroyShaderModule(device, compMod, vkAlloc);
            }
        } catch (Throwable t) {
            LOGGER.warn("[DistantHorizonsSvoEngine] GPU compute init unavailable ({}); using seed fallback.", t.getMessage());
        }
        return false;
    }

    private void dispatchComputeLod(
            VulkanContext ctx, int originX, int originZ, int cellSizeBlocks, long seed,
            int seaLevel, int dimFlags, int minBuildY, int[] outCells) {
        ctx.submitOneShotCommand((cmd, arena) -> {
            Vulkan.vkCmdBindPipeline(cmd, 1 /* COMPUTE */, computePipeline);
            MemorySegment pSet = arena.allocateFrom(ValueLayout.JAVA_LONG, descSet.address());
            Vulkan.vkCmdBindDescriptorSets(cmd, 1, pipeLayout, 0, 1, pSet, 0, MemorySegment.NULL);

            MemorySegment pushBuf = arena.allocate(48, 4);
            ByteBuffer bb = pushBuf.asByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
            bb.putInt(originX).putInt(originZ).putInt(cellSizeBlocks).putInt(GRID_SIDE);
            bb.putInt((int) seed).putInt((int) (seed >>> 32)).putInt(seaLevel).putInt(dimFlags);
            bb.putFloat((float) minBuildY).putFloat(1.0f).putFloat(0f).putFloat(0f);

            Vulkan.vkCmdPushConstants(cmd, pipeLayout, 0x00000020, 0, 48, pushBuf);
            int groups = (GRID_SIDE + 7) / 8;
            Vulkan.vkCmdDispatch(cmd, groups, groups, 1);

            MemorySegment barrier = VkMemoryBarrier.allocate(arena);
            VkMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
            VkMemoryBarrier.pNext(barrier, MemorySegment.NULL);
            VkMemoryBarrier.srcAccessMask(barrier, 0x00000040 /* SHADER_WRITE */);
            VkMemoryBarrier.dstAccessMask(barrier, 0x00004000 /* HOST_READ */);
            Vulkan.vkCmdPipelineBarrier(cmd, 0x00000800 /* COMPUTE_SHADER */, 0x00004000 /* HOST */, 0, 1, barrier, 0, MemorySegment.NULL, 0, MemorySegment.NULL);
        });
        MemorySegment.copy(mappedCells, ValueLayout.JAVA_INT, 0, outCells, 0, outCells.length);
    }

    private void buildMeshFromLodGrid(
            VulkanContext ctx, int originX, int originZ, int cellSizeBlocks,
            int innerCutBlocks, int outerCutBlocks,
            double camX, double camZ, int[] cells) {
        releaseLodBlases();
        this.builtOriginX = (float) originX;
        this.builtOriginZ = (float) originZ;

        VulkanPbrMaterialManager pbr = VulkanPbrMaterialManager.getInstance();
        int[] tagSlices = {
                pbr.resolveBlockStateFaceMaterial(Blocks.WATER.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.GRASS_BLOCK.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.SAND.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.STONE.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.SNOW_BLOCK.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.NETHERRACK.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.END_STONE.defaultBlockState(), Direction.UP).faceSlice()
        };
        int stoneSideSlice = pbr.resolveBlockStateFaceMaterial(Blocks.STONE.defaultBlockState(), Direction.NORTH).faceSlice();
        int waterSlice = tagSlices[0];
        int pbrBase = VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY;

        int maxCells = GRID_SIDE * GRID_SIDE;
        int maxQuads = maxCells * 5;
        float[] opPos = new float[maxQuads * 12];
        float[] opNorm = new float[maxQuads * 12];
        float[] opUv = new float[maxQuads * 8];
        int[] opRgba = new int[maxQuads * 4];
        int[] opLight = new int[maxQuads * 4];
        int[] opSlice = new int[maxQuads * 4];
        int[] opPhys = new int[maxQuads * 4];
        int[] opFlags = new int[maxQuads * 4];
        int[] opIdx = new int[maxQuads * 6];
        int opV = 0, opI = 0;

        float[] wPos = new float[maxCells * 12];
        float[] wNorm = new float[maxCells * 12];
        float[] wUv = new float[maxCells * 8];
        int[] wRgba = new int[maxCells * 4];
        int[] wLight = new int[maxCells * 4];
        int[] wSlice = new int[maxCells * 4];
        int[] wPhys = new int[maxCells * 4];
        int[] wFlags = new int[maxCells * 4];
        int[] wIdx = new int[maxCells * 6];
        int wV = 0, wI = 0;

        final int fullDayLight = (240 << 16);
        final float tileRepeat = (float) cellSizeBlocks * 0.25f;

        for (int gz = 0; gz < GRID_SIDE; gz++) {
            for (int gx = 0; gx < GRID_SIDE; gx++) {
                float cxWorld = originX + (gx + 0.5f) * cellSizeBlocks;
                float czWorld = originZ + (gz + 0.5f) * cellSizeBlocks;
                double distCheb = Math.max(Math.abs(cxWorld - camX), Math.abs(czWorld - camZ));
                if (distCheb < innerCutBlocks || distCheb > outerCutBlocks) {
                    continue;
                }

                int cOff = (gz * GRID_SIDE + gx) * 4;
                int svoMask = cells[cOff + 3];
                if (svoMask == 0) continue;
                float topY = Float.intBitsToFloat(cells[cOff]);
                if (topY < -60.0f) continue;

                int rgba = cells[cOff + 1];
                int meta = cells[cOff + 2];
                int matTag = Math.max(0, Math.min(tagSlices.length - 1, meta & 0xFFFF));
                float minNeighY = (short) ((meta >>> 16) & 0xFFFF);

                float x0 = gx * cellSizeBlocks;
                float x1 = x0 + cellSizeBlocks;
                float z0 = gz * cellSizeBlocks;
                float z1 = z0 + cellSizeBlocks;

                if (matTag == 0) {
                    wI = appendQuad(wPos, wNorm, wUv, wRgba, wLight, wSlice, wPhys, wFlags, wIdx, wV, wI,
                            x0, topY, z0, 0f, 0f,
                            x1, topY, z0, tileRepeat, 0f,
                            x1, topY, z1, tileRepeat, tileRepeat,
                            x0, topY, z1, 0f, tileRepeat,
                            0f, 1f, 0f, rgba, fullDayLight, waterSlice, 0,
                            pbrBase | VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT);
                    wV += 4;
                    continue;
                }

                int topSlice = tagSlices[matTag];
                int topFlags = pbrBase | (matTag == 1 ? VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT : 0);
                opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                        x0, topY, z0, 0f, 0f,
                        x1, topY, z0, tileRepeat, 0f,
                        x1, topY, z1, tileRepeat, tileRepeat,
                        x0, topY, z1, 0f, tileRepeat,
                        0f, 1f, 0f, rgba, fullDayLight, topSlice, 0, topFlags);
                opV += 4;

                float botY = Math.min(topY - 2.0f, minNeighY - 2.0f);
                if (topY - botY > 0.5f) {
                    float hSpan = Math.max(1.0f, (topY - botY) * 0.25f);
                    opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                            x0, topY, z1, 0f, 0f, x1, topY, z1, tileRepeat, 0f, x1, botY, z1, tileRepeat, hSpan, x0, botY, z1, 0f, hSpan,
                            0f, 0f, 1f, 0xFFFFFFFF, fullDayLight, stoneSideSlice, 0, pbrBase);
                    opV += 4;
                    opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                            x1, topY, z0, 0f, 0f, x0, topY, z0, tileRepeat, 0f, x0, botY, z0, tileRepeat, hSpan, x1, botY, z0, 0f, hSpan,
                            0f, 0f, -1f, 0xFFFFFFFF, fullDayLight, stoneSideSlice, 0, pbrBase);
                    opV += 4;
                    opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                            x1, topY, z1, 0f, 0f, x1, topY, z0, tileRepeat, 0f, x1, botY, z0, tileRepeat, hSpan, x1, botY, z1, 0f, hSpan,
                            1f, 0f, 0f, 0xFFFFFFFF, fullDayLight, stoneSideSlice, 0, pbrBase);
                    opV += 4;
                    opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                            x0, topY, z0, 0f, 0f, x0, topY, z1, tileRepeat, 0f, x0, botY, z1, tileRepeat, hSpan, x0, botY, z0, 0f, hSpan,
                            -1f, 0f, 0f, 0xFFFFFFFF, fullDayLight, stoneSideSlice, 0, pbrBase);
                    opV += 4;
                }
            }
        }

        if (opV > 0 && opI > 0) {
            opaqueLodBlas = uploadLodBlas(ctx.getDevice(), opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI);
        }
        if (wV > 0 && wI > 0) {
            waterLodBlas = uploadLodBlas(ctx.getDevice(), wPos, wNorm, wUv, wRgba, wLight, wSlice, wPhys, wFlags, wIdx, wV, wI);
        }
    }

    private void releaseLodBlases() {
        if (opaqueLodBlas != null) {
            opaqueLodBlas.destroy();
            opaqueLodBlas = null;
        }
        if (waterLodBlas != null) {
            waterLodBlas.destroy();
            waterLodBlas = null;
        }
    }

    public synchronized void destroy() {
        releaseLodBlases();
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            if (!computePipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, computePipeline, vkAlloc);
                computePipeline = MemorySegment.NULL;
            }
            if (!pipeLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, pipeLayout, vkAlloc);
                pipeLayout = MemorySegment.NULL;
            }
            if (!descPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorPool(device, descPool, vkAlloc);
                descPool = MemorySegment.NULL;
            }
            if (!setLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorSetLayout(device, setLayout, vkAlloc);
                setLayout = MemorySegment.NULL;
            }
            if (cellsBuffer != null) {
                if (!mappedCells.equals(MemorySegment.NULL)) {
                    VulkanFastCmd.unmapMemory(device.address(), cellsBuffer.memory().address());
                    mappedCells = MemorySegment.NULL;
                }
                cellsBuffer.close();
                cellsBuffer = null;
            }
        }
        device = MemorySegment.NULL;
        gpuInitAttempted = false;
        lastOriginX = Integer.MIN_VALUE;
    }
}
