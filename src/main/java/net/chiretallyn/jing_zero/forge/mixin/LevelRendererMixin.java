package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.terrain.DIBSS_Culler;
import net.chiretallyn.jing_zero.terrain.TerrainRenderEngine;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;

/**
 * <h1>LevelRendererMixin</h1>
 * Bytecode hook into Minecraft's {@link LevelRenderer} chunk and world rendering pipeline.
 * <p>
 * Connects the VKL-Vulkan-MKL world triad directly into the frame lifecycle:
 * <ul>
 *   <li><b>{@code renderLevel} Head:</b> Updates camera coordinates in pure FP64 via {@link TerrainRenderEngine#prepareFrame},
 *       primes the oneMKL AVX-512 MVP matrix, and begins a new bone submission cycle for {@link GpuEntityModelCompiler}.</li>
 *   <li><b>{@code applyFrustum} Return:</b> Intercepts visible chunk candidates in {@link LevelRenderer#renderChunksInFrustum}
 *       and executes the <b>BBDISS / DIBSS Dual-Manifold Culler</b> ({@link DIBSS_Culler#evaluateDualManifoldBatch}) in parallel
 *       via Intel oneTBB. Chunks occluded by the spherical Stieltjes wavefront or outside the Arvo near shield are pruned in $O(1)$!</li>
 *   <li><b>{@code renderLevel} Return:</b> Builds the frame Top-Level Acceleration Structure ({@link VulkanTLAS#build})
 *       containing static chunk BLAS and dynamic 16-bit entity bone BLAS instances for Vulkan 1.4 HWRT.</li>
 * </ul>
 */
@Mixin(value = LevelRenderer.class, remap = false)
public abstract class LevelRendererMixin {

    static {
        MethodHandle mh = null;
        try {
            Class<?> rciClass = Class.forName("net.minecraft.client.renderer.LevelRenderer$RenderChunkInfo");
            Field f = null;
            for (String candidate : new String[]{"chunk", "f_109839_"}) {
                try {
                    f = rciClass.getDeclaredField(candidate);
                    break;
                } catch (NoSuchFieldException ignored) {
                }
            }
            if (f != null) {
                f.setAccessible(true);
                mh = MethodHandles.lookup().unreflectGetter(f);
            }
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(LevelRendererMixin.class)
                    .warn("[LevelRendererMixin] RenderChunkInfo.chunk reflection getter unavailable: {}", t.getMessage());
        }
        MH_CHUNK_GETTER = mh;
    }

    @Shadow(aliases = {"f_194297_", "renderChunksInFrustum"})
    private ObjectArrayList<?> renderChunksInFrustum;
    @Shadow(aliases = {"f_109469_", "viewArea"})
    private net.minecraft.client.renderer.ViewArea viewArea;
    @Shadow(aliases = {"f_109419_", "lastCameraX"})
    private double lastCameraX;
    @Shadow(aliases = {"f_109420_", "lastCameraY"})
    private double lastCameraY;

    private static final MethodHandle MH_CHUNK_GETTER;
    @Shadow(aliases = {"f_109421_", "lastCameraZ"})
    private double lastCameraZ;

    @org.spongepowered.asm.mixin.Unique
    private static final float[] JZ_VK_Z_REMAP_COL = {
            1.0f, 0.0f, 0.0f, 0.0f,
            0.0f, 1.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.5f, 0.0f,
            0.0f, 0.0f, 0.5f, 1.0f
    };

    @org.spongepowered.asm.mixin.Unique
    private final float[] jz$headRawViewProj16 = new float[16];

    @org.spongepowered.asm.mixin.Unique
    private final float[] jz$headVkViewProj16 = new float[16];

    @org.spongepowered.asm.mixin.Unique
    private boolean jz$hasHeadViewProj = false;

    @Inject(
            method = {"setLevel", "m_109701_"},
            at = @At("HEAD")
    )
    private void jingZero$onSetLevelHead(net.minecraft.client.multiplayer.ClientLevel newLevel, CallbackInfo ci) {
        try {
            // Dimension transition / world exit: purge stale static & dynamic TLAS instances,
            // pending BLAS builds/compactions, TerrainRenderEngine chunk meshes, and Embree ART world state.
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                VulkanTLAS tlas = ctx.getOrCreateFrameTlas();
                if (tlas != null) {
                    tlas.clearInstances();
                }
                net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance().clearPendingQueues();
            }
            net.chiretallyn.jing_zero.vulkan.rt.ChunkGpuUploadQueue.clear();
            TerrainRenderEngine.getInstance().clearAllMeshes();
            net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance().resetWorld();
            net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine.getInstance().clearWorldState();
            net.chiretallyn.jing_zero.physics.LeashPhysicsManager.getInstance().clearClientChains();
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(LevelRendererMixin.class)
                    .warn("[LevelRendererMixin] Dimension transition RT/ART reset warning: {}", t.getMessage());
        }
    }

    @Inject(
            method = {"allChanged", "m_109818_"},
            at = @At("HEAD")
    )
    private void jingZero$onAllChangedHead(CallbackInfo ci) {
        try {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                VulkanTLAS tlas = ctx.getOrCreateFrameTlas();
                if (tlas != null) {
                    tlas.clearInstances();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Inject(
            method = {"renderLevel", "m_109599_"},
            at = @At("HEAD")
    )
    private void jingZero$onRenderLevelHead(
            PoseStack poseStack,
            float partialTick,
            long finishNanoTime,
            boolean renderBlockOutline,
            Camera camera,
            GameRenderer gameRenderer,
            LightTexture lightTexture,
            Matrix4f projectionMatrix,
            CallbackInfo ci) {
        try {
            Vec3 camPos = camera.getPosition();
            float[] viewMat = MklMath.extractMatrix4x4(poseStack.last().pose());
            float[] projMat = MklMath.extractMatrix4x4(projectionMatrix);

            TerrainRenderEngine.getInstance().prepareFrame(
                    camPos.x, camPos.y, camPos.z,
                    viewMat, projMat
            );
            // Capture Vulkan [0,1]-Z remapped camera view-projection at renderLevel HEAD (before any pose mutations)
            // so Distant Horizons & fallback meshlets NEVER get an un-remapped OpenGL [-1,1] matrix at RETURN!
            if (projectionMatrix != null && poseStack != null) {
                new Matrix4f(projectionMatrix).mul(poseStack.last().pose()).get(this.jz$headRawViewProj16);
                net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.multiplyMat4ColumnMajor(
                        JZ_VK_Z_REMAP_COL, 0, this.jz$headRawViewProj16, 0, this.jz$headVkViewProj16, 0);
                this.jz$hasHeadViewProj = true;
            } else {
                this.jz$hasHeadViewProj = false;
            }
            net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().captureWorldCamera(
                    projectionMatrix,
                    poseStack != null ? poseStack.last().pose() : com.mojang.blaze3d.systems.RenderSystem.getInverseViewRotationMatrix(),
                    poseStack != null
            );

            net.chiretallyn.jing_zero.vulkan.VulkanContext ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().setWorldRenderPhase(true);
                net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS tlas = ctx.getOrCreateFrameTlas();
                if (tlas != null) {
                    // Keep Tier 1 persistent static terrain chunks resident; only clear Tier 2 dynamic entities/items!
                    tlas.clearDynamicInstances();
                    Matrix4f invView = new Matrix4f(poseStack.last().pose()).invert();
                    float[] invViewMat = MklMath.extractMatrix4x4ColMajor(invView);
                    net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance().beginFrame(
                            tlas, camPos.x, camPos.y, camPos.z, invViewMat);
                }
            }
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(LevelRendererMixin.class)
                    .error("[LevelRendererMixin] Error during frame preparation: ", t);
        }
    }

    @Shadow(aliases = {"f_109465_", "level"})
    private net.minecraft.client.multiplayer.ClientLevel level;

    @Inject(
            method = {"renderHitOutline", "m_109637_"},
            at = @At("HEAD"),
            cancellable = true
    )
    private void jingZero$onRenderHitOutlineHead(
            PoseStack poseStack,
            com.mojang.blaze3d.vertex.VertexConsumer consumer,
            net.minecraft.world.entity.Entity entity,
            double camX,
            double camY,
            double camZ,
            net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState state,
            CallbackInfo ci) {
        net.chiretallyn.jing_zero.ui.video.JZVideoConfig cfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
        if (cfg.blockOutlineMode == 0 || consumer == null) {
            return;
        }
        net.minecraft.client.multiplayer.ClientLevel lvl = (this.level != null) ? this.level : net.minecraft.client.Minecraft.getInstance().level;
        if (lvl == null) {
            return;
        }
        int rgba = cfg.resolveBlockOutlineRgba();
        int cr = (rgba >>> 16) & 0xFF;
        int cg = (rgba >>> 8) & 0xFF;
        int cb = rgba & 0xFF;
        int ca = (rgba >>> 24) & 0xFF;

        net.minecraft.world.phys.shapes.VoxelShape shape = state.getShape(
                lvl, pos, net.minecraft.world.phys.shapes.CollisionContext.of(entity));
        double ox = (double) pos.getX() - camX;
        double oy = (double) pos.getY() - camY;
        double oz = (double) pos.getZ() - camZ;
        PoseStack.Pose pose = poseStack.last();
        shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
            float dx = (float) (x2 - x1);
            float dy = (float) (y2 - y1);
            float dz = (float) (z2 - z1);
            float len = net.minecraft.util.Mth.sqrt(dx * dx + dy * dy + dz * dz);
            if (len > 1e-6f) {
                dx /= len;
                dy /= len;
                dz /= len;
            }
            consumer.vertex(pose.pose(), (float) (x1 + ox), (float) (y1 + oy), (float) (z1 + oz))
                    .color(cr, cg, cb, ca)
                    .normal(pose.normal(), dx, dy, dz)
                    .endVertex();
            consumer.vertex(pose.pose(), (float) (x2 + ox), (float) (y2 + oy), (float) (z2 + oz))
                    .color(cr, cg, cb, ca)
                    .normal(pose.normal(), dx, dy, dz)
                    .endVertex();
        });
        ci.cancel();
    }

    /**
     * Suppresses vanilla Minecraft sky dome, stars, sun/moon quads, and especially the vanilla
     * sunrise/sunset {@code TRIANGLE_FAN} horizon wedge when Hardware Ray Tracing is active,
     * since {@code 02_sky_atmosphere.rmiss} renders the full 4K HDR skyboxes and spherical sunset glow.
     */
    @Inject(
            method = {"renderSky", "m_202423_"},
            at = @At("HEAD"),
            cancellable = true
    )
    private void jingZero$onRenderSkyHead(
            PoseStack poseStack,
            Matrix4f projectionMatrix,
            float partialTick,
            Camera camera,
            boolean isFoggy,
            Runnable skyFogSetup,
            CallbackInfo ci) {
        if (net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isWorldCompositePipelineActive()) {
            if (skyFogSetup != null) {
                skyFogSetup.run();
            }
            ci.cancel();
        }
    }

    /**
     * Suppresses vanilla blocky cloud layer when Hardware Ray Tracing renders the volumetric 4K skybox clouds.
     */
    @Inject(
            method = {"renderClouds", "m_253054_"},
            at = @At("HEAD"),
            cancellable = true
    )
    private void jingZero$onRenderCloudsHead(
            PoseStack poseStack,
            Matrix4f projectionMatrix,
            float partialTick,
            double camX,
            double camY,
            double camZ,
            CallbackInfo ci) {
        if (net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isWorldCompositePipelineActive()) {
            ci.cancel();
        }
    }

    /**
     * Suppresses vanilla 2D rain/snow curtain billboards when JingZero HWRT renders 3D wind-tilted
     * depth-tested precipitation, ripples, puddles, and OpenVKL storm haze directly in ray tracing.
     */
    @Inject(
            method = {"renderSnowAndRain", "m_109703_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void jingZero$onRenderSnowAndRainHead(
            net.minecraft.client.renderer.LightTexture lightTexture,
            float partialTick,
            double camX,
            double camY,
            double camZ,
            CallbackInfo ci) {
        if (net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isWorldCompositePipelineActive()
                && !net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isComputePtActiveMode()) {
            ci.cancel();
        }
    }

    @Inject(
            method = {"applyFrustum", "m_109789_"},
            at = @At("RETURN")
    )
    @SuppressWarnings("unchecked")
    private void jingZero$onApplyFrustumReturn(Frustum frustum, CallbackInfo ci) {
        if (this.renderChunksInFrustum == null || this.renderChunksInFrustum.isEmpty() || MH_CHUNK_GETTER == null) {
            return;
        }

        // Allow user to toggle culling cleanly from Video Settings
        if (!net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().cullingEnabled) {
            return;
        }

        // Preserve vanilla Spectator x-ray cave visibility: skip DIBSS occlusion culling in Spectator mode
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null && mc.player.isSpectator()) {
            return;
        }

        try {
            int count = this.renderChunksInFrustum.size();
            float[] aabbBounds = new float[count * 6];
            int[] matFlags = new int[count];
            boolean[] visibility = new boolean[count];

            boolean[] forceKeep = new boolean[count];

            double camX = this.lastCameraX;
            double camY = this.lastCameraY;
            double camZ = this.lastCameraZ;

            for (int i = 0; i < count; i++) {
                Object info = this.renderChunksInFrustum.get(i);
                ChunkRenderDispatcher.RenderChunk chunk = (ChunkRenderDispatcher.RenderChunk) MH_CHUNK_GETTER.invoke(info);
                if (chunk != null) {
                    AABB bb = chunk.getBoundingBox();
                    int b = i * 6;
                    aabbBounds[b]     = (float) (bb.minX - camX);
                    aabbBounds[b + 1] = (float) (bb.minY - camY);
                    aabbBounds[b + 2] = (float) (bb.minZ - camZ);
                    aabbBounds[b + 3] = (float) (bb.maxX - camX);
                    aabbBounds[b + 4] = (float) (bb.maxY - camY);
                    aabbBounds[b + 5] = (float) (bb.maxZ - camZ);

                    ChunkRenderDispatcher.CompiledChunk compiled = chunk.getCompiledChunk();
                    if (compiled == ChunkRenderDispatcher.CompiledChunk.UNCOMPILED || chunk.isDirty()) {
                        // Never cull uncompiled or dirty sections, and never let them block rays
                        matFlags[i] = 0;
                        forceKeep[i] = true;
                    } else if (compiled.hasNoRenderableLayers()) {
                        // Empty air section: never blocks anything, can safely be omitted
                        matFlags[i] = 0;
                    } else {
                        // Only treat a chunk AABB as an opaque occluder if its visibility graph
                        // shows zero see-through across all 3 cardinal axes (enclosed subterranean solid)
                        boolean enclosedOpaque =
                                !compiled.facesCanSeeEachother(net.minecraft.core.Direction.DOWN, net.minecraft.core.Direction.UP)
                                && !compiled.facesCanSeeEachother(net.minecraft.core.Direction.NORTH, net.minecraft.core.Direction.SOUTH)
                                && !compiled.facesCanSeeEachother(net.minecraft.core.Direction.WEST, net.minecraft.core.Direction.EAST);
                        matFlags[i] = enclosedOpaque ? DIBSS_Culler.MATERIAL_FLAG_OPAQUE : 0;
                    }
                }
            }

            DIBSS_Culler culler = TerrainRenderEngine.getInstance().getDibssCuller();
            culler.evaluateDualManifoldHybrid(aabbBounds, matFlags, visibility, count, null, camX, camY, camZ);

            // Filter out occluded chunk sections from renderChunksInFrustum (preserving uncompiled/dirty chunks)
            ObjectArrayList<Object> list = (ObjectArrayList<Object>) this.renderChunksInFrustum;
            int writeIdx = 0;
            for (int i = 0; i < count; i++) {
                if (forceKeep[i] || visibility[i]) {
                    if (writeIdx != i) {
                        list.set(writeIdx, list.get(i));
                    }
                    writeIdx++;
                }
            }
            if (writeIdx < count) {
                list.removeElements(writeIdx, count);
            }
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(LevelRendererMixin.class)
                    .warn("[LevelRendererMixin] DIBSS culling evaluation fallback: {}", t.getMessage());
        }
    }

    @Inject(
            method = {"renderLevel", "m_109599_"},
            at = @At("RETURN")
    )
    private void jingZero$onRenderLevelReturn(
            PoseStack poseStack,
            float partialTick,
            long finishNanoTime,
            boolean renderBlockOutline,
            Camera camera,
            GameRenderer gameRenderer,
            LightTexture lightTexture,
            Matrix4f projectionMatrix,
            CallbackInfo ci) {
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long tTlasSync = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, "LevelRenderer::TlasAndChunkSync");
        try {
            net.chiretallyn.jing_zero.shader.ShaderSystem shaderSys = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
            VulkanTLAS tlas = GpuEntityModelCompiler.getInstance().getActiveFrameTlas();
            if (tlas == null || !shaderSys.isRtReady() || this.viewArea == null || this.viewArea.chunks == null) {
                return;
            }

            int blocksAtlasId = 0;
            try {
                blocksAtlasId = net.minecraft.client.Minecraft.getInstance().getModelManager()
                        .getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getId();
            } catch (Throwable ignored) {}

            Vec3 camPos = camera.getPosition();
            double cx = camPos.x;
            double cy = camPos.y;
            double cz = camPos.z;

            net.minecraft.client.renderer.RenderType[] layers = {
                    net.minecraft.client.renderer.RenderType.solid(),
                    net.minecraft.client.renderer.RenderType.cutoutMipped(),
                    net.minecraft.client.renderer.RenderType.cutout(),
                    net.minecraft.client.renderer.RenderType.translucent()
            };
            int[] sbtOffsets = {0, 2, 2, 4}; // 0=Opaque, 2=Cutout(AnyHit), 4=Translucent(Zero Radiance AnyHit!)
            int[] instFlags = {
                    VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                    VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                    VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                    VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS
            };
            int[] pbrFlags = {
                    0,
                    net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT,
                    net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT,
                    net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT
            };

            ChunkRenderDispatcher.RenderChunk[] allChunks = this.viewArea.chunks;
            final int maxInstances = net.chiretallyn.jing_zero.shader.ShaderSystem.MAX_SSBO_INSTANCES;
            final long frameSyncId = VulkanContext.getInstance().getSubmittedFrameCounter() + 1L;
            tlas.beginStaticSync(frameSyncId);

            // Fast Meshlet+BLAS upload queue (0.15ms/section) fills Hybrid Meshlet G-Buffer 4x faster on world entry
            // so HWRT drops from primary-ray fallback (~105ms) to steady-state (~30ms) in seconds!
            net.chiretallyn.jing_zero.vulkan.rt.ChunkGpuUploadQueue.drainWithBudget(2_500_000L, 12);
            net.minecraft.client.Minecraft mcCol = net.minecraft.client.Minecraft.getInstance();
            net.chiretallyn.jing_zero.terrain.TerrainRenderEngine terrainEngine =
                    net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance();
            org.joml.Vector3f lookVec = camera.getLookVector();
            terrainEngine.updateCameraHint(cx, cy, cz, lookVec.x, lookVec.z);
            if (mcCol != null && mcCol.level != null) {
                terrainEngine.processMacroColumnsForFrame(mcCol.level, 4);
            }
            java.util.HashSet<Long> macroCoveredColumns = new java.util.HashSet<>();
            java.util.HashSet<Long> registeredTlasColumns = new java.util.HashSet<>();

            // Two-ring pass: near 360-degree volume (<= 96 blocks, guaranteeing all cave roofs,
            // nearby trees & immediate shadow casters) first, then far horizon chunks (<= 288 blocks).
            double[] maxDistSqRings = {96.0 * 96.0, 288.0 * 288.0};
            double[] minDistSqRings = {0.0, 96.0 * 96.0};
            // Reserve 8 TLAS instance slots for Distant Horizons 4-strip disjoint opaque + water BLASes so loaded chunks never starve DH.
            int staticBudgetRemaining = Math.max(0, maxInstances - tlas.getDynamicInstanceCount() - 8);

            for (int ring = 0; ring < 2 && staticBudgetRemaining > 0; ring++) {
                double minD2 = minDistSqRings[ring];
                double maxD2 = maxDistSqRings[ring];

                for (ChunkRenderDispatcher.RenderChunk chunk : allChunks) {
                    if (staticBudgetRemaining <= 0) break;
                    if (chunk == null) continue;
                    ChunkRenderDispatcher.CompiledChunk compiled = chunk.getCompiledChunk();
                    if (compiled == null || compiled == ChunkRenderDispatcher.CompiledChunk.UNCOMPILED) {
                        continue;
                    }

                    net.minecraft.core.BlockPos origin = chunk.getOrigin();
                    int ox = origin.getX(), oy = origin.getY(), oz = origin.getZ();
                    double dx = (ox + 8.0) - cx;
                    double dy = (oy + 8.0) - cy;
                    double dz = (oz + 8.0) - cz;
                    double distSq = dx * dx + dy * dy + dz * dz;
                    if (distSq < minD2 || distSq >= maxD2) {
                        continue;
                    }

                    if (mcCol != null && mcCol.level != null) {
                        int colX = ox >> 4;
                        int colZ = oz >> 4;
                        long colKey2D = net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.packColumnKey2D(colX, colZ);
                        net.chiretallyn.jing_zero.terrain.FullColumnGreedyMesher.MacroColumnMesh macroCol =
                                terrainEngine.getOrQueueMacroColumn(mcCol.level, colX, colZ);
                        if (macroCol != null) {
                            if (macroCoveredColumns.add(colKey2D)) {
                                boolean immediateLocalEdit = terrainEngine.consumeImmediateEditFlag(colKey2D);
                                long colStaticBase = 0x8000000000000000L
                                        | ((((long) colX & 0xFFFFFL) << 36)
                                        | (((long) colZ & 0xFFFFFL) << 4));
                                if (macroCol.opaqueBlas() != null && macroCol.opaqueBlas().isBuilt()
                                        && !macroCol.opaqueBlas().getHandle().equals(java.lang.foreign.MemorySegment.NULL)
                                        && staticBudgetRemaining > 0) {
                                    tlas.touchStaticChunkInstance(
                                            colStaticBase, macroCol.opaqueBlas(),
                                            (float) (colX << 4), (float) macroCol.minY(), (float) (colZ << 4),
                                            0, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE, 0, frameSyncId,
                                            immediateLocalEdit);
                                    staticBudgetRemaining--;
                                    registeredTlasColumns.add(colKey2D);
                                }
                                if (macroCol.cutoutBlas() != null && macroCol.cutoutBlas().isBuilt()
                                        && !macroCol.cutoutBlas().getHandle().equals(java.lang.foreign.MemorySegment.NULL)
                                        && staticBudgetRemaining > 0) {
                                    tlas.touchStaticChunkInstance(
                                            colStaticBase | 1L, macroCol.cutoutBlas(),
                                            (float) (colX << 4), (float) macroCol.minY(), (float) (colZ << 4),
                                            2, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                                            net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT,
                                            frameSyncId, immediateLocalEdit);
                                    staticBudgetRemaining--;
                                    registeredTlasColumns.add(colKey2D);
                                }
                                if (macroCol.translucentBlas() != null && macroCol.translucentBlas().isBuilt()
                                        && !macroCol.translucentBlas().getHandle().equals(java.lang.foreign.MemorySegment.NULL)
                                        && staticBudgetRemaining > 0) {
                                    tlas.touchStaticChunkInstance(
                                            colStaticBase | 2L, macroCol.translucentBlas(),
                                            (float) (colX << 4), (float) macroCol.minY(), (float) (colZ << 4),
                                            4, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                                            net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT,
                                            frameSyncId, immediateLocalEdit);
                                    staticBudgetRemaining--;
                                    registeredTlasColumns.add(colKey2D);
                                }
                            }
                            continue;
                        }
                    }

                    if (compiled.hasNoRenderableLayers()) {
                        // Chunk section became completely empty (all blocks broken) — release any stale BLAS VRAM immediately
                        for (net.minecraft.client.renderer.RenderType rt : layers) {
                            com.mojang.blaze3d.vertex.VertexBuffer vb = chunk.getBuffer(rt);
                            if (vb instanceof net.chiretallyn.jing_zero.vulkan.rt.JingZeroVertexBufferAccess acc
                                    && acc.jingZero$getChunkBlas() != null) {
                                acc.jingZero$releaseChunkBlas();
                            }
                        }
                        continue;
                    }

                    // Pack chunk section coordinates (20b X | 12b Y | 20b Z) leaving low 4 bits for render layer
                    long chunkKeyBase = ((((long) (ox >> 4) & 0xFFFFFL) << 36)
                            | (((long) (oy >> 4) & 0xFFFL) << 24)
                            | (((long) (oz >> 4) & 0xFFFFFL) << 4));

                    for (int li = 0; li < layers.length; li++) {
                        if (staticBudgetRemaining <= 0) break;
                        net.minecraft.client.renderer.RenderType rt = layers[li];
                        com.mojang.blaze3d.vertex.VertexBuffer vb = chunk.getBuffer(rt);
                        if (compiled.isEmpty(rt)) {
                            // Layer became empty (e.g., last glass/water/solid block broken) — release stale layer BLAS
                            if (vb instanceof net.chiretallyn.jing_zero.vulkan.rt.JingZeroVertexBufferAccess acc
                                    && acc.jingZero$getChunkBlas() != null) {
                                acc.jingZero$releaseChunkBlas();
                            }
                            continue;
                        }
                        if (vb instanceof net.chiretallyn.jing_zero.vulkan.rt.JingZeroVertexBufferAccess acc) {
                            net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS blas = acc.jingZero$getChunkBlas();
                            if (blas != null && blas.isBuilt() && !blas.getHandle().equals(java.lang.foreign.MemorySegment.NULL)) {
                                tlas.touchStaticChunkInstance(
                                        chunkKeyBase | (long) li,
                                        blas,
                                        (float) ox, (float) oy, (float) oz,
                                        sbtOffsets[li],
                                        blocksAtlasId,
                                        instFlags[li],
                                        pbrFlags[li],
                                        frameSyncId
                                );
                                staticBudgetRemaining--;
                                registeredTlasColumns.add(net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.packColumnKey2D(ox >> 4, oz >> 4));
                            }
                        }
                    }
                }
            }
            if (mcCol != null && mcCol.level != null) {
                // Only seed queuedMeshletViewProj16 from HEAD's Vulkan [0,1]-remapped matrix if no standard
                // chunk set it yet (NEVER overwrite a valid matrix with raw OpenGL [-1,1] projection*pose!).
                if (this.jz$hasHeadViewProj) {
                    net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance()
                            .setQueuedMeshletViewProjIfUnset(this.jz$headVkViewProj16);
                }
                int loadedRadBlocks = (mcCol.options != null) ? Math.min(288, mcCol.options.renderDistance().get() * 16) : 192;
                net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance().updateAndRegister(
                        mcCol.level, cx, cz, loadedRadBlocks, tlas, blocksAtlasId, frameSyncId, registeredTlasColumns);
            }
            // Automatically evicts chunks that unloaded or moved outside the 288-block open-world horizon
            // and commits coalesced bulk TLAS static waves when count/timeout/pipeline-idle triggers fire.
            var blasMgrRef = net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance();
            boolean chunkPipelineIdle = (terrainEngine.getPendingMacroColumnCount() == 0)
                    && (blasMgrRef.getPendingAsyncStaticBuildCount() == 0)
                    && (blasMgrRef.getInFlightAsyncBatchCount() == 0);
            net.chiretallyn.jing_zero.physics.fracture.BlockFractureManager.getInstance()
                    .submitShardsToTlas(tlas, net.minecraft.client.Minecraft.getInstance().getFrameTime());
            net.chiretallyn.jing_zero.physics.ProceduralLightningManager.getInstance()
                    .submitBoltsToTlas(tlas);
            tlas.endStaticSync(frameSyncId, chunkPipelineIdle);
            GpuEntityModelCompiler.getInstance().setWorldRecording(false);
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(LevelRendererMixin.class)
                    .warn("[LevelRendererMixin] 360-degree TLAS chunk registration warning: {}", t.getMessage());
        } finally {
            net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().setWorldRenderPhase(false);
            net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance().setWorldRecording(false);
            net.chiretallyn.jing_zero.physics.LeashPhysicsManager.getInstance().onClientFrameEnd();
            net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().tickClient(this.level);
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, tTlasSync, "LevelRenderer::TlasAndChunkSync");
        }
    }

    @Inject(method = {"levelEvent", "m_109534_"}, at = @At("HEAD"), require = 0)
    private void jingZero$onLevelEventHead(int type, net.minecraft.core.BlockPos pos, int data, CallbackInfo ci) {
        // 2006 = LevelEvent.PARTICLES_DRAGON_FIREBALL_SPLASH -> experimental #8000FF implosion
        if (type == 2006 && pos != null) {
            net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance()
                    .spawnDragonFireballImplosion(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 8.5f, 0x8000FF);
        }
    }
}
