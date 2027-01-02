package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h1>Full-Column Y-Axis Macro Greedy Mesher (16 x fullWorldHeight x 16)</h1>
 * Replaces per-16x16x16 section meshing with whole-column 3-axis greedy meshing across
 * the entire dimension height (e.g. Overworld -64..320 = 384 blocks) and pairs greedy
 * quads directly with KTX2 2D-Array hardware REPEAT tiling {@code UV = (0..W, 0..H)}.
 */
public final class FullColumnGreedyMesher {

    /**
     * Thread-local scratch memory pool eliminating per-column GC pressure and heap churn across
     * background oneTBB/worker meshing threads.
     */
    private static final ThreadLocal<ColumnMesherScratch> SCRATCH_POOL =
            ThreadLocal.withInitial(ColumnMesherScratch::new);
    private static final Direction[] DIRS_Y = {Direction.UP, Direction.DOWN};
    private static final Direction[] DIRS_Z = {Direction.NORTH, Direction.SOUTH};
    private static final Direction[] DIRS_X = {Direction.EAST, Direction.WEST};
    private static final Direction[] DIRS_HORIZ = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private static final float[] FALLBACK_UNIT_UV4 = {0.0f, 0.0f, 1.0f, 1.0f};
    private static final ConcurrentHashMap<Long, float[]> VANILLA_ATLAS_UV_CACHE = new ConcurrentHashMap<>(512);
    private static volatile int cachedAtlasTexId = -1;
    private static volatile float[] cachedWaterUv4 = null;
    private static volatile float[] cachedLavaUv4 = null;

    private static float[] extractRawSpriteUv4(net.minecraft.client.renderer.texture.TextureAtlasSprite sprite) {
        if (sprite == null) return null;
        float u0, v0, u1, v1;
        if (sprite instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc) {
            u0 = acc.jingZero$getRawAtlasU0();
            u1 = acc.jingZero$getRawAtlasU1();
            v0 = acc.jingZero$getRawAtlasV0();
            v1 = acc.jingZero$getRawAtlasV1();
        } else {
            u0 = sprite.getU0();
            u1 = sprite.getU1();
            v0 = sprite.getV0();
            v1 = sprite.getV1();
        }
        if (!Float.isFinite(u0) || !Float.isFinite(u1) || !Float.isFinite(v0) || !Float.isFinite(v1)
                || (u1 - u0) <= 1e-6f || (v1 - v0) <= 1e-6f) {
            return null;
        }
        return new float[]{u0, v0, u1, v1};
    }

    private static final int DEFAULT_WATER_TINT_ABGR = 0xFFE4763F;   // Overworld ocean #3F76E4 (R=0x3F, G=0x76, B=0xE4)

    private static boolean has5ChArraySlice(VulkanPbrMaterialManager.ResolvedBlockFace resolved) {
        return resolved.faceSlice() > 0
                && (resolved.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY) != 0;
    }

    private FullColumnGreedyMesher() {
    }

    /**
     * Packs a local chunk vertex into a compact 8-byte ({@code uvec2}) quantized representation for
     * ultra-low-bandwidth vertex pulling (36B -> 8B, 4.5x memory bandwidth reduction):
     * <ul>
     *   <li>Low 32b ({@code uvec2.x}): X (9b, 1/16 blk), Y (14b, 1/16 blk up to 1024m), Z (9b, 1/16 blk)</li>
     *   <li>High 32b ({@code uvec2.y}): faceDir (3b), faceSlice (16b), blockLight (4b), skyLight (4b), flagsLow (5b)</li>
     * </ul>
     */
    public static long packQuantizedVertex8B(float lx, float ly, float lz, int faceDir3Bit,
                                             int faceSlice, int packedLight, int pbrFlags) {
        int qx = Math.max(0, Math.min(511, Math.round(lx * 16.0f)));
        int qy = Math.max(0, Math.min(16383, Math.round(ly * 16.0f)));
        int qz = Math.max(0, Math.min(511, Math.round(lz * 16.0f)));
        int w0 = (qx & 0x1FF) | ((qy & 0x3FFF) << 9) | ((qz & 0x1FF) << 23);

        int bL = Math.max(0, Math.min(15, (packedLight & 0xFFFF) >>> 4));
        int sL = Math.max(0, Math.min(15, ((packedLight >>> 16) & 0xFFFF) >>> 4));
        int w1 = (faceDir3Bit & 0x7)
                | ((faceSlice & 0xFFFF) << 3)
                | ((bL & 0xF) << 19)
                | ((sL & 0xF) << 23)
                | ((pbrFlags & 0x1F) << 27);
        return (w0 & 0xFFFFFFFFL) | (((long) w1) << 32);
    }

    /**
     * Deterministic 2D R2 / interleaved-gradient blue-noise value in {@code [0, 1)} for
     * 1-chunk stochastic Greedy Mesh &lt;-&gt; Distant Horizons SVO horizon seam blending.
     */
    public static float evalHorizonTransitionBlueNoise(int x, int z) {
        double v = 52.9829189 * ((0.06711056 * x + 0.00583715 * z) % 1.0);
        double frac = v - Math.floor(v);
        return (float) (frac < 0.0 ? frac + 1.0 : frac);
    }

    /**
     * Synchronous convenience wrapper: builds CPU greedy column data and uploads to GPU BLAS.
     */
    public static MacroColumnMesh buildColumnMesh(Level level, LevelChunk chunk) {
        return buildColumnMesh(level, chunk, VulkanBLAS.BuildProfile.STATIC_TERRAIN);
    }

    public static MacroColumnMesh buildColumnMesh(Level level, LevelChunk chunk, VulkanBLAS.BuildProfile profile) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (level == null || chunk == null || !ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return null;
        }
        int cx = chunk.getPos().x;
        int cz = chunk.getPos().z;
        LevelChunk north = level.getChunkSource().getChunkNow(cx, cz - 1);
        LevelChunk south = level.getChunkSource().getChunkNow(cx, cz + 1);
        LevelChunk west = level.getChunkSource().getChunkNow(cx - 1, cz);
        LevelChunk east = level.getChunkSource().getChunkNow(cx + 1, cz);
        ChunkColumnSnapshot snap = ChunkColumnSnapshot.capture(level, chunk, north, south, west, east);
        ColumnCpuData cpu = buildColumnCpuData(level, snap);
        return (cpu != null) ? uploadColumnMesh(cpu, profile) : null;
    }

    /**
     * Legacy convenience wrapper: captures a lock-free {@link ChunkColumnSnapshot} and executes
     * the 64-bit bitboard greedy mesher.
     */
    public static ColumnCpuData buildColumnCpuData(
            Level level, LevelChunk chunk,
            LevelChunk northChunk, LevelChunk southChunk, LevelChunk westChunk, LevelChunk eastChunk) {
        if (level == null || chunk == null) {
            return null;
        }
        return buildColumnCpuData(level, ChunkColumnSnapshot.capture(level, chunk, northChunk, southChunk, westChunk, eastChunk));
    }
    private static final int DEFAULT_FOLIAGE_TINT_ABGR = 0xFF6BBD7C; // Plains foliage #7CBD6B (R=0x7C, G=0xBD, B=0x6B)

    /**
     * Non-blocking Render-Thread GPU upload of pre-meshed {@link ColumnCpuData} into Two-Speed
     * hardware {@link VulkanBLAS} objects via {@code VulkanDmaEngine} + {@code VulkanBlasBatchManager}.
     */
    public static MacroColumnMesh uploadColumnMesh(ColumnCpuData cpu, VulkanBLAS.BuildProfile profile) {
        if (cpu == null) return null;
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return null;
        }
        MemorySegment device = ctx.getDevice();
        VulkanBLAS.BuildProfile eff = (profile != null) ? profile : VulkanBLAS.BuildProfile.STATIC_TERRAIN;
        VulkanBLAS opBlas = (cpu.opaque() != null) ? cpu.opaque().buildBlas(device, eff) : null;
        VulkanBLAS cuBlas = (cpu.cutout() != null) ? cpu.cutout().buildBlas(device, eff) : null;
        VulkanBLAS trBlas = (cpu.translucent() != null) ? cpu.translucent().buildBlas(device, eff) : null;
        return new MacroColumnMesh(cpu.chunkX(), cpu.chunkZ(), cpu.minY(), opBlas, cuBlas, trBlas, cpu.totalQuads());
    }

    private static void greedyMerge2D(
            long[] keys, int[] rgbas, int[] lights, int[] flags, byte[] layers,
            int width, int height, QuadConsumer out) {
        for (int v = 0; v < height; v++) {
            int row = v * width;
            for (int u = 0; u < width; ) {
                long k = keys[row + u];
                if (k == 0L) {
                    u++;
                    continue;
                }
                int rgba = rgbas[row + u];
                int light = lights[row + u];
                int fl = flags[row + u];
                byte lay = layers[row + u];
                int w = 1;
                while (u + w < width && keys[row + u + w] == k
                        && rgbas[row + u + w] == rgba && lights[row + u + w] == light
                        && flags[row + u + w] == fl && layers[row + u + w] == lay) {
                    w++;
                }
                int h = 1;
                outer:
                while (v + h < height) {
                    int nextRow = (v + h) * width;
                    for (int x = 0; x < w; x++) {
                        int c = nextRow + u + x;
                        if (keys[c] != k || rgbas[c] != rgba || lights[c] != light
                                || flags[c] != fl || layers[c] != lay) {
                            break outer;
                        }
                    }
                    h++;
                }
                out.accept(u, v, w, h, k, rgba, light, fl, lay);
                for (int y = 0; y < h; y++) {
                    int clearRow = (v + y) * width;
                    Arrays.fill(keys, clearRow + u, clearRow + u + w, 0L);
                }
                u += w;
            }
        }
    }

    private static long packGreedyKey(int slice, int phys, int flags, int tint, int light, int layer) {
        // Guaranteed non-zero when layer > 0
        long low = ((long) slice & 0xFFFFL) | (((long) phys & 0xFFFFL) << 16);
        long high = ((long) (flags & 0xFFF) << 32)
                | ((long) (light & 0xFFFF) << 44)
                | ((long) (tint & 0xF) << 60);
        long k = low | high | ((long) (layer & 3) << 62);
        return (k == 0L) ? (1L << 62) : k;
    }

    private static LayerBuilder pickLayer(byte layer, LayerBuilder op, LayerBuilder cu, LayerBuilder tr) {
        return switch (layer) {
            case 2 -> tr;
            case 3 -> cu;
            default -> op;
        };
    }

    private static byte classifyFullVoxel(BlockAndTintGetter level, BlockState st, BlockPos pos) {
        if (!st.getFluidState().isEmpty() && st.getFluidState().isSource()) {
            return st.is(Blocks.LAVA) ? (byte) 1 : (byte) 2;
        }
        if (st.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock) {
            return 3;
        }
        if (st.getBlock() instanceof net.minecraft.world.level.block.HalfTransparentBlock
                || st.is(Blocks.ICE) || st.is(Blocks.TINTED_GLASS) || st.is(Blocks.DIAMOND_BLOCK)) {
            return 2;
        }
        if (st.isCollisionShapeFullBlock(level, pos) && st.canOcclude()) {
            return 1;
        }
        return 0;
    }

    private static String blockTextureKey(BlockState st) {
        net.minecraft.resources.ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock());
        String base = (id != null) ? id.getPath() : "";
        if (base.isEmpty()) return "";
        // Resolve crop growth stage & double-plant upper/lower texture keys so KTX2 alpha masks match exact state!
        if (st.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock
                && st.hasProperty(net.minecraft.world.level.block.DoublePlantBlock.HALF)) {
            var half = st.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF);
            return base + ((half == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER) ? "_top" : "_bottom");
        }
        if (st.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop) {
            int age = crop.getAge(st);
            int stage = (crop.getMaxAge() == 7 && (base.equals("carrots") || base.equals("potatoes")))
                    ? (age >= 7 ? 3 : (age >= 4 ? 2 : (age >= 2 ? 1 : 0)))
                    : age;
            return base + "_stage" + stage;
        }
        if (st.getBlock() instanceof net.minecraft.world.level.block.NetherWartBlock
                && st.hasProperty(net.minecraft.world.level.block.NetherWartBlock.AGE)) {
            int age = st.getValue(net.minecraft.world.level.block.NetherWartBlock.AGE);
            int stage = (age >= 3) ? 2 : (age >= 1 ? 1 : 0);
            return "nether_wart_stage" + stage;
        }
        return base;
    }

    private static void emitHollowLeafFaceToLayer(
            Minecraft mc, BlockState st, Direction dir,
            int lx, int ly, int lz,
            VulkanPbrMaterialManager.ResolvedBlockFace resolved,
            int tint, int light, LayerBuilder cutout) {
        boolean is5Ch = has5ChArraySlice(resolved);
        float[] suv = is5Ch ? FALLBACK_UNIT_UV4 : resolveVanillaAtlasSpriteUv4(mc, st, dir);
        int slice = is5Ch ? resolved.faceSlice() : 0;
        int phys = is5Ch ? resolved.sharedPhysicsSlice() : 0;
        int leafFlags = resolved.pbrFlags()
                | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT
                | VulkanPbrMaterialManager.PBR_FLAG_AAA_FOLIAGE_SSS;
        Foliage3DMeshBuilder.emitHollowThickLeafFace(
                blockTextureKey(st), dir, (float) lx, (float) ly, (float) lz, suv,
                (x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, nx, ny, nz) ->
                        cutout.emitQuad(x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3,
                                nx, ny, nz, tint, light, slice, phys, leafFlags));
    }

    private static boolean shouldEmitFace(byte selfKind, byte neighborKind, BlockState selfState, BlockState neighborState) {
        if (neighborKind == 0) return true;
        if (selfKind == 1) return neighborKind != 1; // opaque hidden only by opaque
        if (selfKind == 2) {
            // Optical Diamond Block keeps all 6 faces intact unless touching another Diamond Block
            // (so floor/wall-adjacent diamond blocks still refract & internally reflect on all 6 faces!)
            if (selfState != null && selfState.is(Blocks.DIAMOND_BLOCK)) {
                return neighborState == null || !neighborState.is(Blocks.DIAMOND_BLOCK);
            }
            if (neighborKind == 1) return false;
            // Only cull shared faces between identical translucent blocks (e.g. water-water, purple_glass-purple_glass);
            // preserve boundaries between different glass colors, glass vs water, and glass vs diamond!
            return selfState == null || neighborState == null || selfState.getBlock() != neighborState.getBlock();
        }
        return neighborKind != 1; // cutout leaves always visible next to translucent/cutout, hidden only by opaque
    }

    private static BlockState sampleNeighborState(
            BlockState[] states, ChunkColumnSnapshot snap,
            int lx, int ly, int lz, int yStart, int yEnd) {
        if (ly < 0 || snap.minY + ly >= snap.maxY) {
            return null;
        }
        if (lx >= 0 && lx < 16 && lz >= 0 && lz < 16) {
            if (ly >= yStart && ly < yEnd) {
                return states[(ly - yStart) * 256 + lz * 16 + lx];
            }
            return null;
        }
        return snap.getBorderBlockState(lx, ly, lz);
    }

    private static byte sampleNeighborKind(
            byte[] voxelKind, Level level, ChunkColumnSnapshot snap,
            int lx, int ly, int lz, int yStart, int yEnd,
            int minBlockX, int minY, int minBlockZ, BlockPos.MutableBlockPos nPos) {
        if (ly < 0 || minY + ly >= snap.maxY) {
            return 0;
        }
        if (lx >= 0 && lx < 16 && lz >= 0 && lz < 16) {
            if (ly >= yStart && ly < yEnd) {
                return voxelKind[(ly - yStart) * 256 + lz * 16 + lx];
            }
            return 0; // Outside active non-air Y bounds -> guaranteed air
        }
        BlockState nState = snap.getBorderBlockState(lx, ly, lz);
        if (nState == null || nState.isAir()) {
            return 0;
        }
        nPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
        return classifyFullVoxel(level, nState, nPos);
    }

    private static float[] resolveVanillaAtlasSpriteUv4(Minecraft mc, BlockState st, Direction dir) {
        if (mc == null || st == null) return FALLBACK_UNIT_UV4;
        int curAtlasId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBlockAtlasTextureId();
        if (curAtlasId != cachedAtlasTexId) {
            cachedAtlasTexId = curAtlasId;
            VANILLA_ATLAS_UV_CACHE.clear();
            cachedWaterUv4 = null;
            cachedLavaUv4 = null;
        }
        if (st.getFluidState().is(net.minecraft.tags.FluidTags.WATER) || st.is(Blocks.WATER)) {
            float[] w = cachedWaterUv4;
            if (w != null) return w;
            try {
                var atlas = mc.getModelManager().getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
                float[] resolved = extractRawSpriteUv4(atlas.getSprite(net.minecraft.resources.ResourceLocation.tryBuild("minecraft", "block/water_still")));
                if (resolved != null) {
                    cachedWaterUv4 = resolved;
                    return resolved;
                }
            } catch (Throwable ignored) {
            }
            return FALLBACK_UNIT_UV4;
        }
        if (st.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) || st.is(Blocks.LAVA)) {
            float[] l = cachedLavaUv4;
            if (l != null) return l;
            try {
                var atlas = mc.getModelManager().getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS);
                float[] resolved = extractRawSpriteUv4(atlas.getSprite(net.minecraft.resources.ResourceLocation.tryBuild("minecraft", "block/lava_still")));
                if (resolved != null) {
                    cachedLavaUv4 = resolved;
                    return resolved;
                }
            } catch (Throwable ignored) {
            }
            return FALLBACK_UNIT_UV4;
        }
        long key = (((long) Block.getId(st)) << 3) | (dir.ordinal() & 7L);
        float[] cached = VANILLA_ATLAS_UV_CACHE.get(key);
        if (cached != null) return cached;
        float[] uv4 = null;
        try {
            var model = mc.getBlockRenderer().getBlockModel(st);
            if (model != null) {
                net.minecraft.util.RandomSource rng = net.minecraft.util.RandomSource.create(42L);
                net.minecraft.client.renderer.texture.TextureAtlasSprite sp = null;
                var quads = model.getQuads(st, dir, rng);
                if (quads != null && !quads.isEmpty() && quads.get(0) != null) {
                    sp = quads.get(0).getSprite();
                }
                if (sp == null) {
                    var genQuads = model.getQuads(st, null, rng);
                    if (genQuads != null && !genQuads.isEmpty() && genQuads.get(0) != null) {
                        sp = genQuads.get(0).getSprite();
                    }
                }
                if (sp == null) {
                    sp = model.getParticleIcon();
                }
                float[] extracted = extractRawSpriteUv4(sp);
                if (extracted != null) {
                    uv4 = extracted;
                }
            }
        } catch (Throwable ignored) {
        }
        // NEVER cache FALLBACK_UNIT_UV4 on transient early/off-thread lookup failure (prevents permanent full-atlas stamping!)
        if (uv4 != null) {
            VANILLA_ATLAS_UV_CACHE.putIfAbsent(key, uv4);
            return uv4;
        }
        return FALLBACK_UNIT_UV4;
    }

    /**
     * Pure CPU-side Lock-Free 64-bit Bitboard Binary Greedy Mesher + 4x4x4 occupancy early-skip + 8B quantized packing.
     * Operates exclusively on an immutable {@link ChunkColumnSnapshot} with zero live {@code LevelChunk} reads,
     * zero Vulkan calls, and thread-local pooled scratch — 100% safe &amp; contention-free on Intel oneTBB {@code COMPUTE_ARENA}.
     */
    public static ColumnCpuData buildColumnCpuData(Level level, ChunkColumnSnapshot snap) {
        if (level == null || snap == null) {
            return null;
        }
        int chunkX = snap.chunkX;
        int chunkZ = snap.chunkZ;
        int minY = snap.minY;
        if (snap.empty) {
            return new ColumnCpuData(chunkX, chunkZ, minY, null, null, null, 0, 0);
        }

        int minBlockX = chunkX << 4;
        int minBlockZ = chunkZ << 4;
        int yStart = snap.yStart;
        int yEnd = snap.yEnd;
        int activeH = snap.activeHeight;
        int slabCount = (activeH + 63) >> 6;
        int subVolYCount = (activeH + 3) >> 2;
        int subVolCount = subVolYCount * 16; // 4x4 sub-volumes per 4-block Y slice

        ColumnMesherScratch scratch = SCRATCH_POOL.get();
        scratch.prepare(activeH, slabCount, subVolCount);

        LayerBuilder opaque = scratch.opaque;
        LayerBuilder cutout = scratch.cutout;
        LayerBuilder translucent = scratch.translucent;

        VulkanPbrMaterialManager pbrMgr = VulkanPbrMaterialManager.getInstance();
        Minecraft mc = Minecraft.getInstance();
        BlockPos.MutableBlockPos mPos = scratch.mPos;
        BlockPos.MutableBlockPos nPos = scratch.nPos;

        // Classify column blocks into pooled byte occupancy + 4x4x4 sub-volume masks + 64-bit vertical opaque column masks
        byte[] voxelKind = scratch.voxelKind;
        BlockState[] states = scratch.states;
        long[] subVolAnyMask = scratch.subVolAnyMask;
        long[] subVolOpaqueMask = scratch.subVolOpaqueMask;
        long[] colOpaqueSlabs = scratch.colOpaqueSlabs;
        long[] colAnySlabs = scratch.colAnySlabs;

        for (int ly = yStart; ly < yEnd; ly++) {
            int secIdx = ly >> 4;
            if (snap.isSectionAir(secIdx)) continue;
            int ry = ly - yStart;
            int yOff = ry * 256;
            int slabIdx = ry >> 6;
            long yBit = 1L << (ry & 63);
            int slabOff = slabIdx * 256;
            int svYBase = (ry >> 2) * 16;
            int svBitY = (ry & 3) << 4;

            for (int lz = 0; lz < 16; lz++) {
                int zOff = yOff + lz * 16;
                int svZBase = svYBase + ((lz >> 2) << 2);
                int svBitYZ = svBitY | ((lz & 3) << 2);
                int colZOff = slabOff + lz * 16;

                for (int lx = 0; lx < 16; lx++) {
                    BlockState st = snap.getBlockState(lx, ly, lz);
                    if (st.isAir()) continue;
                    int idx = zOff + lx;
                    states[idx] = st;
                    mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                    byte k = classifyFullVoxel(level, st, mPos);
                    voxelKind[idx] = k;

                    int svIdx = svZBase + (lx >> 2);
                    long svBit = 1L << (svBitYZ | (lx & 3));
                    subVolAnyMask[svIdx] |= svBit;
                    colAnySlabs[colZOff + lx] |= yBit;
                    if (k == 1) {
                        subVolOpaqueMask[svIdx] |= svBit;
                        colOpaqueSlabs[colZOff + lx] |= yBit;
                    } else if (k == 0) {
                        emitNonFullBlockGeometry(level, snap, st, mPos, minBlockX, minY, minBlockZ,
                                mc, pbrMgr, opaque, cutout, translucent);
                    }
                }
            }
        }

        // Compute O(1) buried-solid 4x4x4 sub-volume skip mask (completely solid 4x4x4 surrounded by 6 solid 4x4x4s)
        int skippedSubVolumes = 0;
        boolean[] subVolFullyBuried = scratch.subVolFullyBuried;
        for (int svy = 0; svy < subVolYCount; svy++) {
            int yBase = svy * 16;
            for (int svz = 0; svz < 4; svz++) {
                for (int svx = 0; svx < 4; svx++) {
                    int svIdx = yBase + (svz << 2) + svx;
                    if (subVolAnyMask[svIdx] == 0L) {
                        subVolFullyBuried[svIdx] = true;
                        skippedSubVolumes++;
                        continue;
                    }
                    // Interior sub-volume completely opaque and all 6 neighbor sub-volumes completely opaque -> zero exposed faces!
                    if (subVolOpaqueMask[svIdx] == -1L
                            && svx > 0 && svx < 3 && svz > 0 && svz < 3 && svy > 0 && svy < subVolYCount - 1
                            && subVolOpaqueMask[svIdx - 1] == -1L
                            && subVolOpaqueMask[svIdx + 1] == -1L
                            && subVolOpaqueMask[svIdx - 4] == -1L
                            && subVolOpaqueMask[svIdx + 4] == -1L
                            && subVolOpaqueMask[svIdx - 16] == -1L
                            && subVolOpaqueMask[svIdx + 16] == -1L) {
                        subVolFullyBuried[svIdx] = true;
                        skippedSubVolumes++;
                    } else {
                        subVolFullyBuried[svIdx] = false;
                    }
                }
            }
        }

        // Full-Column 3-Axis 64-Bit Binary Greedy Meshing across active column height [yStart .. yEnd)
        long[] maskKey = scratch.maskKey;
        int[] maskRgba = scratch.maskRgba;
        int[] maskLight = scratch.maskLight;
        int[] maskFlags = scratch.maskFlags;
        byte[] maskLayer = scratch.maskLayer;

        // Axis 0: Y faces (UP=+Y, DOWN=-Y) -> 64-bit vertical binary culling (colMask & ~(colMask >>> 1))
        for (Direction dir : DIRS_Y) {
            int dy = dir.getStepY();
            float ny = (float) dy;
            boolean isUp = (dir == Direction.UP);
            for (int ly = yStart; ly < yEnd; ly++) {
                int ry = ly - yStart;
                int svYBase = (ry >> 2) * 16;
                int slabIdx = ry >> 6;
                int bitPos = ry & 63;
                long bitMask = 1L << bitPos;
                int slabOff = slabIdx * 256;

                // O(1) empty Y-slice check via 4x4x4 sub-volume masks
                boolean sliceHasWork = false;
                for (int sv = 0; sv < 16; sv++) {
                    if (!subVolFullyBuried[svYBase + sv]) {
                        sliceHasWork = true;
                        break;
                    }
                }
                if (!sliceHasWork) continue;

                Arrays.fill(maskKey, 0, 256, 0L);
                boolean anyFaceInSlice = false;
                for (int lz = 0; lz < 16; lz++) {
                    int svZBase = svYBase + ((lz >> 2) << 2);
                    int colZOff = slabOff + lz * 16;
                    for (int lx = 0; lx < 16; lx++) {
                        if (subVolFullyBuried[svZBase + (lx >> 2)]) continue;
                        int colIdx = colZOff + lx;
                        if ((colAnySlabs[colIdx] & bitMask) == 0L) continue;

                        int idx = ry * 256 + lz * 16 + lx;
                        byte k = voxelKind[idx];
                        if (k == 0) continue;

                        // 64-bit binary fast-path for interior opaque Y-faces: solidMask & ~(solidMask >>> 1) / << 1
                        if (k == 1) {
                            long selfMask = colOpaqueSlabs[colIdx];
                            boolean occludedByOpaque;
                            if (isUp) {
                                boolean nextBit = (slabIdx + 1 < slabCount)
                                        && ((colOpaqueSlabs[(slabIdx + 1) * 256 + lz * 16 + lx] & 1L) != 0L);
                                occludedByOpaque = (BitboardGreedyMesher.cullPositive64(selfMask, nextBit) & bitMask) == 0L;
                            } else {
                                boolean prevBit = (slabIdx > 0)
                                        && ((colOpaqueSlabs[(slabIdx - 1) * 256 + lz * 16 + lx] & (1L << 63)) != 0L);
                                occludedByOpaque = (BitboardGreedyMesher.cullNegative64(selfMask, prevBit) & bitMask) == 0L;
                            }
                            if (occludedByOpaque) continue;
                        } else {
                            byte nk = sampleNeighborKind(voxelKind, level, snap,
                                    lx, ly + dy, lz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                            BlockState nSt = (k == 2) ? sampleNeighborState(states, snap, lx, ly + dy, lz, yStart, yEnd) : null;
                            if (!shouldEmitFace(k, nk, states[idx], nSt)) continue;
                        }

                        BlockState st = states[idx];
                        mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                        nPos.set(minBlockX + lx, minY + ly + dy, minBlockZ + lz);
                        var resolved = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                        int tint = resolveTintColor(mc, level, st, mPos, resolved);
                        int light = samplePackedLight(level, nPos);
                        int layer = k == 2 ? 2 : (k == 3 ? 3 : 1);
                        if (k == 3) {
                            // Hollow thick-walled 3D tree leaf shell (outer face + 2/16 inward cavity face + hole rims)
                            emitHollowLeafFaceToLayer(mc, st, dir, lx, ly, lz, resolved, tint, light, cutout);
                            continue;
                        }
                        if (!has5ChArraySlice(resolved) && !resolved.isWater()) {
                            // Non-KTX2 vanilla block: emit 1x1 face with exact TextureAtlasSprite UVs (never stamp full atlas!)
                            float[] suv = resolveVanillaAtlasSpriteUv4(mc, st, dir);
                            float yPlaneSingle = (float) (ly + (isUp ? 1 : 0));
                            LayerBuilder lbSingle = pickLayer((byte) layer, opaque, cutout, translucent);
                            if (isUp) {
                                lbSingle.emitQuad(
                                        lx, yPlaneSingle, lz, suv[0], suv[1],
                                        lx + 1, yPlaneSingle, lz, suv[2], suv[1],
                                        lx + 1, yPlaneSingle, lz + 1, suv[2], suv[3],
                                        lx, yPlaneSingle, lz + 1, suv[0], suv[3],
                                        0f, ny, 0f, tint, light, 0, 0, resolved.pbrFlags());
                            } else {
                                lbSingle.emitQuad(
                                        lx, yPlaneSingle, lz + 1, suv[0], suv[1],
                                        lx + 1, yPlaneSingle, lz + 1, suv[2], suv[1],
                                        lx + 1, yPlaneSingle, lz, suv[2], suv[3],
                                        lx, yPlaneSingle, lz, suv[0], suv[3],
                                        0f, ny, 0f, tint, light, 0, 0, resolved.pbrFlags());
                            }
                            continue;
                        }
                        int mIdx = lz * 16 + lx;
                        maskKey[mIdx] = packGreedyKey(resolved.faceSlice(), resolved.sharedPhysicsSlice(), resolved.pbrFlags(), tint, light, layer);
                        maskRgba[mIdx] = tint;
                        maskLight[mIdx] = light;
                        maskFlags[mIdx] = resolved.pbrFlags();
                        maskLayer[mIdx] = (byte) layer;
                        anyFaceInSlice = true;
                    }
                }
                if (!anyFaceInSlice) continue;
                final float yPlane = (float) (ly + (isUp ? 1 : 0));
                final float[] waterUv = resolveVanillaAtlasSpriteUv4(mc, Blocks.WATER.defaultBlockState(), dir);
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, 16,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            boolean is5Ch = slice > 0 && (flags & VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY) != 0;
                            float qu0 = is5Ch ? 0f : waterUv[0];
                            float qv0 = is5Ch ? 0f : waterUv[1];
                            float qu1 = is5Ch ? w : waterUv[2];
                            float qv1 = is5Ch ? h : waterUv[3];
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (isUp) {
                                lb.emitQuad(
                                        u0, yPlane, v0, qu0, qv0,
                                        u0 + w, yPlane, v0, qu1, qv0,
                                        u0 + w, yPlane, v0 + h, qu1, qv1,
                                        u0, yPlane, v0 + h, qu0, qv1,
                                        0f, ny, 0f, rgba, light, slice, phys, flags);
                            } else {
                                lb.emitQuad(
                                        u0, yPlane, v0 + h, qu0, qv0,
                                        u0 + w, yPlane, v0 + h, qu1, qv0,
                                        u0 + w, yPlane, v0, qu1, qv1,
                                        u0, yPlane, v0, qu0, qv1,
                                        0f, ny, 0f, rgba, light, slice, phys, flags);
                            }
                        });
            }
        }

        // Axis 1: Z faces (NORTH=-Z, SOUTH=+Z) -> 64-bit binary column culling across vertical slabs!
        for (Direction dir : DIRS_Z) {
            int dz = dir.getStepZ();
            float nz = (float) dz;
            boolean isSouth = (dir == Direction.SOUTH);
            for (int lz = 0; lz < 16; lz++) {
                Arrays.fill(maskKey, 0, 16 * activeH, 0L);
                boolean anyFaceInSlice = false;
                boolean neighborInside = (lz + dz >= 0 && lz + dz < 16);

                for (int slab = 0; slab < slabCount; slab++) {
                    int slabY0 = slab << 6;
                    int slabYEnd = Math.min(activeH, slabY0 + 64);
                    int slabOff = slab * 256;
                    for (int lx = 0; lx < 16; lx++) {
                        int colIdx = slabOff + lz * 16 + lx;
                        long anyCol = colAnySlabs[colIdx];
                        if (anyCol == 0L) continue;

                        long selfOpaque = colOpaqueSlabs[colIdx];
                        long nonOpaqueMask = anyCol & ~selfOpaque;
                        long candidateBits = neighborInside
                                ? ((selfOpaque & ~colOpaqueSlabs[slabOff + (lz + dz) * 16 + lx]) | nonOpaqueMask)
                                : anyCol;
                        while (candidateBits != 0L) {
                            int bit = Long.numberOfTrailingZeros(candidateBits);
                            candidateBits &= (candidateBits - 1L);
                            int ry = slabY0 + bit;
                            if (ry >= slabYEnd) break;
                            int ly = yStart + ry;
                            int idx = ry * 256 + lz * 16 + lx;
                            byte k = voxelKind[idx];
                            if (k == 0) continue;
                            if (!neighborInside || k != 1) {
                                byte nk = sampleNeighborKind(voxelKind, level, snap,
                                        lx, ly, lz + dz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                                BlockState nSt = (k == 2) ? sampleNeighborState(states, snap, lx, ly, lz + dz, yStart, yEnd) : null;
                                if (!shouldEmitFace(k, nk, states[idx], nSt)) continue;
                            }
                            BlockState st = states[idx];
                            mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                            nPos.set(minBlockX + lx, minY + ly, minBlockZ + lz + dz);
                            var resolved = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                            int tint = resolveTintColor(mc, level, st, mPos, resolved);
                            int light = samplePackedLight(level, nPos);
                            int layer = k == 2 ? 2 : (k == 3 ? 3 : 1);
                            if (k == 3) {
                                // Hollow thick-walled 3D tree leaf shell (Z axis)
                                emitHollowLeafFaceToLayer(mc, st, dir, lx, ly, lz, resolved, tint, light, cutout);
                                continue;
                            }
                            if (!has5ChArraySlice(resolved) && !resolved.isWater()) {
                                float[] suv = resolveVanillaAtlasSpriteUv4(mc, st, dir);
                                float zPlaneSingle = (float) (lz + (isSouth ? 1 : 0));
                                float wy0s = (float) ly;
                                float wy1s = wy0s + 1f;
                                LayerBuilder lbSingle = pickLayer((byte) layer, opaque, cutout, translucent);
                                if (isSouth) {
                                    lbSingle.emitQuad(
                                            lx, wy1s, zPlaneSingle, suv[0], suv[1],
                                            lx + 1, wy1s, zPlaneSingle, suv[2], suv[1],
                                            lx + 1, wy0s, zPlaneSingle, suv[2], suv[3],
                                            lx, wy0s, zPlaneSingle, suv[0], suv[3],
                                            0f, 0f, nz, tint, light, 0, 0, resolved.pbrFlags());
                                } else {
                                    lbSingle.emitQuad(
                                            lx + 1, wy1s, zPlaneSingle, suv[0], suv[1],
                                            lx, wy1s, zPlaneSingle, suv[2], suv[1],
                                            lx, wy0s, zPlaneSingle, suv[2], suv[3],
                                            lx + 1, wy0s, zPlaneSingle, suv[0], suv[3],
                                            0f, 0f, nz, tint, light, 0, 0, resolved.pbrFlags());
                                }
                                continue;
                            }
                            int mIdx = ry * 16 + lx;
                            maskKey[mIdx] = packGreedyKey(resolved.faceSlice(), resolved.sharedPhysicsSlice(), resolved.pbrFlags(), tint, light, layer);
                            maskRgba[mIdx] = tint;
                            maskLight[mIdx] = light;
                            maskFlags[mIdx] = resolved.pbrFlags();
                            maskLayer[mIdx] = (byte) layer;
                            anyFaceInSlice = true;
                        }
                    }
                }
                if (!anyFaceInSlice) continue;
                final float zPlane = (float) (lz + (isSouth ? 1 : 0));
                final float[] waterUv = resolveVanillaAtlasSpriteUv4(mc, Blocks.WATER.defaultBlockState(), dir);
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, activeH,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            boolean is5Ch = slice > 0 && (flags & VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY) != 0;
                            float qu0 = is5Ch ? 0f : waterUv[0];
                            float qv0 = is5Ch ? 0f : waterUv[1];
                            float qu1 = is5Ch ? w : waterUv[2];
                            float qv1 = is5Ch ? h : waterUv[3];
                            float wy0 = (float) (yStart + v0);
                            float wy1 = wy0 + h;
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (isSouth) {
                                lb.emitQuad(
                                        u0, wy1, zPlane, qu0, qv0,
                                        u0 + w, wy1, zPlane, qu1, qv0,
                                        u0 + w, wy0, zPlane, qu1, qv1,
                                        u0, wy0, zPlane, qu0, qv1,
                                        0f, 0f, nz, rgba, light, slice, phys, flags);
                            } else {
                                lb.emitQuad(
                                        u0 + w, wy1, zPlane, qu0, qv0,
                                        u0, wy1, zPlane, qu1, qv0,
                                        u0, wy0, zPlane, qu1, qv1,
                                        u0 + w, wy0, zPlane, qu0, qv1,
                                        0f, 0f, nz, rgba, light, slice, phys, flags);
                            }
                        });
            }
        }

        // Axis 2: X faces (EAST=+X, WEST=-X) -> 64-bit binary column culling across vertical slabs!
        for (Direction dir : DIRS_X) {
            int dx = dir.getStepX();
            float nx = (float) dx;
            boolean isEast = (dir == Direction.EAST);
            for (int lx = 0; lx < 16; lx++) {
                Arrays.fill(maskKey, 0, 16 * activeH, 0L);
                boolean anyFaceInSlice = false;
                boolean neighborInside = (lx + dx >= 0 && lx + dx < 16);

                for (int slab = 0; slab < slabCount; slab++) {
                    int slabY0 = slab << 6;
                    int slabYEnd = Math.min(activeH, slabY0 + 64);
                    int slabOff = slab * 256;
                    for (int lz = 0; lz < 16; lz++) {
                        int colIdx = slabOff + lz * 16 + lx;
                        long anyCol = colAnySlabs[colIdx];
                        if (anyCol == 0L) continue;

                        long selfOpaque = colOpaqueSlabs[colIdx];
                        long nonOpaqueMask = anyCol & ~selfOpaque;
                        long candidateBits = neighborInside
                                ? ((selfOpaque & ~colOpaqueSlabs[slabOff + lz * 16 + (lx + dx)]) | nonOpaqueMask)
                                : anyCol;
                        while (candidateBits != 0L) {
                            int bit = Long.numberOfTrailingZeros(candidateBits);
                            candidateBits &= (candidateBits - 1L);
                            int ry = slabY0 + bit;
                            if (ry >= slabYEnd) break;
                            int ly = yStart + ry;
                            int idx = ry * 256 + lz * 16 + lx;
                            byte k = voxelKind[idx];
                            if (k == 0) continue;
                            if (!neighborInside || k != 1) {
                                byte nk = sampleNeighborKind(voxelKind, level, snap,
                                        lx + dx, ly, lz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                                BlockState nSt = (k == 2) ? sampleNeighborState(states, snap, lx + dx, ly, lz, yStart, yEnd) : null;
                                if (!shouldEmitFace(k, nk, states[idx], nSt)) continue;
                            }
                            BlockState st = states[idx];
                            mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                            nPos.set(minBlockX + lx + dx, minY + ly, minBlockZ + lz);
                            var resolved = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                            int tint = resolveTintColor(mc, level, st, mPos, resolved);
                            int light = samplePackedLight(level, nPos);
                            int layer = k == 2 ? 2 : (k == 3 ? 3 : 1);
                            if (k == 3) {
                                // Hollow thick-walled 3D tree leaf shell (X axis)
                                emitHollowLeafFaceToLayer(mc, st, dir, lx, ly, lz, resolved, tint, light, cutout);
                                continue;
                            }
                            if (!has5ChArraySlice(resolved) && !resolved.isWater()) {
                                float[] suv = resolveVanillaAtlasSpriteUv4(mc, st, dir);
                                float xPlaneSingle = (float) (lx + (isEast ? 1 : 0));
                                float wy0s = (float) ly;
                                float wy1s = wy0s + 1f;
                                LayerBuilder lbSingle = pickLayer((byte) layer, opaque, cutout, translucent);
                                if (isEast) {
                                    lbSingle.emitQuad(
                                            xPlaneSingle, wy1s, lz + 1, suv[0], suv[1],
                                            xPlaneSingle, wy1s, lz, suv[2], suv[1],
                                            xPlaneSingle, wy0s, lz, suv[2], suv[3],
                                            xPlaneSingle, wy0s, lz + 1, suv[0], suv[3],
                                            nx, 0f, 0f, tint, light, 0, 0, resolved.pbrFlags());
                                } else {
                                    lbSingle.emitQuad(
                                            xPlaneSingle, wy1s, lz, suv[0], suv[1],
                                            xPlaneSingle, wy1s, lz + 1, suv[2], suv[1],
                                            xPlaneSingle, wy0s, lz + 1, suv[2], suv[3],
                                            xPlaneSingle, wy0s, lz, suv[0], suv[3],
                                            nx, 0f, 0f, tint, light, 0, 0, resolved.pbrFlags());
                                }
                                continue;
                            }
                            int mIdx = ry * 16 + lz;
                            maskKey[mIdx] = packGreedyKey(resolved.faceSlice(), resolved.sharedPhysicsSlice(), resolved.pbrFlags(), tint, light, layer);
                            maskRgba[mIdx] = tint;
                            maskLight[mIdx] = light;
                            maskFlags[mIdx] = resolved.pbrFlags();
                            maskLayer[mIdx] = (byte) layer;
                            anyFaceInSlice = true;
                        }
                    }
                }
                if (!anyFaceInSlice) continue;
                final float xPlane = (float) (lx + (isEast ? 1 : 0));
                final float[] waterUv = resolveVanillaAtlasSpriteUv4(mc, Blocks.WATER.defaultBlockState(), dir);
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, activeH,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            boolean is5Ch = slice > 0 && (flags & VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY) != 0;
                            float qu0 = is5Ch ? 0f : waterUv[0];
                            float qv0 = is5Ch ? 0f : waterUv[1];
                            float qu1 = is5Ch ? w : waterUv[2];
                            float qv1 = is5Ch ? h : waterUv[3];
                            float wy0 = (float) (yStart + v0);
                            float wy1 = wy0 + h;
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (isEast) {
                                lb.emitQuad(
                                        xPlane, wy1, u0 + w, qu0, qv0,
                                        xPlane, wy1, u0, qu1, qv0,
                                        xPlane, wy0, u0, qu1, qv1,
                                        xPlane, wy0, u0 + w, qu0, qv1,
                                        nx, 0f, 0f, rgba, light, slice, phys, flags);
                            } else {
                                lb.emitQuad(
                                        xPlane, wy1, u0, qu0, qv0,
                                        xPlane, wy1, u0 + w, qu1, qv0,
                                        xPlane, wy0, u0 + w, qu1, qv1,
                                        xPlane, wy0, u0, qu0, qv1,
                                        nx, 0f, 0f, rgba, light, slice, phys, flags);
                            }
                        });
            }
        }

        LayerCpuData opData = opaque.snapshot();
        LayerCpuData cuData = cutout.snapshot();
        LayerCpuData trData = translucent.snapshot();
        int totalQuads = (opaque.vCount + cutout.vCount + translucent.vCount) / 4;
        // Clear blockstate references in scratch to avoid pinning unloaded chunk palettes
        Arrays.fill(states, 0, Math.min(states.length, 16 * activeH * 16), null);
        return new ColumnCpuData(chunkX, chunkZ, minY, opData, cuData, trData, totalQuads, skippedSubVolumes);
    }

    private static void emitNonFullBlockGeometry(
            Level level, ChunkColumnSnapshot snap, BlockState st, BlockPos pos,
            int minBlockX, int minY, int minBlockZ,
            Minecraft mc, VulkanPbrMaterialManager pbrMgr,
            LayerBuilder opaque, LayerBuilder cutout, LayerBuilder translucent) {
        if (!st.getFluidState().isEmpty() && !st.getFluidState().isSource()) {
            float h = Math.max(0.125f, st.getFluidState().getAmount() / 9.0f);
            float bx = pos.getX() - minBlockX;
            float by = pos.getY() - minY;
            float bz = pos.getZ() - minBlockZ;
            var rUp = pbrMgr.resolveBlockStateFaceMaterial(st, Direction.UP);
            int tint = resolveTintColor(mc, level, st, pos, rUp);
            int light = samplePackedLight(level, pos);
            LayerBuilder lb = rUp.isTranslucent() ? translucent : opaque;
            boolean up5Ch = has5ChArraySlice(rUp);
            float[] upUv = up5Ch ? FALLBACK_UNIT_UV4 : resolveVanillaAtlasSpriteUv4(mc, st, Direction.UP);
            lb.emitQuad(bx, by + h, bz, upUv[0], upUv[1],
                    bx + 1f, by + h, bz, upUv[2], upUv[1],
                    bx + 1f, by + h, bz + 1f, upUv[2], upUv[3],
                    bx, by + h, bz + 1f, upUv[0], upUv[3],
                    0f, 1f, 0f, tint, light, rUp.faceSlice(), rUp.sharedPhysicsSlice(), rUp.pbrFlags());
            // Emit exposed axial side faces for flowing waterfalls/streams (read from lock-free snapshot!)
            BlockPos.MutableBlockPos np = new BlockPos.MutableBlockPos();
            int baseLx = pos.getX() - minBlockX;
            int baseLy = pos.getY() - minY;
            int baseLz = pos.getZ() - minBlockZ;
            for (Direction side : DIRS_HORIZ) {
                int nlx = baseLx + side.getStepX();
                int nlz = baseLz + side.getStepZ();
                BlockState ns = (nlx >= 0 && nlx < 16 && nlz >= 0 && nlz < 16)
                        ? snap.getBlockState(nlx, baseLy, nlz)
                        : snap.getBorderBlockState(nlx, baseLy, nlz);
                np.setWithOffset(pos, side);
                if (ns != null && (!ns.getFluidState().isEmpty() || (ns.isCollisionShapeFullBlock(level, np) && ns.canOcclude()))) {
                    continue;
                }
                var rSide = pbrMgr.resolveBlockStateFaceMaterial(st, side);
                boolean side5Ch = has5ChArraySlice(rSide);
                float[] suv = side5Ch ? FALLBACK_UNIT_UV4 : resolveVanillaAtlasSpriteUv4(mc, st, side);
                float su0 = suv[0], sv0 = suv[1], su1 = suv[2];
                float sv1 = side5Ch ? h : (suv[1] + (suv[3] - suv[1]) * h);
                switch (side) {
                    case SOUTH -> lb.emitQuad(bx, by + h, bz + 1f, su0, sv0, bx + 1f, by + h, bz + 1f, su1, sv0,
                            bx + 1f, by, bz + 1f, su1, sv1, bx, by, bz + 1f, su0, sv1,
                            0f, 0f, 1f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    case NORTH -> lb.emitQuad(bx + 1f, by + h, bz, su0, sv0, bx, by + h, bz, su1, sv0,
                            bx, by, bz, su1, sv1, bx + 1f, by, bz, su0, sv1,
                            0f, 0f, -1f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    case EAST -> lb.emitQuad(bx + 1f, by + h, bz + 1f, su0, sv0, bx + 1f, by + h, bz, su1, sv0,
                            bx + 1f, by, bz, su1, sv1, bx + 1f, by, bz + 1f, su0, sv1,
                            1f, 0f, 0f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    case WEST -> lb.emitQuad(bx, by + h, bz, su0, sv0, bx, by + h, bz + 1f, su1, sv0,
                            bx, by, bz + 1f, su1, sv1, bx, by, bz, su0, sv1,
                            -1f, 0f, 0f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    default -> {
                    }
                }
            }
            return;
        }

        if (st.getRenderShape() != net.minecraft.world.level.block.RenderShape.MODEL) {
            return;
        }

        float bx = pos.getX() - minBlockX;
        float by = pos.getY() - minY;
        float bz = pos.getZ() - minBlockZ;
        int light = samplePackedLight(level, pos);

        // Volumetric 3D foliage: 4-quad extruded crops (wheat/carrots/potatoes/beetroots/nether wart)
        // and extruded cross plants (grass, ferns, flowers, saplings, sugar cane, bushes, seagrass, roots)
        net.minecraft.world.level.block.Block blk = st.getBlock();
        if (blk instanceof net.minecraft.world.level.block.CropBlock
                || blk instanceof net.minecraft.world.level.block.NetherWartBlock) {
            var res = pbrMgr.resolveBlockStateFaceMaterial(st, Direction.NORTH);
            int tint = resolveTintColor(mc, level, st, pos, res);
            int cropFlags = res.pbrFlags()
                    | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT
                    | VulkanPbrMaterialManager.PBR_FLAG_AAA_FOLIAGE_SSS;
            boolean is5Ch = has5ChArraySlice(res);
            float[] suv = is5Ch ? FALLBACK_UNIT_UV4 : resolveVanillaAtlasSpriteUv4(mc, st, Direction.NORTH);
            int slice = is5Ch ? res.faceSlice() : 0;
            int phys = is5Ch ? res.sharedPhysicsSlice() : 0;
            Foliage3DMeshBuilder.emitThickCropQuads(
                    blockTextureKey(st), bx, by, bz, suv,
                    (x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, nx, ny, nz) ->
                            cutout.emitQuad(x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3,
                                    nx, ny, nz, tint, light, slice, phys, cropFlags));
            return;
        }
        boolean isFlatOrCubicBush = (blk instanceof net.minecraft.world.level.block.WaterlilyBlock)
                || (blk instanceof net.minecraft.world.level.block.AzaleaBlock)
                || (blk instanceof net.minecraft.world.level.block.PinkPetalsBlock);
        if (!isFlatOrCubicBush && (blk instanceof net.minecraft.world.level.block.BushBlock
                || blk instanceof net.minecraft.world.level.block.SugarCaneBlock
                || blk instanceof net.minecraft.world.level.block.HangingRootsBlock)) {
            var res = pbrMgr.resolveBlockStateFaceMaterial(st, Direction.NORTH);
            int tint = resolveTintColor(mc, level, st, pos, res);
            int crossFlags = res.pbrFlags()
                    | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT
                    | VulkanPbrMaterialManager.PBR_FLAG_AAA_FOLIAGE_SSS;
            boolean is5Ch = has5ChArraySlice(res);
            float[] suv = is5Ch ? FALLBACK_UNIT_UV4 : resolveVanillaAtlasSpriteUv4(mc, st, Direction.NORTH);
            int slice = is5Ch ? res.faceSlice() : 0;
            int phys = is5Ch ? res.sharedPhysicsSlice() : 0;
            Foliage3DMeshBuilder.emitThickCrossQuads(
                    blockTextureKey(st), bx, by, bz, suv,
                    (x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, nx, ny, nz) ->
                            cutout.emitQuad(x0, y0, z0, u0, v0, x1, y1, z1, u1, v1, x2, y2, z2, u2, v2, x3, y3, z3, u3, v3,
                                    nx, ny, nz, tint, light, slice, phys, crossFlags));
            return;
        }
        if (blk instanceof net.minecraft.world.level.block.WebBlock) {
            var res = pbrMgr.resolveBlockStateFaceMaterial(st, Direction.NORTH);
            int tint = resolveTintColor(mc, level, st, pos, res);
            int webFlags = res.pbrFlags() | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
            float[] suv = has5ChArraySlice(res) ? FALLBACK_UNIT_UV4 : resolveVanillaAtlasSpriteUv4(mc, st, Direction.NORTH);
            float h = 0.88f;
            float invSqrt2 = 0.70710677f;
            cutout.emitQuad(bx + 0.15f, by + h, bz + 0.15f, suv[0], suv[1],
                    bx + 0.85f, by + h, bz + 0.85f, suv[2], suv[1],
                    bx + 0.85f, by, bz + 0.85f, suv[2], suv[3],
                    bx + 0.15f, by, bz + 0.15f, suv[0], suv[3],
                    invSqrt2, 0f, -invSqrt2, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), webFlags);
            cutout.emitQuad(bx + 0.85f, by + h, bz + 0.15f, suv[0], suv[1],
                    bx + 0.15f, by + h, bz + 0.85f, suv[2], suv[1],
                    bx + 0.15f, by, bz + 0.85f, suv[2], suv[3],
                    bx + 0.85f, by, bz + 0.15f, suv[0], suv[3],
                    invSqrt2, 0f, invSqrt2, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), webFlags);
            return;
        }

        VoxelShape shape = st.getShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, pos);
        if (shape.isEmpty()) {
            return;
        }

        boolean isNetherPortalBlock = st.is(Blocks.NETHER_PORTAL);
        int localLx = pos.getX() - minBlockX;
        int localLy = pos.getY() - minY;
        int localLz = pos.getZ() - minBlockZ;
        for (AABB box : shape.toAabbs()) {
            float x0 = bx + (float) box.minX, x1 = bx + (float) box.maxX;
            float y0 = by + (float) box.minY, y1 = by + (float) box.maxY;
            float z0 = bz + (float) box.minZ, z1 = bz + (float) box.maxZ;
            float uX0 = (float) box.minX, uX1 = (float) box.maxX;
            float uY0 = 1.0f - (float) box.maxY, uY1 = 1.0f - (float) box.minY;
            float uZ0 = (float) box.minZ, uZ1 = (float) box.maxZ;
            for (Direction dir : Direction.values()) {
                // Cull internal shared faces between adjacent Nether Portal blocks so 2x3 / 5x5 portals
                // render as ONE seamless glowing dimensional veil with zero internal grid lines!
                if (isNetherPortalBlock) {
                    int nlx = localLx + dir.getStepX();
                    int nly = localLy + dir.getStepY();
                    int nlz = localLz + dir.getStepZ();
                    if (nly >= 0 && minY + nly < snap.maxY) {
                        BlockState nSt = (nlx >= 0 && nlx < 16 && nlz >= 0 && nlz < 16)
                                ? snap.getBlockState(nlx, nly, nlz)
                                : snap.getBorderBlockState(nlx, nly, nlz);
                        if (nSt != null && nSt.is(Blocks.NETHER_PORTAL)) {
                            continue;
                        }
                    }
                }
                var res = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                int tint = resolveTintColor(mc, level, st, pos, res);
                LayerBuilder lb = res.isTranslucent() ? translucent : (res.isCutout() ? cutout : opaque);
                boolean is5Ch = has5ChArraySlice(res);
                float[] suv = is5Ch ? FALLBACK_UNIT_UV4 : resolveVanillaAtlasSpriteUv4(mc, st, dir);
                float du = suv[2] - suv[0];
                float dv = suv[3] - suv[1];
                float mu0, mv0, mu1, mv1;
                switch (dir) {
                    case UP -> {
                        mu0 = suv[0] + du * uX0;
                        mv0 = suv[1] + dv * uZ0;
                        mu1 = suv[0] + du * uX1;
                        mv1 = suv[1] + dv * uZ1;
                        lb.emitQuad(x0, y1, z0, mu0, mv0, x1, y1, z0, mu1, mv0, x1, y1, z1, mu1, mv1, x0, y1, z1, mu0, mv1,
                                0f, 1f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    }
                    case DOWN -> {
                        mu0 = suv[0] + du * uX0;
                        mv0 = suv[1] + dv * uZ0;
                        mu1 = suv[0] + du * uX1;
                        mv1 = suv[1] + dv * uZ1;
                        lb.emitQuad(x0, y0, z1, mu0, mv0, x1, y0, z1, mu1, mv0, x1, y0, z0, mu1, mv1, x0, y0, z0, mu0, mv1,
                                0f, -1f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    }
                    case SOUTH -> {
                        mu0 = suv[0] + du * uX0;
                        mv0 = suv[1] + dv * uY0;
                        mu1 = suv[0] + du * uX1;
                        mv1 = suv[1] + dv * uY1;
                        lb.emitQuad(x0, y1, z1, mu0, mv0, x1, y1, z1, mu1, mv0, x1, y0, z1, mu1, mv1, x0, y0, z1, mu0, mv1,
                                0f, 0f, 1f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    }
                    case NORTH -> {
                        mu0 = suv[0] + du * (1.0f - uX1);
                        mv0 = suv[1] + dv * uY0;
                        mu1 = suv[0] + du * (1.0f - uX0);
                        mv1 = suv[1] + dv * uY1;
                        lb.emitQuad(x1, y1, z0, mu0, mv0, x0, y1, z0, mu1, mv0, x0, y0, z0, mu1, mv1, x1, y0, z0, mu0, mv1,
                                0f, 0f, -1f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    }
                    case EAST -> {
                        mu0 = suv[0] + du * (1.0f - uZ1);
                        mv0 = suv[1] + dv * uY0;
                        mu1 = suv[0] + du * (1.0f - uZ0);
                        mv1 = suv[1] + dv * uY1;
                        lb.emitQuad(x1, y1, z1, mu0, mv0, x1, y1, z0, mu1, mv0, x1, y0, z0, mu1, mv1, x1, y0, z1, mu0, mv1,
                                1f, 0f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    }
                    case WEST -> {
                        mu0 = suv[0] + du * uZ0;
                        mv0 = suv[1] + dv * uY0;
                        mu1 = suv[0] + du * uZ1;
                        mv1 = suv[1] + dv * uY1;
                        lb.emitQuad(x0, y1, z0, mu0, mv0, x0, y1, z1, mu1, mv0, x0, y0, z1, mu1, mv1, x0, y0, z0, mu0, mv1,
                                -1f, 0f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    }
                }
            }
        }
    }

    public static int resolveFallbackTintForFlags(boolean isWater, boolean isLeaves) {
        if (isWater) return DEFAULT_WATER_TINT_ABGR;
        if (isLeaves) return DEFAULT_FOLIAGE_TINT_ABGR;
        return 0xFFFFFFFF;
    }

    private static int resolveTintColor(Minecraft mc, Level level, BlockState st, BlockPos pos,
                                        VulkanPbrMaterialManager.ResolvedBlockFace res) {
        boolean isLeaves = st != null && st.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock;
        boolean allowBiomeTint = (res.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT) != 0
                || res.isWater()
                || !has5ChArraySlice(res);
        if (!allowBiomeTint) {
            return 0xFFFFFFFF;
        }
        try {
            int col = (mc != null && mc.getBlockColors() != null)
                    ? mc.getBlockColors().getColor(st, level, pos, 0)
                    : -1;
            if (col == -1 || (res.isWater() && (col & 0xFFFFFF) == 0xFFFFFF)) {
                return resolveFallbackTintForFlags(res.isWater(), isLeaves);
            }
            int r = (col >> 16) & 0xFF;
            int g = (col >> 8) & 0xFF;
            int b = col & 0xFF;
            return (r) | (g << 8) | (b << 16) | 0xFF000000;
        } catch (Throwable ignored) {
            return resolveFallbackTintForFlags(res.isWater(), isLeaves);
        }
    }

    private static int samplePackedLight(Level level, BlockPos pos) {
        int block = level.getBrightness(LightLayer.BLOCK, pos);
        int sky = level.getBrightness(LightLayer.SKY, pos);
        int b16 = Math.max(0, Math.min(240, block * 16));
        int s16 = Math.max(0, Math.min(240, sky * 16));
        return (b16 & 0xFFFF) | ((s16 & 0xFFFF) << 16);
    }

    @FunctionalInterface
    private interface QuadConsumer {
        void accept(int u0, int v0, int w, int h, long key, int rgba, int light, int flags, byte layer);
    }

    public record LayerCpuData(
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] sharedPhys, int[] flags,
            long[] quantizedVertices8B, int[] idx, int vCount, int iCount) {

        VulkanBLAS buildBlas(MemorySegment device, VulkanBLAS.BuildProfile profile) {
            if (vCount <= 0 || iCount <= 0) {
                return null;
            }
            int triCount = iCount / 3;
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
                MemorySegment.copy(sharedPhys, 0, mPhys, ValueLayout.JAVA_INT, 0, vCount);
                MemorySegment.copy(flags, 0, mFlags, ValueLayout.JAVA_INT, 0, vCount);
                MemorySegment.copy(idx, 0, mIdx, ValueLayout.JAVA_INT, 0, iCount);

                VulkanBLAS blas = new VulkanBLAS(device, profile);
                blas.buildFromMacroColumnMesh(
                        mPos, mNorm, mUv, mRgba, mLight, mSlice, mPhys, mFlags,
                        vCount, mIdx, triCount, profile);
                return blas;
            }
        }
    }

    public record ColumnCpuData(
            int chunkX, int chunkZ, int minY,
            LayerCpuData opaque, LayerCpuData cutout, LayerCpuData translucent,
            int totalQuads, int skippedSubVolumes) {
    }

    public record MacroColumnMesh(int chunkX, int chunkZ, int minY, VulkanBLAS opaqueBlas, VulkanBLAS cutoutBlas,
                                  VulkanBLAS translucentBlas, int totalQuads) {

        public boolean hasAnyBlas() {
            return (opaqueBlas != null && opaqueBlas.isBuilt())
                    || (cutoutBlas != null && cutoutBlas.isBuilt())
                    || (translucentBlas != null && translucentBlas.isBuilt());
        }

        public boolean isActiveProfile() {
            return (opaqueBlas != null && opaqueBlas.getBuildProfile() == VulkanBLAS.BuildProfile.ACTIVE_TERRAIN)
                    || (cutoutBlas != null && cutoutBlas.getBuildProfile() == VulkanBLAS.BuildProfile.ACTIVE_TERRAIN)
                    || (translucentBlas != null && translucentBlas.getBuildProfile() == VulkanBLAS.BuildProfile.ACTIVE_TERRAIN);
        }

        public void destroy() {
            if (opaqueBlas != null) opaqueBlas.destroy();
            if (cutoutBlas != null) cutoutBlas.destroy();
            if (translucentBlas != null) translucentBlas.destroy();
        }
    }

    private static final class ColumnMesherScratch {
        byte[] voxelKind = new byte[16 * 384 * 16];
        BlockState[] states = new BlockState[16 * 384 * 16];
        long[] maskKey = new long[16 * 384];
        int[] maskRgba = new int[16 * 384];
        int[] maskLight = new int[16 * 384];
        int[] maskFlags = new int[16 * 384];
        byte[] maskLayer = new byte[16 * 384];
        long[] subVolAnyMask = new long[96 * 16];
        long[] subVolOpaqueMask = new long[96 * 16];
        boolean[] subVolFullyBuried = new boolean[96 * 16];
        long[] colOpaqueSlabs = new long[8 * 256];
        long[] colAnySlabs = new long[8 * 256];
        final LayerBuilder opaque = new LayerBuilder();
        final LayerBuilder cutout = new LayerBuilder();
        final LayerBuilder translucent = new LayerBuilder();
        final BlockPos.MutableBlockPos mPos = new BlockPos.MutableBlockPos();
        final BlockPos.MutableBlockPos nPos = new BlockPos.MutableBlockPos();

        void prepare(int activeH, int slabCount, int subVolCount) {
            int vol = 16 * activeH * 16;
            if (voxelKind.length < vol) {
                voxelKind = new byte[vol];
                states = new BlockState[vol];
            } else {
                Arrays.fill(voxelKind, 0, vol, (byte) 0);
            }
            int mLen = Math.max(16 * activeH, 256);
            if (maskKey.length < mLen) {
                maskKey = new long[mLen];
                maskRgba = new int[mLen];
                maskLight = new int[mLen];
                maskFlags = new int[mLen];
                maskLayer = new byte[mLen];
            }
            if (subVolAnyMask.length < subVolCount) {
                subVolAnyMask = new long[subVolCount];
                subVolOpaqueMask = new long[subVolCount];
                subVolFullyBuried = new boolean[subVolCount];
            } else {
                Arrays.fill(subVolAnyMask, 0, subVolCount, 0L);
                Arrays.fill(subVolOpaqueMask, 0, subVolCount, 0L);
            }
            int slabWords = slabCount * 256;
            if (colOpaqueSlabs.length < slabWords) {
                colOpaqueSlabs = new long[slabWords];
                colAnySlabs = new long[slabWords];
            } else {
                Arrays.fill(colOpaqueSlabs, 0, slabWords, 0L);
                Arrays.fill(colAnySlabs, 0, slabWords, 0L);
            }
            opaque.reset();
            cutout.reset();
            translucent.reset();
        }
    }

    private static final class LayerBuilder {
        float[] pos = new float[1024 * 3];
        float[] norm = new float[1024 * 3];
        float[] uv = new float[1024 * 2];
        int[] rgba = new int[1024];
        int[] light = new int[1024];
        int[] slice = new int[1024];
        int[] sharedPhys = new int[1024];
        int[] flags = new int[1024];
        long[] quantized8B = new long[1024];
        int[] idx = new int[1536];
        int vCount = 0;
        int iCount = 0;

        void reset() {
            vCount = 0;
            iCount = 0;
        }

        void ensureVerts(int addV, int addI) {
            if (vCount + addV > rgba.length) {
                int nextCap = Math.max(rgba.length * 2, vCount + addV + 256);
                pos = Arrays.copyOf(pos, nextCap * 3);
                norm = Arrays.copyOf(norm, nextCap * 3);
                uv = Arrays.copyOf(uv, nextCap * 2);
                rgba = Arrays.copyOf(rgba, nextCap);
                light = Arrays.copyOf(light, nextCap);
                slice = Arrays.copyOf(slice, nextCap);
                sharedPhys = Arrays.copyOf(sharedPhys, nextCap);
                flags = Arrays.copyOf(flags, nextCap);
                quantized8B = Arrays.copyOf(quantized8B, nextCap);
            }
            if (iCount + addI > idx.length) {
                int nextICap = Math.max(idx.length * 2, iCount + addI + 384);
                idx = Arrays.copyOf(idx, nextICap);
            }
        }

        void emitQuad(
                float x0, float y0, float z0, float u0, float v0,
                float x1, float y1, float z1, float u1, float v1,
                float x2, float y2, float z2, float u2, float v2,
                float x3, float y3, float z3, float u3, float v3,
                float nx, float ny, float nz,
                int packedRgba, int packedLight, int faceSlice, int physSlice, int pbrFlags) {
            ensureVerts(4, 6);
            int faceDir3Bit = (ny > 0.5f) ? 0 : (ny < -0.5f) ? 1 : (nz > 0.5f) ? 2 : (nz < -0.5f) ? 3 : (nx > 0.5f) ? 4 : 5;
            int base = vCount;
            putVert(base, x0, y0, z0, u0, v0, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 1, x1, y1, z1, u1, v1, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 2, x2, y2, z2, u2, v2, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 3, x3, y3, z3, u3, v3, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            vCount += 4;

            idx[iCount++] = base;
            idx[iCount++] = base + 3;
            idx[iCount++] = base + 2;
            idx[iCount++] = base;
            idx[iCount++] = base + 2;
            idx[iCount++] = base + 1;
        }

        private void putVert(int vi, float x, float y, float z, float u, float v,
                             float nx, float ny, float nz, int faceDir3Bit,
                             int packedRgba, int packedLight, int faceSlice, int physSlice, int pbrFlags) {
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
            rgba[vi] = packedRgba;
            light[vi] = packedLight;
            slice[vi] = faceSlice;
            sharedPhys[vi] = physSlice;
            flags[vi] = pbrFlags;
            quantized8B[vi] = packQuantizedVertex8B(x, y, z, faceDir3Bit, faceSlice, packedLight, pbrFlags);
        }

        LayerCpuData snapshot() {
            if (vCount <= 0 || iCount <= 0) {
                return null;
            }
            return new LayerCpuData(
                    Arrays.copyOf(pos, vCount * 3),
                    Arrays.copyOf(norm, vCount * 3),
                    Arrays.copyOf(uv, vCount * 2),
                    Arrays.copyOf(rgba, vCount),
                    Arrays.copyOf(light, vCount),
                    Arrays.copyOf(slice, vCount),
                    Arrays.copyOf(sharedPhys, vCount),
                    Arrays.copyOf(flags, vCount),
                    Arrays.copyOf(quantized8B, vCount),
                    Arrays.copyOf(idx, iCount),
                    vCount,
                    iCount
            );
        }
    }
}
