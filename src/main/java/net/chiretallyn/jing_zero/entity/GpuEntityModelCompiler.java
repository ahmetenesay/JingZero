package net.chiretallyn.jing_zero.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.threading.TbbParallel;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.chiretallyn.jing_zero.world.math.Fp16ModelALU;
import net.minecraft.client.model.geom.ModelPart;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>GpuEntityModelCompiler</h1>
 * Replaces Minecraft's immediate-mode CPU {@link ModelPart} compilation step with a
 * <b>Bake-Once Pure 16-Bit ({@code FP16}) GPU Geometry + Static Bone {@link VulkanBLAS} / {@link VulkanTLAS}</b> pipeline.
 * <p>
 * <h3>How It Works (Zero Manual FBX / Blockbench Export Required):</h3>
 * <ol>
 *   <li><b>Bake-Once ({@link #getOrBakeModelPart(ModelPart)}):</b> When any vanilla or modded {@link ModelPart}
 *       is constructed or first rendered, its {@code List<ModelPart.Cube>} quad geometry is extracted once via
 *       pre-resolved {@link VarHandle}s (zero {@code org.joml} compile-time dependency), scaled by {@code 1/16},
 *       pre-conditioned into the {@code [-1, +1]} unit domain via {@link Fp16ModelALU}, packed into a permanent
 *       16-byte-per-vertex off-heap/VRAM {@code PackedModelVertex16} buffer, and bound to a static per-bone
 *       {@link VulkanBLAS}.</li>
 *   <li><b>Per-Frame Zero-CPU-Vertex Compilation ({@link #compileModelPartGpu}):</b> Intercepts
 *       {@code ModelPart.compile(PoseStack.Pose, VertexConsumer, ...)} via {@code ModelPartGpuMixin}.
 *       Instead of allocating {@code Vector3f}/{@code Vector4f} on the heap and multiplying {@code 24 * N} vertices
 *       on the CPU every frame, it writes a single 64-byte {@code GeometryInstanceRecord} (matching
 *       {@code common.glsl} Set 0, Binding 8) with {@code FP16} bone rotation rows and registers the bone's
 *       static {@link VulkanBLAS} + 3x4 world transform into {@link VulkanTLAS}.</li>
 *   <li><b>Zero-Allocation {@code FP16} Batch Fallback for 2D GUI Entity Dolls:</b> When an entity is rendered
 *       into a legacy 2D UI {@link VertexConsumer} (e.g. inventory player preview), vertices are transformed
 *       directly from the baked {@code FP16} unit buffer using {@link Fp16ModelALU} + Intel oneMKL without
 *       a single {@code Vector3f} or {@code Vector4f} heap allocation.</li>
 * </ol>
 */
public final class GpuEntityModelCompiler {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-GpuEntityCompiler");
    private static final GpuEntityModelCompiler INSTANCE = new GpuEntityModelCompiler();

    public static GpuEntityModelCompiler getInstance() {
        return INSTANCE;
    }

    /** Size in bytes of {@code GeometryInstanceRecord} in {@code common.glsl} (Set 0, Binding 8). */
    public static final int INSTANCE_RECORD_BYTES = 64;
    /**
     * Bit 31 of GeometryInstanceRecord.materialInfo.y marks enchanted objects for 3D RT Emissive Storm-Vortex Glint + GI.
     */
    public static final int INSTANCE_FLAG_ENCHANT_GLINT = 0x80000000;

    /** Maximum active bone/part instances per frame in {@code InstanceGeometrySSBO} (16,384 bones = 1 MB). */
    public static final int MAX_FRAME_BONE_INSTANCES = 16384;

    // Pre-resolved VarHandles for package-private ModelPart$Cube / ModelPart$Polygon / ModelPart$Vertex
    private static final VarHandle VH_MODELPART_CUBES;
    private static final VarHandle VH_CUBE_POLYGONS;
    private static final VarHandle VH_POLYGON_VERTICES;
    private static final VarHandle VH_POLYGON_NORMAL;
    private static final VarHandle VH_VERTEX_POS;
    private static final VarHandle VH_VERTEX_U;
    private static final VarHandle VH_VERTEX_V;

    // Wrapper consumer unwrapping handles (VertexMultiConsumer$Double/Multiple, SpriteCoordinateExpander)
    private static final Class<?> CLS_VMC_DOUBLE;
    private static final VarHandle VH_VMC_DOUBLE_FIRST;
    private static final VarHandle VH_VMC_DOUBLE_SECOND;
    private static final Class<?> CLS_VMC_MULTIPLE;
    private static final VarHandle VH_VMC_MULTIPLE_DELEGATES;
    private static final Class<?> CLS_SPRITE_EXPANDER;
    private static final VarHandle VH_SPRITE_EXPANDER_DELEGATE;

    static {
        VarHandle vhCubes = null;
        VarHandle vhPolygons = null;
        VarHandle vhVertices = null;
        VarHandle vhNormal = null;
        VarHandle vhPos = null;
        VarHandle vhU = null;
        VarHandle vhV = null;
        Class<?> clsVmcDouble = null;
        VarHandle vhVmcFirst = null;
        VarHandle vhVmcSecond = null;
        Class<?> clsVmcMulti = null;
        VarHandle vhVmcDelegates = null;
        Class<?> clsSpriteExp = null;
        VarHandle vhSpriteDel = null;
        try {
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(ModelPart.class, MethodHandles.lookup());
            Class<?> cubeCls = Class.forName("net.minecraft.client.model.geom.ModelPart$Cube");
            Class<?> polyCls = Class.forName("net.minecraft.client.model.geom.ModelPart$Polygon");
            Class<?> vertCls = Class.forName("net.minecraft.client.model.geom.ModelPart$Vertex");
            Class<?> vec3Cls = Class.forName("org.joml.Vector3f");

            vhCubes = findVarHandleWithFallback(lookup, ModelPart.class, List.class, "cubes", "f_104212_");
            vhPolygons = findVarHandleWithFallback(lookup, cubeCls, polyCls.arrayType(), "polygons", "f_104341_");
            vhVertices = findVarHandleWithFallback(lookup, polyCls, vertCls.arrayType(), "vertices", "f_104359_");
            vhNormal = findVarHandleWithFallback(lookup, polyCls, vec3Cls, "normal", "f_104360_");
            vhPos = findVarHandleWithFallback(lookup, vertCls, vec3Cls, "pos", "f_104371_");
            vhU = findVarHandleWithFallback(lookup, vertCls, float.class, "u", "f_104372_");
            vhV = findVarHandleWithFallback(lookup, vertCls, float.class, "v", "f_104373_");
        } catch (Throwable t) {
            LOGGER.warn("[GpuEntityModelCompiler] VarHandle resolution warning (fallback active): {}", t.getMessage());
        }
        try {
            clsVmcDouble = Class.forName("com.mojang.blaze3d.vertex.VertexMultiConsumer$Double");
            vhVmcFirst = resolveAnyVarHandle(clsVmcDouble, VertexConsumer.class, "first", "f_86170_");
            vhVmcSecond = resolveAnyVarHandle(clsVmcDouble, VertexConsumer.class, "second", "f_86171_");
        } catch (Throwable ignored) {
        }
        try {
            clsVmcMulti = Class.forName("com.mojang.blaze3d.vertex.VertexMultiConsumer$Multiple");
            vhVmcDelegates = resolveAnyVarHandle(clsVmcMulti, VertexConsumer[].class, "delegates", "f_167060_");
        } catch (Throwable ignored) {
        }
        try {
            clsSpriteExp = Class.forName("net.minecraft.client.renderer.SpriteCoordinateExpander");
            vhSpriteDel = resolveAnyVarHandle(clsSpriteExp, VertexConsumer.class, "delegate", "f_110796_");
        } catch (Throwable ignored) {
        }
        VH_MODELPART_CUBES  = vhCubes;
        VH_CUBE_POLYGONS    = vhPolygons;
        VH_POLYGON_VERTICES = vhVertices;
        VH_POLYGON_NORMAL   = vhNormal;
        VH_VERTEX_POS       = vhPos;
        VH_VERTEX_U         = vhU;
        VH_VERTEX_V         = vhV;
        CLS_VMC_DOUBLE = clsVmcDouble;
        VH_VMC_DOUBLE_FIRST = vhVmcFirst;
        VH_VMC_DOUBLE_SECOND = vhVmcSecond;
        CLS_VMC_MULTIPLE = clsVmcMulti;
        VH_VMC_MULTIPLE_DELEGATES = vhVmcDelegates;
        CLS_SPRITE_EXPANDER = clsSpriteExp;
        VH_SPRITE_EXPANDER_DELEGATE = vhSpriteDel;
    }

    private static VarHandle resolveAnyVarHandle(Class<?> owner, Class<?> type, String... names) {
        try {
            MethodHandles.Lookup priv = MethodHandles.privateLookupIn(owner, MethodHandles.lookup());
            for (String n : names) {
                try {
                    return priv.findVarHandle(owner, n, type);
                } catch (NoSuchFieldException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        for (String n : names) {
            try {
                java.lang.reflect.Field f = owner.getDeclaredField(n);
                f.setAccessible(true);
                return MethodHandles.lookup().unreflectVarHandle(f);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static VarHandle findVarHandleWithFallback(
            MethodHandles.Lookup lookup, Class<?> owner, Class<?> type, String mojangName, String srgName)
            throws NoSuchFieldException, IllegalAccessException {
        try {
            return lookup.findVarHandle(owner, mojangName, type);
        } catch (NoSuchFieldException ignored) {
            return lookup.findVarHandle(owner, srgName, type);
        }
    }

    private final Map<ModelPart, BakedModelPart16> bakedPartsCache =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final Map<net.minecraft.client.resources.model.BakedModel, BakedModelPart16> bakedItemModelsCache =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final Map<net.minecraft.client.resources.model.BakedModel, VulkanPbrMaterialManager.PbrMaterialBinding> bakedItemPbrBindings =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final java.util.Set<net.minecraft.client.resources.model.BakedModel> watertightItemModels =
            Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private volatile int activeBakedItemMipLevel = Item2DMeshExtractor.resolveActiveBaseMipLevel();

    private static String resolveItemKtx2Key(
            net.minecraft.client.resources.model.BakedModel model,
            net.minecraft.world.item.ItemStack stack) {
        try {
            if (model != null && model.getParticleIcon() != null && model.getParticleIcon().contents() != null) {
                var loc = model.getParticleIcon().contents().name();
                if (loc != null) {
                    String path = loc.getPath();
                    if (path.startsWith("item/")) {
                        String name = path.substring("item/".length());
                        // Explicit variant sprite (e.g. bow_pulling_1, crossbow_arrow, compass_12):
                        // return exact sprite name and do NOT fall back to base item registry name!
                        return name.isEmpty() ? null : name;
                    }
                    // Block-derived or non-item sprite (e.g. block/torch) -> do not substitute unrelated item KTX2
                    return null;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            if (stack != null && !stack.isEmpty()) {
                var key = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
                if (key != null && !key.getPath().isEmpty()) {
                    return key.getPath();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
    private final float[] frameInvViewMat = new float[]{
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1
    };
    private final AtomicInteger nextPartId = new AtomicInteger(1);
    private final AtomicInteger frameInstanceCursor = new AtomicInteger(0);
    private final AtomicLong totalBakedVertices = new AtomicLong(0L);
    private final AtomicLong totalGpuBoneSubmissions = new AtomicLong(0L);
    private final AtomicLong diagSkippedNoBlas = new AtomicLong(0L);
    private final AtomicLong diagSkippedNoTex = new AtomicLong(0L);
    private volatile long diagLastLogMs = 0L;

    // Off-heap frame InstanceGeometrySSBO (MAX_FRAME_BONE_INSTANCES * 64 bytes = 1 MB)
    private final MemorySegment instanceGeometrySsbo;

    // When true, skips legacy CPU VertexConsumer emission completely (Pure GPU HWRT mode)
    private volatile boolean gpuDirectExclusiveMode = false;
    private volatile VulkanTLAS activeFrameTlas = null;
    private volatile boolean worldRecordingActive = false;
    private volatile boolean viewmodelRecordingActive = false;
    private volatile double frameCamX = 0.0;
    private volatile double frameCamY = 0.0;
    private volatile double frameCamZ = 0.0;
    private final ThreadLocal<VulkanPbrMaterialManager.PbrMaterialBinding> activeEntityPbrOverride =
            new ThreadLocal<>();
    private final Map<VertexConsumer, Integer> consumerTextureMap =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final Map<VertexConsumer, VulkanPbrMaterialManager.PbrMaterialBinding> consumerPbrMap =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final ThreadLocal<Integer> activeEntityTextureId = new ThreadLocal<>();

    public void bindConsumerTexture(VertexConsumer consumer, int texId) {
        if (consumer == null || texId <= 0) {
            return;
        }
        consumerTextureMap.put(consumer, texId);
        activeEntityTextureId.set(texId);
    }

    public void bindConsumerPbr(VertexConsumer consumer, VulkanPbrMaterialManager.PbrMaterialBinding binding) {
        if (consumer == null) {
            return;
        }
        if (binding == null || !binding.has5ChannelArray()) {
            consumerPbrMap.remove(consumer);
            return;
        }
        consumerPbrMap.put(consumer, binding);
    }

    public void clearConsumerPbr(VertexConsumer consumer) {
        if (consumer != null) {
            consumerPbrMap.remove(consumer);
        }
    }

    private static boolean needsGpuRebake(BakedModelPart16 existing) {
        if (existing == null) return true;
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return false;
        }
        VulkanBLAS blas = existing.getStaticBoneBlas();
        return blas == null || blas.isDestroyed()
                || (blas.isBuilt() && blas.getDeviceAddress() == 0L)
                || (!blas.isBuilt() && !blas.isPendingGpuBuild());
    }

    /**
     * Composes the 3x4 row-major Vulkan TLAS instance transform that maps the bone's
     * {@code [-1, +1]} unit-domain {@link VulkanBLAS} directly into World/Camera space:
     * {@code P_world = M_pose * (Center + halfExtent * P_unit)}.
     */
    public static float[] buildBoneTlasTransform3x4(BakedModelPart16 baked, float[] mat4) {
        return buildBoneTlasTransform3x4Inflated(baked, mat4, 1.0f);
    }

    /**
     * Composes the 3x4 row-major Vulkan TLAS instance transform with optional outward scale inflation
     * about the bone's local center ({@code scaleInflation > 1.0f}) to eliminate coplanar TLAS Z-fighting
     * on entity cutout overlay layers (Warden bioluminescence/heart, Iron Golem crackiness, eyes).
     */
    public static float[] buildBoneTlasTransform3x4Inflated(BakedModelPart16 baked, float[] mat4, float scaleInflation) {
        float s = baked.getHalfExtent() * Math.max(0.5f, scaleInflation);
        float cx = baked.getCenterX();
        float cy = baked.getCenterY();
        float cz = baked.getCenterZ();

        // JOML column-major mat4 layout from MklMath.extractMatrix4x4:
        //   col0 = mat4[0..3], col1 = mat4[4..7], col2 = mat4[8..11], col3 = mat4[12..15]
        float m00 = mat4[0], m01 = mat4[4], m02 = mat4[8],  m03 = mat4[12];
        float m10 = mat4[1], m11 = mat4[5], m12 = mat4[9],  m13 = mat4[13];
        float m20 = mat4[2], m21 = mat4[6], m22 = mat4[10], m23 = mat4[14];

        return new float[]{
                m00 * s, m01 * s, m02 * s, m00 * cx + m01 * cy + m02 * cz + m03,
                m10 * s, m11 * s, m12 * s, m10 * cx + m11 * cy + m12 * cz + m13,
                m20 * s, m21 * s, m22 * s, m20 * cx + m21 * cy + m22 * cz + m23
        };
    }

    public VulkanPbrMaterialManager.PbrMaterialBinding resolveConsumerPbr(VertexConsumer consumer) {
        VulkanPbrMaterialManager.PbrMaterialBinding explicit = activeEntityPbrOverride.get();
        if (explicit != null && explicit.has5ChannelArray()) {
            return explicit;
        }
        return resolveConsumerPbrRecursive(consumer, 0);
    }

    public void setActiveEntityPbrOverride(VulkanPbrMaterialManager.PbrMaterialBinding binding) {
        if (binding == null) {
            activeEntityPbrOverride.remove();
        } else {
            activeEntityPbrOverride.set(binding);
        }
    }

    public void clearActiveEntityPbrOverride() {
        activeEntityPbrOverride.remove();
    }

    /**
     * Resets the per-frame bone instance cursor at the start of a render frame.
     */
    public void beginFrame(VulkanTLAS frameTlas) {
        beginFrame(frameTlas, 0.0, 0.0, 0.0, null);
    }

    private final Arena compilerArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();

    private GpuEntityModelCompiler() {
        this.instanceGeometrySsbo = compilerArena.allocate(
                (long) MAX_FRAME_BONE_INSTANCES * INSTANCE_RECORD_BYTES, 16L);
    }

    public void beginFrame(VulkanTLAS frameTlas, double camX, double camY, double camZ, float[] invViewMat4) {
        this.frameInstanceCursor.set(0);
        this.activeFrameTlas = frameTlas;
        this.frameCamX = camX;
        this.frameCamY = camY;
        this.frameCamZ = camZ;
        if (invViewMat4 != null && invViewMat4.length >= 16) {
            System.arraycopy(invViewMat4, 0, this.frameInvViewMat, 0, 16);
        }
        this.worldRecordingActive = (frameTlas != null);
        this.viewmodelRecordingActive = false;
    }

    public void endFrame() {
        this.worldRecordingActive = false;
        this.viewmodelRecordingActive = false;
        this.activeEntityTextureId.remove();
        this.consumerTextureMap.clear();
        this.consumerPbrMap.clear();
    }

    public void setWorldRecording(boolean active) {
        this.worldRecordingActive = active;
    }

    public void setViewmodelRecording(boolean active) {
        this.viewmodelRecordingActive = active;
    }

    public boolean isWorldOrViewmodelActive() {
        return activeFrameTlas != null && (worldRecordingActive || viewmodelRecordingActive);
    }

    public void copyRecordToGpuSsbo(int slot, MemorySegment dstSsbo, long dstOffset) {
        if (slot < 0 || slot >= MAX_FRAME_BONE_INSTANCES) return;
        MemorySegment.copy(instanceGeometrySsbo, (long) slot * INSTANCE_RECORD_BYTES, dstSsbo, dstOffset, INSTANCE_RECORD_BYTES);
    }

    /**
     * Bakes raw 32-bit model arrays into a pure 16-bit {@code [-1, +1]} unit-domain {@link BakedModelPart16}
     * with off-heap {@code PackedModelVertex16} buffer and static {@link VulkanBLAS}.
     */
    public BakedModelPart16 bakeRawGeometryToFp16(
            float[] posX, float[] posY, float[] posZ,
            float[] normX, float[] normY, float[] normZ,
            float[] uArr, float[] vArr,
            int[] indices,
            int vertexCount, int indexCount) {

        if (vertexCount <= 0 || indexCount <= 0) return null;

        // 1. Compute tight local bounding center and halfExtent via Java Vector API SIMD
        float[] bounds = new float[6];
        net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.computeAabbBounds(posX, posY, posZ, vertexCount, bounds);
        float minX = bounds[0], minY = bounds[1], minZ = bounds[2];
        float maxX = bounds[3], maxY = bounds[4], maxZ = bounds[5];

        float centerX = (minX + maxX) * 0.5f;
        float centerY = (minY + maxY) * 0.5f;
        float centerZ = (minZ + maxZ) * 0.5f;
        float spanX = (maxX - minX) * 0.5f;
        float spanY = (maxY - minY) * 0.5f;
        float spanZ = (maxZ - minZ) * 0.5f;
        // Align halfExtent to next power-of-two dyadic multiple (>= 1/16) for 0-ULP mantissa preservation
        float rawHalfExtent = Math.max(0.0625f, Math.max(spanX, Math.max(spanY, spanZ)));
        int exp = Math.getExponent(rawHalfExtent);
        float pow2 = Math.scalb(1.0f, exp);
        float halfExtent = (rawHalfExtent > pow2) ? Math.scalb(1.0f, exp + 1) : pow2;
        float invHalfExtent = 1.0f / halfExtent;

        // 2. Strip excess 32-bit bits and pack into pure 16-bit [-1, +1] unit domain via Fp16ModelALU
        short[] unitPosX16  = new short[vertexCount];
        short[] unitPosY16  = new short[vertexCount];
        short[] unitPosZ16  = new short[vertexCount];
        short[] unitNormX16 = new short[vertexCount];
        short[] unitNormY16 = new short[vertexCount];
        short[] unitNormZ16 = new short[vertexCount];
        short[] uvU16       = new short[vertexCount];
        short[] uvV16       = new short[vertexCount];

        Fp16ModelALU.stripAndPackUnitFp16Batch(
                posX, posY, posZ,
                centerX, centerY, centerZ,
                invHalfExtent, 0.0f,
                unitPosX16, unitPosY16, unitPosZ16,
                vertexCount);

        Fp16ModelALU.stripAndPackUnitFp16Batch(
                normX, normY, normZ,
                0.0f, 0.0f, 0.0f,
                1.0f, 0.0f,
                unitNormX16, unitNormY16, unitNormZ16,
                vertexCount);
        // Re-normalize normals on S^2 manifold strictly in 16-bit FP16 ALU
        Fp16ModelALU.fp16RenormalizeUnitVec3Batch(unitNormX16, unitNormY16, unitNormZ16, vertexCount);

        for (int i = 0; i < vertexCount; i++) {
            uvU16[i] = Fp16ModelALU.stripAndPackUnitFp16(uArr[i], 0.0f, 1.0f);
            uvV16[i] = Fp16ModelALU.stripAndPackUnitFp16(vArr[i], 0.0f, 1.0f);
        }

        // 3. Allocate permanent 16-byte-per-vertex off-heap PackedModelVertex16 buffer & index buffer
        //    Layout in common.glsl:
        //      posAndScale:  f16vec4(unitX, unitY, unitZ, uvU16)
        //      normalAndUv:  f16vec4(normX, normY, normZ, uvV16)
        MemorySegment vertexBuf16 = compilerArena.allocate((long) vertexCount * 16L, 16L);
        Fp16ModelALU.packToNativeVulkanVertex16Buffer(
                unitPosX16, unitPosY16, unitPosZ16, Float.floatToFloat16(halfExtent),
                unitNormX16, unitNormY16, unitNormZ16,
                uvU16, uvV16,
                vertexBuf16, vertexCount);

        MemorySegment indexBuf32 = compilerArena.allocate((long) indexCount * 4L, 4L);
        MemorySegment.copy(indices, 0, indexBuf32, ValueLayout.JAVA_INT, 0L, indexCount);

        // Build unit-space FP32 position buffer for Vulkan RT BLAS (VK_FORMAT_R32G32B32_SFLOAT, stride=12)
        MemorySegment posFloat32 = compilerArena.allocate((long) vertexCount * 12L, 4L);
        for (int i = 0; i < vertexCount; i++) {
            long pOff = (long) i * 12L;
            posFloat32.set(ValueLayout.JAVA_FLOAT, pOff, Float.float16ToFloat(unitPosX16[i]));
            posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 4L, Float.float16ToFloat(unitPosY16[i]));
            posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 8L, Float.float16ToFloat(unitPosZ16[i]));
        }

        // 4. Build Static Per-Bone VulkanBLAS in GPU VRAM (Zero BLAS Rebuild when bone rotates/moves!)
        MemorySegment vkDevice = VulkanContext.getInstance().isInitialized()
                ? VulkanContext.getInstance().getDevice()
                : MemorySegment.ofAddress(0x1L); // Safe non-null handle for offline/unit verification
        VulkanBLAS boneBlas = new VulkanBLAS(vkDevice);
        boneBlas.buildEntityMeshFromHost(
                posFloat32,
                vertexBuf16,
                vertexCount,
                indexBuf32,
                indexCount / 3);

        int partId = nextPartId.getAndIncrement();
        totalBakedVertices.addAndGet(vertexCount);

        return new BakedModelPart16(
                partId,
                vertexCount,
                indexCount,
                centerX, centerY, centerZ,
                halfExtent,
                unitPosX16, unitPosY16, unitPosZ16,
                unitNormX16, unitNormY16, unitNormZ16,
                uvU16, uvV16,
                uArr.clone(), vArr.clone(),
                vertexBuf16,
                indexBuf32,
                boneBlas
        );
    }

    public VulkanTLAS getActiveFrameTlas() {
        return activeFrameTlas;
    }

    public void setGpuDirectExclusiveMode(boolean exclusive) {
        this.gpuDirectExclusiveMode = exclusive;
    }

    public boolean isGpuDirectExclusiveMode() {
        return gpuDirectExclusiveMode;
    }

    private VulkanPbrMaterialManager.PbrMaterialBinding resolveConsumerPbrRecursive(VertexConsumer consumer, int depth) {
        if (consumer == null || depth > 4) {
            return null;
        }
        VulkanPbrMaterialManager.PbrMaterialBinding mapped = consumerPbrMap.get(consumer);
        if (mapped != null && mapped.has5ChannelArray()) {
            return mapped;
        }
        try {
            if (CLS_VMC_DOUBLE != null && CLS_VMC_DOUBLE.isInstance(consumer)) {
                // Check second before first because ItemRenderer.getFoilBuffer wraps (glint, base)
                if (VH_VMC_DOUBLE_SECOND != null) {
                    VertexConsumer second = (VertexConsumer) VH_VMC_DOUBLE_SECOND.get(consumer);
                    VulkanPbrMaterialManager.PbrMaterialBinding b = resolveConsumerPbrRecursive(second, depth + 1);
                    if (b != null) return b;
                }
                if (VH_VMC_DOUBLE_FIRST != null) {
                    VertexConsumer first = (VertexConsumer) VH_VMC_DOUBLE_FIRST.get(consumer);
                    VulkanPbrMaterialManager.PbrMaterialBinding b = resolveConsumerPbrRecursive(first, depth + 1);
                    if (b != null) return b;
                }
            } else if (CLS_VMC_MULTIPLE != null && CLS_VMC_MULTIPLE.isInstance(consumer) && VH_VMC_MULTIPLE_DELEGATES != null) {
                VertexConsumer[] dels = (VertexConsumer[]) VH_VMC_MULTIPLE_DELEGATES.get(consumer);
                if (dels != null) {
                    for (int i = dels.length - 1; i >= 0; i--) {
                        VulkanPbrMaterialManager.PbrMaterialBinding b = resolveConsumerPbrRecursive(dels[i], depth + 1);
                        if (b != null) return b;
                    }
                }
            } else if (CLS_SPRITE_EXPANDER != null && CLS_SPRITE_EXPANDER.isInstance(consumer) && VH_SPRITE_EXPANDER_DELEGATE != null) {
                VertexConsumer del = (VertexConsumer) VH_SPRITE_EXPANDER_DELEGATE.get(consumer);
                return resolveConsumerPbrRecursive(del, depth + 1);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public int resolveConsumerTexture(VertexConsumer consumer) {
        int resolved = resolveConsumerTextureRecursive(consumer, 0);
        if (resolved > 0) {
            return resolved;
        }
        Integer active = activeEntityTextureId.get();
        return (active != null && active > 0) ? active : 0;
    }

    @SuppressWarnings("unchecked")
    private BakedModelPart16 bakeModelPartInternal(ModelPart part) {
        if (VH_MODELPART_CUBES == null) return null;
        try {
            List<ModelPart.Cube> cubes = (List<ModelPart.Cube>) VH_MODELPART_CUBES.get(part);
            if (cubes == null || cubes.isEmpty()) {
                return null;
            }

            // Count total polygons across all cubes in this ModelPart
            int totalPolygons = 0;
            for (int c = 0; c < cubes.size(); c++) {
                Object[] polys = (Object[]) VH_CUBE_POLYGONS.get(cubes.get(c));
                if (polys != null) {
                    totalPolygons += polys.length;
                }
            }
            if (totalPolygons == 0) {
                return null;
            }

            int vertexCount = totalPolygons * 4;
            int indexCount  = totalPolygons * 6;

            float[] posX = new float[vertexCount];
            float[] posY = new float[vertexCount];
            float[] posZ = new float[vertexCount];
            float[] normX = new float[vertexCount];
            float[] normY = new float[vertexCount];
            float[] normZ = new float[vertexCount];
            float[] uArr = new float[vertexCount];
            float[] vArr = new float[vertexCount];
            int[] indices = new int[indexCount];

            int vCursor = 0;
            int iCursor = 0;

            for (int c = 0; c < cubes.size(); c++) {
                Object[] polys = (Object[]) VH_CUBE_POLYGONS.get(cubes.get(c));
                if (polys == null) continue;

                for (int p = 0; p < polys.length; p++) {
                    Object poly = polys[p];
                    Object[] verts = (Object[]) VH_POLYGON_VERTICES.get(poly);
                    if (verts == null || verts.length < 4) continue;

                    Object normVec = VH_POLYGON_NORMAL.get(poly);
                    float[] n3 = MklMath.extractVector3(normVec);

                    int baseVertex = vCursor;
                    for (int vi = 0; vi < 4; vi++) {
                        Object vert = verts[vi];
                        Object posVec = VH_VERTEX_POS.get(vert);
                        float[] p3 = MklMath.extractVector3(posVec);

                        // Scale by 1/16 (matching ModelPart$Cube.compile's / 16.0f dyadic grid)
                        posX[vCursor] = p3[0] * 0.0625f;
                        posY[vCursor] = p3[1] * 0.0625f;
                        posZ[vCursor] = p3[2] * 0.0625f;
                        normX[vCursor] = n3[0];
                        normY[vCursor] = n3[1];
                        normZ[vCursor] = n3[2];
                        uArr[vCursor] = (float) VH_VERTEX_U.get(vert);
                        vArr[vCursor] = (float) VH_VERTEX_V.get(vert);
                        vCursor++;
                    }

                    // Triangulate quad (0, 1, 2) and (0, 2, 3)
                    indices[iCursor++] = baseVertex;
                    indices[iCursor++] = baseVertex + 1;
                    indices[iCursor++] = baseVertex + 2;
                    indices[iCursor++] = baseVertex;
                    indices[iCursor++] = baseVertex + 2;
                    indices[iCursor++] = baseVertex + 3;
                }
            }

            return bakeRawGeometryToFp16(posX, posY, posZ, normX, normY, normZ, uArr, vArr, indices, vCursor, iCursor);
        } catch (Throwable t) {
            LOGGER.warn("[GpuEntityModelCompiler] Failed baking ModelPart: {}", t.getMessage());
            return null;
        }
    }

    private int resolveConsumerTextureRecursive(VertexConsumer consumer, int depth) {
        if (consumer == null || depth > 4) {
            return 0;
        }
        Integer mapped = consumerTextureMap.get(consumer);
        if (mapped != null && mapped > 0) {
            return mapped;
        }
        try {
            if (CLS_VMC_DOUBLE != null && CLS_VMC_DOUBLE.isInstance(consumer)) {
                if (VH_VMC_DOUBLE_SECOND != null) {
                    int t = resolveConsumerTextureRecursive((VertexConsumer) VH_VMC_DOUBLE_SECOND.get(consumer), depth + 1);
                    if (t > 0) return t;
                }
                if (VH_VMC_DOUBLE_FIRST != null) {
                    int t = resolveConsumerTextureRecursive((VertexConsumer) VH_VMC_DOUBLE_FIRST.get(consumer), depth + 1);
                    if (t > 0) return t;
                }
            } else if (CLS_VMC_MULTIPLE != null && CLS_VMC_MULTIPLE.isInstance(consumer) && VH_VMC_MULTIPLE_DELEGATES != null) {
                VertexConsumer[] dels = (VertexConsumer[]) VH_VMC_MULTIPLE_DELEGATES.get(consumer);
                if (dels != null) {
                    for (int i = dels.length - 1; i >= 0; i--) {
                        int t = resolveConsumerTextureRecursive(dels[i], depth + 1);
                        if (t > 0) return t;
                    }
                }
            } else if (CLS_SPRITE_EXPANDER != null && CLS_SPRITE_EXPANDER.isInstance(consumer) && VH_SPRITE_EXPANDER_DELEGATE != null) {
                return resolveConsumerTextureRecursive((VertexConsumer) VH_SPRITE_EXPANDER_DELEGATE.get(consumer), depth + 1);
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /**
     * Records a dynamic world-space {@link VulkanBLAS} (e.g. BEPU volumetric cloth banners &amp; capes)
     * directly into {@code InstanceGeometrySSBO} with identity bone rotation, bindless texture ID,
     * packed Minecraft lightmap, and RGB dye tint.
     */
    public int recordRawWorldEntityBlas(
            VulkanBLAS blas,
            int textureSliceOrId,
            int pbrFlags,
            int packedLight,
            float red, float green, float blue, float alpha) {
        if (blas == null || !blas.isBuilt() || blas.getPackedVertexBufferAddress() == 0L) {
            return -1;
        }
        int slot = frameInstanceCursor.getAndIncrement();
        if (slot >= MAX_FRAME_BONE_INSTANCES) {
            slot = slot % MAX_FRAME_BONE_INSTANCES;
        }
        long baseOffset = (long) slot * INSTANCE_RECORD_BYTES;
        short one16 = Float.floatToFloat16(1.0f);

        instanceGeometrySsbo.set(ValueLayout.JAVA_LONG, baseOffset, blas.getPackedVertexBufferAddress());
        instanceGeometrySsbo.set(ValueLayout.JAVA_LONG, baseOffset + 8L, blas.getIndexBufferAddress());
        instanceGeometrySsbo.set(ValueLayout.JAVA_LONG, baseOffset + 16L, 0L);
        instanceGeometrySsbo.set(ValueLayout.JAVA_LONG, baseOffset + 24L, 0L);
        instanceGeometrySsbo.set(ValueLayout.JAVA_LONG, baseOffset + 32L, 0L);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 16L, one16);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 26L, one16);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 36L, one16);

        short sSlice = (short) Math.max(0, textureSliceOrId);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 40L, sSlice);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 42L, sSlice);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 44L, sSlice);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 46L, sSlice);

        int packedTopBottom = (Math.max(0, textureSliceOrId) & 0xFFFF) | ((Math.max(0, textureSliceOrId) & 0xFFFF) << 16);
        int block8 = Math.min(240, ((packedLight >>> 4) & 0xF) * 16);
        int sky8 = Math.min(240, ((packedLight >>> 20) & 0xF) * 16);
        int packedLight16 = (block8 & 0xFF) | ((sky8 & 0xFF) << 8);
        int r8 = Math.clamp((int) (red * 255.0f + 0.5f), 0, 255);
        int g8 = Math.clamp((int) (green * 255.0f + 0.5f), 0, 255);
        int b8 = Math.clamp((int) (blue * 255.0f + 0.5f), 0, 255);
        int a8 = Math.clamp((int) (alpha * 255.0f + 0.5f), 0, 255);
        int tintRGBA = r8 | (g8 << 8) | (b8 << 16) | (a8 << 24);

        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 48L, packedTopBottom);
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 52L, pbrFlags);
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 56L, packedLight16);
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 60L, tintRGBA);
        totalGpuBoneSubmissions.incrementAndGet();
        return slot;
    }

    /**
     * Submits a pre-baked world-space {@link BakedModelPart16} instance (such as simulated 3D rope/leash segments)
     * directly into the active {@link VulkanTLAS} using a 5-channel KTX2 PBR material.
     */
    public boolean submitWorldPbrMeshInstance(
            BakedModelPart16 baked,
            float[] worldMat4,
            VulkanPbrMaterialManager.PbrMaterialBinding binding,
            int packedLight,
            int packedOverlay,
            float red, float green, float blue, float alpha) {
        VulkanTLAS tlas = this.activeFrameTlas;
        if (tlas == null || !isWorldOrViewmodelActive()
                || baked == null || baked.getStaticBoneBlas() == null || !baked.getStaticBoneBlas().isBuilt()
                || worldMat4 == null || worldMat4.length < 16
                || binding == null || !binding.has5ChannelArray()) {
            return false;
        }
        float[] idNorm3 = new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
        int pbrFlags = binding.packFlagsAndSharedPhysics() | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART;
        int instanceIdx = recordGpuDirectionalBlockInstance(
                baked, worldMat4, idNorm3, binding, packedLight, packedOverlay, red, green, blue, alpha);
        if (instanceIdx < 0) {
            return false;
        }
        long flagOff = (long) instanceIdx * INSTANCE_RECORD_BYTES + 52L;
        int prevFlags = instanceGeometrySsbo.get(ValueLayout.JAVA_INT, flagOff);
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, flagOff, prevFlags | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART);
        float[] transform3x4 = buildBoneTlasTransform3x4(baked, worldMat4);
        tlas.addInstance(
                baked.getStaticBoneBlas(),
                transform3x4,
                tlas.getInstanceCount(),
                0xFF,
                0,
                binding.topSlice(),
                VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                pbrFlags,
                instanceIdx);
        return true;
    }

    private float[] toWorldSpaceMat4(float[] mat4) {
        float[] out = new float[16];
        // Vectorized 4x4 column-major multiply: frameInvViewMat * mat4 + camera origin
        net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.multiplyMat4ColumnMajor(
                this.frameInvViewMat, 0, mat4, 0, out, 0);
        out[12] += (float) frameCamX;
        out[13] += (float) frameCamY;
        out[14] += (float) frameCamZ;
        return out;
    }

    /**
     * Live-invalidates cached 2D item BLASes whenever the user changes the Video Settings
     * {@code baseTextureMipLevel} slider (0=1024px .. 6=16px) so held/dropped/framed 3D item
     * extrusion immediately re-scales to match the active mip resolution.
     */
    public void onBaseTextureMipChanged(int newBaseMipLevel) {
        int clamped = Math.max(0, Math.min(6, newBaseMipLevel));
        if (clamped == this.activeBakedItemMipLevel) {
            return;
        }
        this.activeBakedItemMipLevel = clamped;
        synchronized (bakedItemModelsCache) {
            // Only clear entries from the cache map; VulkanVramCleaner reclaims old BLAS VRAM safely
            // after in-flight GPU frames finish without risking live command-buffer use-after-free.
            bakedItemModelsCache.clear();
            bakedItemPbrBindings.clear();
            watertightItemModels.clear();
        }
    }

    /**
     * Submits a dynamic moving block / BlockEntity model (moving pistons, falling sand/gravel,
     * primed TNT, minecart display blocks) directly into Tier 2 dynamic {@link VulkanTLAS} using
     * its baked FP16 {@link VulkanBLAS} and 5-channel PBR KTX2 binding.
     */
    public void submitBakedBlockStateToTlas(
            net.minecraft.world.level.block.state.BlockState state,
            net.minecraft.client.resources.model.BakedModel model,
            PoseStack poseStack,
            int combinedLight,
            int combinedOverlay) {
        if (state == null || state.isAir() || model == null || poseStack == null || !isWorldOrViewmodelActive()) {
            return;
        }
        net.minecraft.world.item.Item item = state.getBlock().asItem();
        net.minecraft.world.item.ItemStack stack = (item != null && item != net.minecraft.world.item.Items.AIR)
                ? new net.minecraft.world.item.ItemStack(item)
                : net.minecraft.world.item.ItemStack.EMPTY;
        submitBakedItemModelToTlas(model, stack, poseStack, combinedLight, combinedOverlay);
    }

    /**
     * Retrieves or bakes a Minecraft {@link ModelPart} into a pure 16-bit {@link BakedModelPart16} + static {@link VulkanBLAS}.
     */
    public BakedModelPart16 getOrBakeModelPart(ModelPart part) {
        if (part == null) return null;
        BakedModelPart16 existing = bakedPartsCache.get(part);
        if (existing != null && !needsGpuRebake(existing)) {
            return existing;
        }
        synchronized (bakedPartsCache) {
            existing = bakedPartsCache.get(part);
            if (existing != null && !needsGpuRebake(existing)) {
                return existing;
            }
            BakedModelPart16 baked = bakeModelPartInternal(part);
            if (baked != null) {
                bakedPartsCache.put(part, baked);
            }
            return baked;
        }
    }

    /**
     * Bakes and submits a Minecraft {@link net.minecraft.client.resources.model.BakedModel} (held item/block,
     * dropped item, item frame, armor stand equipment) into GPU VRAM {@link VulkanBLAS} + active {@link VulkanTLAS}.
     */
    public boolean submitBakedItemModelToTlas(
            net.minecraft.client.resources.model.BakedModel model,
            net.minecraft.world.item.ItemStack stack,
            PoseStack poseStack,
            int combinedLight,
            int combinedOverlay) {
        VulkanTLAS tlas = this.activeFrameTlas;
        if (model == null || tlas == null || !isWorldOrViewmodelActive() || poseStack == null) {
            return false;
        }
        BakedModelPart16 baked = getOrBakeItemModel(model, stack);
        if (baked == null || baked.getStaticBoneBlas() == null || !baked.getStaticBoneBlas().isBuilt()) {
            return false;
        }

        float[] mat4 = MklMath.extractMatrix4x4ColMajor(poseStack.last().pose());
        float[] worldMat4 = toWorldSpaceMat4(mat4);
        float[] idNorm3 = new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1};

        int blocksAtlasId = 0;
        try {
            blocksAtlasId = net.minecraft.client.Minecraft.getInstance().getModelManager()
                    .getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getId();
        } catch (Throwable ignored) {
        }

        // Use pre-resolved Materialize 5-channel PBR binding if this BakedModel maps onto a known KTX2 block sprite
        var preBinding = bakedItemPbrBindings.get(model);
        boolean isEnchanted = (stack != null && stack.hasFoil());
        int enchantBit = isEnchanted ? INSTANCE_FLAG_ENCHANT_GLINT : 0;

        int instanceIdx;
        int pbrFlags;
        int sbtOffset;
        int instFlags;
        if (preBinding != null && preBinding.has5ChannelArray()) {
            var binding = preBinding;
            boolean isWatertight2D = watertightItemModels.contains(model);
            boolean isFlatSpriteItem = !isWatertight2D
                    && ((stack != null && !(stack.getItem() instanceof net.minecraft.world.item.BlockItem))
                    || !model.isGui3d());
            int extraFlags = VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART
                    | (isFlatSpriteItem ? VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT : 0);
            pbrFlags = binding.packFlagsAndSharedPhysics() | extraFlags;
            // Watertight greedy-extruded 2D items are 100% closed solid manifolds: mark SOLID_OPAQUE
            // so AnyHit NEVER discards FP16 border texels (eliminates transparent item edges completely!)
            boolean isAlphaOrTrans = !isWatertight2D && (isFlatSpriteItem
                    || ((pbrFlags & (VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT | VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT)) != 0));
            if (isWatertight2D) {
                pbrFlags &= ~VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
            }
            boolean isTranslucentOnly = !isWatertight2D && !isFlatSpriteItem
                    && (pbrFlags & VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT) != 0
                    && (pbrFlags & VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT) == 0;
            sbtOffset = isTranslucentOnly ? 4 : (isAlphaOrTrans ? 2 : 0);
            instFlags = isAlphaOrTrans ? VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS : VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE;
            instanceIdx = recordGpuDirectionalBlockInstance(
                    baked, worldMat4, idNorm3, binding, combinedLight, combinedOverlay, 1.0f, 1.0f, 1.0f, 1.0f);
            // Preserve PBR_FLAG_IS_ENTITY_PART (+ INSTANCE_FLAG_ENCHANT_GLINT) and clear cutout on watertight items
            if (instanceIdx >= 0) {
                long flagOff = (long) instanceIdx * INSTANCE_RECORD_BYTES + 52L;
                int prevFlags = instanceGeometrySsbo.get(ValueLayout.JAVA_INT, flagOff);
                int finalFlags = (prevFlags & 0x7FFFFFFF) | extraFlags | enchantBit;
                if (isWatertight2D) {
                    finalFlags &= ~VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
                }
                instanceGeometrySsbo.set(ValueLayout.JAVA_INT, flagOff, finalFlags);
            }
        } else {
            if (blocksAtlasId <= 0 || !VulkanTextureManager.getInstance().hasTexture(blocksAtlasId)) {
                return false;
            }
            boolean isWatertight2D = watertightItemModels.contains(model);
            pbrFlags = VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART
                    | (isWatertight2D ? 0 : VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT);
            sbtOffset = isWatertight2D ? 0 : 2;
            instFlags = isWatertight2D ? VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE : VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS;
            instanceIdx = recordGpuBoneInstance(
                    baked, worldMat4, idNorm3, blocksAtlasId, pbrFlags, combinedLight, combinedOverlay, 1.0f, 1.0f, 1.0f, 1.0f);
            if (instanceIdx >= 0 && isEnchanted) {
                long flagOff = (long) instanceIdx * INSTANCE_RECORD_BYTES + 52L;
                int prevFlags = instanceGeometrySsbo.get(ValueLayout.JAVA_INT, flagOff);
                instanceGeometrySsbo.set(ValueLayout.JAVA_INT, flagOff, prevFlags | enchantBit);
            }
        }

        if (instanceIdx >= 0) {
            float[] transform3x4 = buildBoneTlasTransform3x4(baked, worldMat4);
            tlas.addInstance(
                    baked.getStaticBoneBlas(),
                    transform3x4,
                    tlas.getInstanceCount(),
                    0xFF,
                    sbtOffset,
                    blocksAtlasId,
                    instFlags,
                    pbrFlags,
                    instanceIdx);
            return true;
        }
        return false;
    }

    /**
     * Intercepts {@code ModelPart.compile(PoseStack.Pose, VertexConsumer, int, int, float, float, float, float)}.
     * <p>
     * Populates the GPU {@code InstanceGeometrySSBO} (64-byte {@code GeometryInstanceRecord}) + {@link VulkanTLAS}
     * instance transform, and optionally emits transformed vertices via the zero-allocation {@link Fp16ModelALU}
     * fast path when drawing to a 2D UI {@link VertexConsumer}.
     *
     * @return {@code true} if handled by the GPU/FP16 compiler (caller should cancel vanilla {@code compile()})
     */
    public boolean compileModelPartGpu(
            ModelPart part,
            PoseStack.Pose pose,
            VertexConsumer consumer,
            int packedLight,
            int packedOverlay,
            float red, float green, float blue, float alpha) {

        BakedModelPart16 baked = getOrBakeModelPart(part);
        if (baked == null) {
            return false; // Empty ModelPart (no cubes) -> nothing to draw
        }

        // Extract 4x4 Pose matrix and 3x3 Normal matrix in true GLSL/JOML column-major layout
        float[] mat4 = (pose != null) ? MklMath.extractMatrix4x4ColMajor(pose.pose()) : new float[]{
                1, 0, 0, 0,  0, 1, 0, 0,  0, 0, 1, 0,  0, 0, 0, 1
        };
        float[] norm3 = (pose != null) ? MklMath.extractMatrix3x3ColMajor(pose.normal()) : new float[]{
                1, 0, 0,  0, 1, 0,  0, 0, 1
        };

        // Only register into active World VulkanTLAS when rendering inside world or first-person hand (skip 2D UI dolls)
        boolean submittedToTlas = false;
        VulkanTLAS tlas = this.activeFrameTlas;
        if (tlas != null && isWorldOrViewmodelActive() && baked.getStaticBoneBlas() != null && baked.getStaticBoneBlas().isBuilt()) {
            float[] worldMat4 = toWorldSpaceMat4(mat4);
            // Identity boneRot in SSBO because worldMat4 inside TLAS 3x4 transform already contains bone rotation
            float[] idNorm3 = new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
            VulkanPbrMaterialManager.PbrMaterialBinding pbrOverride = resolveConsumerPbr(consumer);
            if (pbrOverride != null && pbrOverride.has5ChannelArray()) {
                int pbrFlags = pbrOverride.packFlagsAndSharedPhysics() | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART;
                String mKey = pbrOverride.materialKey() != null ? pbrOverride.materialKey() : "";
                boolean isPreInflatedArmor = mKey.contains("wither_armor")
                        || mKey.contains("creeper_armor");
                boolean isEmissiveOverlay = isPreInflatedArmor
                        || mKey.contains("bioluminescent")
                        || mKey.contains("warden_heart")
                        || mKey.contains("_eyes");
                boolean isCutoutOverlay = isEmissiveOverlay
                        || mKey.contains("crackiness")
                        || mKey.contains("overlay")
                        || alpha < 0.99f;
                // Coplanar entity layers (Warden bioluminescence/heart, Iron Golem crackiness, mob eyes)
                // render the EXACT same ModelPart cubes at 0.0 offset over the base body. Inflate slightly
                // (1.006x around bone center) so overlay triangles sit ~2-4mm outside base geometry with
                // ZERO coplanar TLAS Z-fighting or horizontal black striping!
                float overlayScaleInflation = (isCutoutOverlay && !isPreInflatedArmor) ? 1.006f : 1.0f;
                // Use ALPHA_CUTOUT + sbtOffset=2 (HitGroup 2 AnyHit) instead of glass-like TRANSLUCENT refraction
                // so transparent pixels on Warden bioluminescence/heart, Wither/Creeper armor & Iron Golem cracks
                // pass straight through via ignoreIntersectionEXT with zero black boxes & zero refraction ray explosion!
                pbrFlags |= VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
                pbrFlags &= ~VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT;
                if (isEmissiveOverlay) {
                    pbrFlags |= VulkanPbrMaterialManager.PBR_FLAG_EMISSIVE;
                }
                int instanceIdx = recordGpuDirectionalBlockInstance(
                        baked, worldMat4, idNorm3, pbrOverride, packedLight, packedOverlay, red, green, blue, alpha);
                if (instanceIdx >= 0) {
                    long flagOff = (long) instanceIdx * INSTANCE_RECORD_BYTES + 52L;
                    int prevFlags = instanceGeometrySsbo.get(ValueLayout.JAVA_INT, flagOff);
                    int finalFlags = (prevFlags & ~VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT)
                            | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART
                            | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT
                            | (isEmissiveOverlay ? VulkanPbrMaterialManager.PBR_FLAG_EMISSIVE : 0);
                    instanceGeometrySsbo.set(ValueLayout.JAVA_INT, flagOff, finalFlags);
                    float[] transform3x4 = buildBoneTlasTransform3x4Inflated(baked, worldMat4, overlayScaleInflation);
                    tlas.addInstance(
                            baked.getStaticBoneBlas(),
                            transform3x4,
                            tlas.getInstanceCount(),
                            0xFF,
                            2,
                            pbrOverride.topSlice(),
                            VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                            pbrFlags,
                            instanceIdx);
                    submittedToTlas = true;
                }
            } else {
                int bindlessTexId = resolveConsumerTexture(consumer);
                if (bindlessTexId <= 0) {
                    bindlessTexId = VulkanTextureManager.getInstance().getBoundTexture();
                }
                VulkanTextureManager texMgr = VulkanTextureManager.getInstance();
                // Guard: never submit a pitch-black or glint-textured bone into VulkanTLAS!
                if (bindlessTexId > 0 && texMgr.hasTexture(bindlessTexId) && !texMgr.isGlintTexture(bindlessTexId)) {
                    int entityVanillaFlags = VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART
                            | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
                    int instanceIdx = recordGpuBoneInstance(baked, worldMat4, idNorm3, bindlessTexId,
                            entityVanillaFlags,
                            packedLight, packedOverlay, red, green, blue, alpha);
                    if (instanceIdx >= 0) {
                        float[] transform3x4 = buildBoneTlasTransform3x4(baked, worldMat4);
                        tlas.addInstance(
                                baked.getStaticBoneBlas(),
                                transform3x4,
                                tlas.getInstanceCount(),
                                0xFF,
                                2,
                                bindlessTexId,
                                VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                                entityVanillaFlags,
                                instanceIdx);
                        submittedToTlas = true;
                    } else {
                        diagSkippedNoTex.incrementAndGet();
                    }
                } else {
                    diagSkippedNoTex.incrementAndGet();
                }
            }
        } else if (tlas != null && isWorldOrViewmodelActive()) {
            diagSkippedNoBlas.incrementAndGet();
        }
        long nowDiagMs = System.currentTimeMillis();
        if (nowDiagMs - diagLastLogMs > 5000L && (diagSkippedNoBlas.get() > 0L || diagSkippedNoTex.get() > 0L)) {
            diagLastLogMs = nowDiagMs;
            LOGGER.warn("[GpuEntityModelCompiler] Entity TLAS diagnostics (last 5s): submittedTotal={}, skippedNoBlas={}, skippedNoTex={}",
                    totalGpuBoneSubmissions.get(), diagSkippedNoBlas.getAndSet(0L), diagSkippedNoTex.getAndSet(0L));
        }

        // 3. Pure GPU HWRT Exclusive World Submission: once submitted to active HWRT TLAS, NEVER emit
        //    duplicate unshaded 16x Blaze3D vertices on top (eliminates 16x overwrite & Z-fighting horizontal stripes!).
        //    Keep CPU emission strictly for 2D GUI entity dolls or non-RT fallback!
        if (gpuDirectExclusiveMode || consumer == null
                || (submittedToTlas
                && net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isWorldCompositePipelineActive()
                && !net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isComputePtActiveMode())) {
            return true;
        }

        // 4. Hybrid / 2D GUI Entity Preview Mode: emit vertices from baked FP16 unit buffer
        //    with ZERO heap allocations (eliminating vanilla's new Vector3f + new Vector4f per vertex!)
        emitBakedFp16ToConsumerZeroAlloc(baked, mat4, norm3, consumer, packedLight, packedOverlay, red, green, blue, alpha);
        return true;
    }

    /**
     * Writes a 64-byte {@code GeometryInstanceRecord} into the off-heap {@code InstanceGeometrySSBO}
     * using pure 16-bit {@code FP16} rotation rows and pivot offsets.
     */
    public int recordGpuBoneInstance(
            BakedModelPart16 baked,
            float[] mat4,
            float[] norm3,
            int textureSliceOrId,
            int pbrFlags,
            int packedLight,
            int packedOverlay,
            float red, float green, float blue, float alpha) {

        int slot = frameInstanceCursor.getAndIncrement();
        if (slot >= MAX_FRAME_BONE_INSTANCES) {
            slot = slot % MAX_FRAME_BONE_INSTANCES;
        }
        long baseOffset = (long) slot * INSTANCE_RECORD_BYTES;

        // Bytes 0..15: uint64_t vertexBufferBDA, uint64_t indexBufferBDA
        instanceGeometrySsbo.set(ValueLayout.JAVA_LONG, baseOffset, baked.getVertexBufferDeviceAddress());
        instanceGeometrySsbo.set(ValueLayout.JAVA_LONG, baseOffset + 8L, baked.getIndexBufferDeviceAddress());

        // Strip and pack 3x3 normal rotation matrix rows into pure 16-bit FP16 [-1, +1] unit domain
        // JOML column-major Matrix3f extracted by MklMath:
        //   col0 = [0, 1, 2], col1 = [3, 4, 5], col2 = [6, 7, 8]
        short r00 = Fp16ModelALU.stripAndPackUnitFp16(norm3[0], 0.0f, 1.0f);
        short r01 = Fp16ModelALU.stripAndPackUnitFp16(norm3[3], 0.0f, 1.0f);
        short r02 = Fp16ModelALU.stripAndPackUnitFp16(norm3[6], 0.0f, 1.0f);
        short px  = Fp16ModelALU.stripAndPackUnitFp16(baked.getCenterX(), 0.0f, baked.invHalfExtent);

        short r10 = Fp16ModelALU.stripAndPackUnitFp16(norm3[1], 0.0f, 1.0f);
        short r11 = Fp16ModelALU.stripAndPackUnitFp16(norm3[4], 0.0f, 1.0f);
        short r12 = Fp16ModelALU.stripAndPackUnitFp16(norm3[7], 0.0f, 1.0f);
        short py  = Fp16ModelALU.stripAndPackUnitFp16(baked.getCenterY(), 0.0f, baked.invHalfExtent);

        short r20 = Fp16ModelALU.stripAndPackUnitFp16(norm3[2], 0.0f, 1.0f);
        short r21 = Fp16ModelALU.stripAndPackUnitFp16(norm3[5], 0.0f, 1.0f);
        short r22 = Fp16ModelALU.stripAndPackUnitFp16(norm3[8], 0.0f, 1.0f);
        short pz  = Fp16ModelALU.stripAndPackUnitFp16(baked.getCenterZ(), 0.0f, baked.invHalfExtent);

        // Bytes 16..23: f16vec4 boneRotRow0AndPivotX
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 16L, r00);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 18L, r01);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 20L, r02);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 22L, px);

        // Bytes 24..31: f16vec4 boneRotRow1AndPivotY
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 24L, r10);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 26L, r11);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 28L, r12);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 30L, py);

        // Bytes 32..39: f16vec4 boneRotRow2AndPivotZ
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 32L, r20);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 34L, r21);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 36L, r22);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 38L, pz);

        // Bytes 40..47: u16vec4 horizontalFaceSlices16 (North, South, East, West)
        short sSlice = (short) Math.max(0, textureSliceOrId);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 40L, sSlice);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 42L, sSlice);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 44L, sSlice);
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 46L, sSlice);

        // Bytes 48..63: uvec4 materialInfo (x = Top|Bottom, y = pbrFlags|sharedPhysics, z = packedLight|Overlay, w = tintRGBA8)
        int packedTopBottom = (Math.max(0, textureSliceOrId) & 0xFFFF) | ((Math.max(0, textureSliceOrId) & 0xFFFF) << 16);
        // Minecraft packedLight: block = (packedLight >> 4) & 0xF, sky = (packedLight >> 20) & 0xF
        int block8 = Math.min(240, ((packedLight >>> 4) & 0xF) * 16);
        int sky8 = Math.min(240, ((packedLight >>> 20) & 0xF) * 16);
        int packedLight16 = (block8 & 0xFF) | ((sky8 & 0xFF) << 8);
        int overlayV = (packedOverlay >>> 16) & 0xFFFF;
        int packedLightAndOverlay = packedLight16 | ((overlayV & 0xFFFF) << 16);
        int r8 = Math.clamp((int) (red * 255.0f + 0.5f), 0, 255);
        int g8 = Math.clamp((int) (green * 255.0f + 0.5f), 0, 255);
        int b8 = Math.clamp((int) (blue * 255.0f + 0.5f), 0, 255);
        int a8 = Math.clamp((int) (alpha * 255.0f + 0.5f), 0, 255);
        int tintRGBA = r8 | (g8 << 8) | (b8 << 16) | (a8 << 24);

        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 48L, packedTopBottom);
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 52L, pbrFlags);
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 56L, packedLightAndOverlay);
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 60L, tintRGBA);

        totalGpuBoneSubmissions.incrementAndGet();
        return slot;
    }

    /**
     * Immutable GPU-baked representation of a single {@link ModelPart} bone in pure 16-bit {@code FP16} unit space.
     */
    public static final class BakedModelPart16 {
        private final int partId;
        private final int vertexCount;
        private final int indexCount;
        private final int triangleCount;
        private final float centerX;
        private final float centerY;
        private final float centerZ;
        private final float halfExtent;
        private final float invHalfExtent;

        // Pure 16-bit [-1, +1] unit-domain SoA arrays for CPU-side MKL/FP16 ALU batch operations
        private final short[] unitPosX16;
        private final short[] unitPosY16;
        private final short[] unitPosZ16;
        private final short[] unitNormX16;
        private final short[] unitNormY16;
        private final short[] unitNormZ16;
        private final short[] uvU16;
        private final short[] uvV16;
        private final float[] rawU;
        private final float[] rawV;

        // Off-heap 16-byte PackedModelVertex16 buffer & uint32 triangle index buffer for Vulkan BDA + BLAS
        private final MemorySegment vertexBuffer16;
        private final MemorySegment indexBuffer32;
        private final VulkanBLAS staticBoneBlas;

        public BakedModelPart16(
                int partId,
                int vertexCount,
                int indexCount,
                float centerX, float centerY, float centerZ,
                float halfExtent,
                short[] unitPosX16, short[] unitPosY16, short[] unitPosZ16,
                short[] unitNormX16, short[] unitNormY16, short[] unitNormZ16,
                short[] uvU16, short[] uvV16,
                float[] rawU, float[] rawV,
                MemorySegment vertexBuffer16,
                MemorySegment indexBuffer32,
                VulkanBLAS staticBoneBlas) {
            this.partId = partId;
            this.vertexCount = vertexCount;
            this.indexCount = indexCount;
            this.triangleCount = indexCount / 3;
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
            this.halfExtent = Math.max(halfExtent, 1e-4f);
            this.invHalfExtent = 1.0f / this.halfExtent;
            this.unitPosX16 = unitPosX16;
            this.unitPosY16 = unitPosY16;
            this.unitPosZ16 = unitPosZ16;
            this.unitNormX16 = unitNormX16;
            this.unitNormY16 = unitNormY16;
            this.unitNormZ16 = unitNormZ16;
            this.uvU16 = uvU16;
            this.uvV16 = uvV16;
            this.rawU = rawU;
            this.rawV = rawV;
            this.vertexBuffer16 = vertexBuffer16;
            this.indexBuffer32 = indexBuffer32;
            this.staticBoneBlas = staticBoneBlas;
        }

        public int getPartId() { return partId; }
        public int getVertexCount() { return vertexCount; }
        public int getIndexCount() { return indexCount; }
        public int getTriangleCount() { return triangleCount; }
        public float getCenterX() { return centerX; }
        public float getCenterY() { return centerY; }
        public float getCenterZ() { return centerZ; }
        public float getHalfExtent() { return halfExtent; }
        public MemorySegment getVertexBuffer16() { return vertexBuffer16; }
        public MemorySegment getIndexBuffer32() { return indexBuffer32; }
        public VulkanBLAS getStaticBoneBlas() { return staticBoneBlas; }
        public long getVertexBufferDeviceAddress() {
            if (staticBoneBlas != null && staticBoneBlas.getPackedVertexBufferAddress() != 0L) {
                return staticBoneBlas.getPackedVertexBufferAddress();
            }
            return vertexBuffer16 != null ? vertexBuffer16.address() : 0L;
        }
        public long getIndexBufferDeviceAddress() {
            if (staticBoneBlas != null && staticBoneBlas.getIndexBufferAddress() != 0L) {
                return staticBoneBlas.getIndexBufferAddress();
            }
            return indexBuffer32 != null ? indexBuffer32.address() : 0L;
        }
    }

    /**
     * Overload that writes a 6-face directional {@link VulkanPbrMaterialManager.PbrMaterialBinding}
     * ({@code _top, _bottom, _north, _south, _east, _west} + {@code sharedPhysicsSlice}) into {@code InstanceGeometrySSBO}.
     */
    public int recordGpuDirectionalBlockInstance(
            BakedModelPart16 baked,
            float[] mat4,
            float[] norm3,
            VulkanPbrMaterialManager.PbrMaterialBinding materialBinding,
            int packedLight,
            int packedOverlay,
            float red, float green, float blue, float alpha) {

        int slot = recordGpuBoneInstance(
                baked, mat4, norm3,
                materialBinding.topSlice(),
                materialBinding.packFlagsAndSharedPhysics(),
                packedLight, packedOverlay, red, green, blue, alpha);
        long baseOffset = (long) slot * INSTANCE_RECORD_BYTES;

        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 40L, (short) materialBinding.northSlice());
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 42L, (short) materialBinding.southSlice());
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 44L, (short) materialBinding.eastSlice());
        instanceGeometrySsbo.set(ValueLayout.JAVA_SHORT, baseOffset + 46L, (short) materialBinding.westSlice());
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 48L, materialBinding.packTopBottomSlices());
        instanceGeometrySsbo.set(ValueLayout.JAVA_INT, baseOffset + 52L, materialBinding.packFlagsAndSharedPhysics());
        return slot;
    }

    public BakedModelPart16 getOrBakeItemModel(net.minecraft.client.resources.model.BakedModel model, net.minecraft.world.item.ItemStack stack) {
        if (model == null) return null;
        BakedModelPart16 existing = bakedItemModelsCache.get(model);
        if (existing != null && !needsGpuRebake(existing)) return existing;
        synchronized (bakedItemModelsCache) {
            existing = bakedItemModelsCache.get(model);
            if (existing != null && !needsGpuRebake(existing)) return existing;
            BakedModelPart16 baked = bakeItemModelInternal(model, stack);
            if (baked != null) {
                bakedItemModelsCache.put(model, baked);
            }
            return baked;
        }
    }

    private BakedModelPart16 bakeItemModelInternal(net.minecraft.client.resources.model.BakedModel model, net.minecraft.world.item.ItemStack stack) {
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_ENTITY_ITEM, "GpuEntityModelCompiler::bakeItemModel");
        try {
            net.minecraft.util.RandomSource rand = net.minecraft.util.RandomSource.create(42L);
            java.util.ArrayList<net.minecraft.client.renderer.block.model.BakedQuad> allQuads = new java.util.ArrayList<>();
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
                List<net.minecraft.client.renderer.block.model.BakedQuad> q = model.getQuads(null, dir, rand);
                if (q != null && !q.isEmpty()) allQuads.addAll(q);
            }
            List<net.minecraft.client.renderer.block.model.BakedQuad> unculled = model.getQuads(null, null, rand);
            if (unculled != null && !unculled.isEmpty()) allQuads.addAll(unculled);

            // Detect multi-layer or tinted flat items (e.g. potions, leather armor, spawn eggs, tipped arrows)
            // so we NEVER collapse multi-layer models into a single-layer KTX2 silhouette.
            boolean isSingleLayerUntinted = true;
            net.minecraft.client.renderer.texture.TextureAtlasSprite firstSprite = null;
            for (net.minecraft.client.renderer.block.model.BakedQuad q : allQuads) {
                if (q.isTinted()) {
                    isSingleLayerUntinted = false;
                    break;
                }
                var sp = q.getSprite();
                if (sp != null) {
                    if (firstSprite == null) {
                        firstSprite = sp;
                    } else if (firstSprite != sp) {
                        isSingleLayerUntinted = false;
                        break;
                    }
                }
            }

            // 1. Live mip-scaled Watertight 2D Item Extraction strictly for flat 2D models (!model.isGui3d()):
            //    Preserves 3D items (shields, tridents, spyglasses, modded 3D weapons) untouched!
            if (!model.isGui3d() && isSingleLayerUntinted) {
                int activeMip = this.activeBakedItemMipLevel;
                String ktxItemName = resolveItemKtx2Key(model, stack);
                if (ktxItemName != null) {
                    Item2DMeshExtractor.RawItemMesh raw = Item2DMeshExtractor.tryBuildWatertightItemMesh(ktxItemName, activeMip);
                    if (raw != null && raw.vertexCount() > 0 && raw.indexCount() > 0) {
                        var pbrMgr = VulkanPbrMaterialManager.getInstance();
                        VulkanPbrMaterialManager.PbrMaterialBinding itemBind = pbrMgr.resolveMaterial("item/" + ktxItemName, 0);
                        if (!itemBind.has5ChannelArray()) {
                            itemBind = pbrMgr.resolveMaterial(ktxItemName, 0);
                        }
                        if (itemBind.has5ChannelArray()) {
                            bakedItemPbrBindings.put(model, itemBind);
                            watertightItemModels.add(model);
                            return bakeRawGeometryToFp16(
                                    raw.posX(), raw.posY(), raw.posZ(),
                                    raw.normX(), raw.normY(), raw.normZ(),
                                    raw.u(), raw.v(), raw.indices(),
                                    raw.vertexCount(), raw.indexCount());
                        }
                    }
                }

                // 1b. Non-KTX2 flat 2D items (vanilla variants / modded sprites): extract watertight mesh
                //     directly from the sprite's NativeImage at activeMip mapped into its atlas sub-rect!
                try {
                    var sprite = (firstSprite != null) ? firstSprite : model.getParticleIcon();
                    if (sprite != null && sprite.contents() != null) {
                        com.mojang.blaze3d.platform.NativeImage img = sprite.contents().getOriginalImage();
                        int fw = sprite.contents().width();
                        int fh = sprite.contents().height();
                        if (img != null && fw > 0 && fh > 0 && img.getWidth() >= fw && img.getHeight() >= fh) {
                            int[] pixels = new int[fw * fh];
                            for (int y = 0; y < fh; y++) {
                                int row = y * fw;
                                for (int x = 0; x < fw; x++) {
                                    pixels[row + x] = img.getPixelRGBA(x, y);
                                }
                            }
                            var mask = Item2DMeshExtractor.buildSpriteMaskAtMip(
                                    pixels, fw, fh, activeMip, Item2DMeshExtractor.DEFAULT_ALPHA_THRESHOLD);
                            if (mask != null) {
                                float su0, sv0, su1, sv1;
                                if (sprite instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc) {
                                    su0 = acc.jingZero$getRawAtlasU0();
                                    sv0 = acc.jingZero$getRawAtlasV0();
                                    su1 = acc.jingZero$getRawAtlasU1();
                                    sv1 = acc.jingZero$getRawAtlasV1();
                                } else {
                                    su0 = sprite.getU0();
                                    sv0 = sprite.getV0();
                                    su1 = sprite.getU1();
                                    sv1 = sprite.getV1();
                                }
                                Item2DMeshExtractor.RawItemMesh raw = Item2DMeshExtractor.buildWatertightRawMeshInAtlasRect(
                                        mask.solid(), mask.width(), mask.height(),
                                        su0, sv0, su1, sv1);
                                if (raw != null && raw.vertexCount() > 0 && raw.indexCount() > 0) {
                                    watertightItemModels.add(model);
                                    return bakeRawGeometryToFp16(
                                            raw.posX(), raw.posY(), raw.posZ(),
                                            raw.normX(), raw.normY(), raw.normZ(),
                                            raw.u(), raw.v(), raw.indices(),
                                            raw.vertexCount(), raw.indexCount());
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            if (allQuads.isEmpty()) {
                return null;
            }

            int quadCount = allQuads.size();
            int vertexCount = quadCount * 4;
            int indexCount = quadCount * 6;

            float[] posX = new float[vertexCount];
            float[] posY = new float[vertexCount];
            float[] posZ = new float[vertexCount];
            float[] normX = new float[vertexCount];
            float[] normY = new float[vertexCount];
            float[] normZ = new float[vertexCount];
            float[] uArr = new float[vertexCount];
            float[] vArr = new float[vertexCount];
            int[] indices = new int[indexCount];

            int vCur = 0;
            int iCur = 0;
            for (net.minecraft.client.renderer.block.model.BakedQuad quad : allQuads) {
                int[] verts = quad.getVertices();
                if (verts == null || verts.length < 32) continue;
                int stride = verts.length / 4; // Usually 8 ints (32 bytes) per vertex
                net.minecraft.core.Direction face = quad.getDirection();
                float fx = face != null ? face.getStepX() : 0.0f;
                float fy = face != null ? face.getStepY() : 1.0f;
                float fz = face != null ? face.getStepZ() : 0.0f;

                int baseV = vCur;
                float qUMid = 0.0f;
                float qVMid = 0.0f;
                for (int k = 0; k < 4; k++) {
                    int b = k * stride;
                    posX[vCur] = Float.intBitsToFloat(verts[b]);
                    posY[vCur] = Float.intBitsToFloat(verts[b + 1]);
                    posZ[vCur] = Float.intBitsToFloat(verts[b + 2]);
                    float qU = Float.intBitsToFloat(verts[b + 4]);
                    float qV = Float.intBitsToFloat(verts[b + 5]);
                    uArr[vCur] = qU;
                    vArr[vCur] = qV;
                    qUMid += qU;
                    qVMid += qV;
                    int packedN = (stride >= 8) ? verts[b + 7] : 0;
                    if (packedN != 0) {
                        float nx = ((byte) (packedN & 0xFF)) / 127.0f;
                        float ny = ((byte) ((packedN >> 8) & 0xFF)) / 127.0f;
                        float nz = ((byte) ((packedN >> 16) & 0xFF)) / 127.0f;
                        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                        if (len > 1e-4f) {
                            normX[vCur] = nx / len;
                            normY[vCur] = ny / len;
                            normZ[vCur] = nz / len;
                        } else {
                            normX[vCur] = fx;
                            normY[vCur] = fy;
                            normZ[vCur] = fz;
                        }
                    } else {
                        normX[vCur] = fx;
                        normY[vCur] = fy;
                        normZ[vCur] = fz;
                    }
                    vCur++;
                }
                var ktx2Entry = VulkanPbrMaterialManager.getInstance()
                        .resolveAtlasTriangleMaterial(qUMid * 0.25f, qVMid * 0.25f);
                if (ktx2Entry != null && ktx2Entry.binding() != null && ktx2Entry.binding().has5ChannelArray()) {
                    bakedItemPbrBindings.putIfAbsent(model, ktx2Entry.binding());
                    for (int k = 0; k < 4; k++) {
                        int idxV = baseV + k;
                        uArr[idxV] = ktx2Entry.normalizeU(uArr[idxV]);
                        vArr[idxV] = ktx2Entry.normalizeV(vArr[idxV]);
                    }
                }
                indices[iCur++] = baseV;
                indices[iCur++] = baseV + 1;
                indices[iCur++] = baseV + 2;
                indices[iCur++] = baseV;
                indices[iCur++] = baseV + 2;
                indices[iCur++] = baseV + 3;
            }
            if (vCur == 0 || iCur == 0) return null;
            return bakeRawGeometryToFp16(posX, posY, posZ, normX, normY, normZ, uArr, vArr, indices, vCur, iCur);
        } catch (Throwable t) {
            return null;
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_ENTITY_ITEM, profT0, "GpuEntityModelCompiler::bakeItemModel");
        }
    }

    /**
     * Zero-allocation emission from baked 16-bit {@code FP16} vertices to a {@link VertexConsumer}.
     * Eliminates 100% of vanilla {@code ModelPart$Cube.compile}'s {@code new Vector3f} and {@code new Vector4f}
     * heap allocations per vertex.
     */
    private static void emitBakedFp16ToConsumerZeroAlloc(
            BakedModelPart16 baked,
            float[] mat4,
            float[] norm3,
            VertexConsumer consumer,
            int packedLight,
            int packedOverlay,
            float red, float green, float blue, float alpha) {

        float s  = baked.getHalfExtent();
        float cx = baked.getCenterX();
        float cy = baked.getCenterY();
        float cz = baked.getCenterZ();

        float m00 = mat4[0], m01 = mat4[4], m02 = mat4[8],  m03 = mat4[12];
        float m10 = mat4[1], m11 = mat4[5], m12 = mat4[9],  m13 = mat4[13];
        float m20 = mat4[2], m21 = mat4[6], m22 = mat4[10], m23 = mat4[14];

        float n00 = norm3[0], n01 = norm3[3], n02 = norm3[6];
        float n10 = norm3[1], n11 = norm3[4], n12 = norm3[7];
        float n20 = norm3[2], n21 = norm3[5], n22 = norm3[8];

        short[] ux16 = baked.unitPosX16;
        short[] uy16 = baked.unitPosY16;
        short[] uz16 = baked.unitPosZ16;
        short[] nx16 = baked.unitNormX16;
        short[] ny16 = baked.unitNormY16;
        short[] nz16 = baked.unitNormZ16;
        float[] uArr = baked.rawU;
        float[] vArr = baked.rawV;

        int vCount = baked.vertexCount;
        for (int i = 0; i < vCount; i += 4) {
            // Normal is shared across the 4 vertices of each baked polygon
            float lnx = Float.float16ToFloat(nx16[i]);
            float lny = Float.float16ToFloat(ny16[i]);
            float lnz = Float.float16ToFloat(nz16[i]);
            float wnx = n00 * lnx + n01 * lny + n02 * lnz;
            float wny = n10 * lnx + n11 * lny + n12 * lnz;
            float wnz = n20 * lnx + n21 * lny + n22 * lnz;

            for (int k = 0; k < 4; k++) {
                int vi = i + k;
                float lx = cx + Float.float16ToFloat(ux16[vi]) * s;
                float ly = cy + Float.float16ToFloat(uy16[vi]) * s;
                float lz = cz + Float.float16ToFloat(uz16[vi]) * s;

                float wx = m00 * lx + m01 * ly + m02 * lz + m03;
                float wy = m10 * lx + m11 * ly + m12 * lz + m13;
                float wz = m20 * lx + m21 * ly + m22 * lz + m23;

                consumer.vertex(wx, wy, wz, red, green, blue, alpha, uArr[vi], vArr[vi],
                        packedOverlay, packedLight, wnx, wny, wnz);
            }
        }
    }

    /**
     * Batch skeletal bone Euler-angle ({@code xRot, yRot, zRot}) -> Pure 16-bit {@code FP16} 3x3 Rotation Matrix solver
     * accelerated by Intel oneTBB + Intel oneMKL ({@code sinBatch}/{@code cosBatch}) and {@link Fp16ModelALU}.
     *
     * @param xRots     Bone X rotation angles in radians (length >= boneCount)
     * @param yRots     Bone Y rotation angles in radians (length >= boneCount)
     * @param zRots     Bone Z rotation angles in radians (length >= boneCount)
     * @param outMat16  Output flat array of 16-bit {@code FP16} 3x3 rotation matrices ({@code length >= boneCount * 9})
     * @param boneCount Number of bones to solve
     */
    public static void solveSkeletalBoneRotationsBatchFp16(
            float[] xRots, float[] yRots, float[] zRots,
            short[] outMat16, int boneCount) {

        if (xRots == null || yRots == null || zRots == null || outMat16 == null || boneCount <= 0) return;
        int n = Math.min(boneCount, Math.min(xRots.length, Math.min(yRots.length, zRots.length)));
        if (outMat16.length < n * 9) return;

        float[] sx = new float[n];
        float[] cx = new float[n];
        float[] sy = new float[n];
        float[] cy = new float[n];
        float[] sz = new float[n];
        float[] cz = new float[n];

        // Vectorized trig evaluation via Intel oneMKL VML (vsSin / vsCos)
        MklMath.sinBatch(xRots, sx, n);
        MklMath.cosBatch(xRots, cx, n);
        MklMath.sinBatch(yRots, sy, n);
        MklMath.cosBatch(yRots, cy, n);
        MklMath.sinBatch(zRots, sz, n);
        MklMath.cosBatch(zRots, cz, n);

        // Parallel bone matrix assembly & 16-bit S^2 column re-normalization on Intel oneTBB
        if (n >= 64) {
            WorldEngineCoordinator.recordTbbWorldDispatches(1);
            TbbParallel.parallelFor(0, n, idx -> {
                int i = (int) idx;
                float sX = sx[i], cX = cx[i];
                float sY = sy[i], cY = cy[i];
                float sZ = sz[i], cZ = cz[i];

                int base = i * 9;
                outMat16[base] = Fp16ModelALU.stripAndPackUnitFp16(cZ * cY, 0.0f, 1.0f);
                outMat16[base + 1] = Fp16ModelALU.stripAndPackUnitFp16(cZ * sY * sX - sZ * cX, 0.0f, 1.0f);
                outMat16[base + 2] = Fp16ModelALU.stripAndPackUnitFp16(cZ * sY * cX + sZ * sX, 0.0f, 1.0f);
                outMat16[base + 3] = Fp16ModelALU.stripAndPackUnitFp16(sZ * cY, 0.0f, 1.0f);
                outMat16[base + 4] = Fp16ModelALU.stripAndPackUnitFp16(sZ * sY * sX + cZ * cX, 0.0f, 1.0f);
                outMat16[base + 5] = Fp16ModelALU.stripAndPackUnitFp16(sZ * sY * cX - cZ * sX, 0.0f, 1.0f);
                outMat16[base + 6] = Fp16ModelALU.stripAndPackUnitFp16(-sY, 0.0f, 1.0f);
                outMat16[base + 7] = Fp16ModelALU.stripAndPackUnitFp16(cY * sX, 0.0f, 1.0f);
                outMat16[base + 8] = Fp16ModelALU.stripAndPackUnitFp16(cY * cX, 0.0f, 1.0f);
            });
        } else {
            for (int i = 0; i < n; i++) {
                float sX = sx[i], cX = cx[i];
                float sY = sy[i], cY = cy[i];
                float sZ = sz[i], cZ = cz[i];

                int base = i * 9;
                outMat16[base] = Fp16ModelALU.stripAndPackUnitFp16(cZ * cY, 0.0f, 1.0f);
                outMat16[base + 1] = Fp16ModelALU.stripAndPackUnitFp16(cZ * sY * sX - sZ * cX, 0.0f, 1.0f);
                outMat16[base + 2] = Fp16ModelALU.stripAndPackUnitFp16(cZ * sY * cX + sZ * sX, 0.0f, 1.0f);
                outMat16[base + 3] = Fp16ModelALU.stripAndPackUnitFp16(sZ * cY, 0.0f, 1.0f);
                outMat16[base + 4] = Fp16ModelALU.stripAndPackUnitFp16(sZ * sY * sX + cZ * cX, 0.0f, 1.0f);
                outMat16[base + 5] = Fp16ModelALU.stripAndPackUnitFp16(sZ * sY * cX - cZ * sX, 0.0f, 1.0f);
                outMat16[base + 6] = Fp16ModelALU.stripAndPackUnitFp16(-sY, 0.0f, 1.0f);
                outMat16[base + 7] = Fp16ModelALU.stripAndPackUnitFp16(cY * sX, 0.0f, 1.0f);
                outMat16[base + 8] = Fp16ModelALU.stripAndPackUnitFp16(cY * cX, 0.0f, 1.0f);
            }
        }
    }

    public MemorySegment getInstanceGeometrySsbo() {
        return instanceGeometrySsbo;
    }

    public int getFrameInstanceCount() {
        return Math.min(frameInstanceCursor.get(), MAX_FRAME_BONE_INSTANCES);
    }

    public int getBakedPartCount() {
        return nextPartId.get() - 1;
    }

    public long getTotalBakedVertices() {
        return totalBakedVertices.get();
    }

    public long getTotalGpuBoneSubmissions() {
        return totalGpuBoneSubmissions.get();
    }

    /**
     * Releases all cached entity ModelPart &amp; BakedModel VulkanBLAS GPU resources cleanly before VMA teardown.
     */
    public synchronized void destroy() {
        this.activeFrameTlas = null;
        this.worldRecordingActive = false;
        this.viewmodelRecordingActive = false;
        synchronized (bakedPartsCache) {
            for (BakedModelPart16 baked : bakedPartsCache.values()) {
                if (baked != null && baked.getStaticBoneBlas() != null) {
                    try {
                        baked.getStaticBoneBlas().destroy();
                    } catch (Throwable ignored) {
                    }
                }
            }
            bakedPartsCache.clear();
        }
        synchronized (bakedItemModelsCache) {
            for (BakedModelPart16 baked : bakedItemModelsCache.values()) {
                if (baked != null && baked.getStaticBoneBlas() != null) {
                    try {
                        baked.getStaticBoneBlas().destroy();
                    } catch (Throwable ignored) {
                    }
                }
            }
            bakedItemModelsCache.clear();
        }
        bakedItemPbrBindings.clear();
        watertightItemModels.clear();
        consumerTextureMap.clear();
        consumerPbrMap.clear();
    }
}
