package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bare-Metal Vulkan 1.4 UI & World Graphics Pipeline & RenderPass Subsystem (Zero LWJGL / Zero OpenGL).
 * <p>
 * Manages the native VkRenderPass (Color + D32_SFLOAT Depth), swapchain VkFramebuffers,
 * 96-byte push-constant pipeline layout, and state-variant graphics pipelines compiled from
 * basic_ui_vert.spv and basic_ui_frag.spv (None / Alpha / Additive blend + Depth Test/Write modes).
 */
public final class VulkanGraphicsPipeline {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");
    private static final VulkanGraphicsPipeline INSTANCE = new VulkanGraphicsPipeline();

    public static VulkanGraphicsPipeline getInstance() {
        return INSTANCE;
    }

    public static final int BLEND_NONE     = 0;
    public static final int BLEND_ALPHA    = 1;
    public static final int BLEND_ADDITIVE = 2;

    public static int makeStateKey(int blendMode, boolean depthTest, boolean depthWrite, int depthCompareOp) {
        return makeStateKey(blendMode, depthTest, depthWrite, depthCompareOp, false);
    }

    public static int makeStateKey(int blendMode, boolean depthTest, boolean depthWrite, int depthCompareOp, boolean depthBias) {
        return (blendMode & 0x3)
                | (depthTest ? 4 : 0)
                | (depthWrite ? 8 : 0)
                | ((depthCompareOp & 0x7) << 4)
                | (depthBias ? 128 : 0);
    }

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment physicalDevice = MemorySegment.NULL;
    private MemorySegment renderPass = MemorySegment.NULL;
    private MemorySegment pipelineLayout = MemorySegment.NULL;
    private MemorySegment vertModule = MemorySegment.NULL;
    private MemorySegment fragModule = MemorySegment.NULL;
    private MemorySegment pipeline = MemorySegment.NULL;
    private final Map<Integer, MemorySegment> pipelineVariants = new ConcurrentHashMap<>();

    // Mesh Shader Terrain Pipeline (08_terrain_meshlet_task/mesh + 09_terrain_meshlet_frag)
    private static final int MESHLET_MAX_MESHLETS = 4096;
    private static final int MESHLET_MAX_VERTICES = 262144;
    private static final int MESHLET_MAX_PRIMITIVES = 507904;
    private static final int MESHLET_STAGE_BITS = 0x40 /* TASK_BIT_EXT */ | 0x80 /* MESH_BIT_EXT */;
    private final float[] queuedMeshletViewProj16 = new float[16];
    private MemorySegment meshletDescriptorSetLayout = MemorySegment.NULL;
    private MemorySegment meshletPipelineLayout = MemorySegment.NULL;
    private MemorySegment meshletDescriptorPool = MemorySegment.NULL;
    private MemorySegment meshletDescriptorSet = MemorySegment.NULL;
    private MemorySegment meshletTaskModule = MemorySegment.NULL;
    private MemorySegment meshletMeshModule = MemorySegment.NULL;
    private MemorySegment meshletFragModule = MemorySegment.NULL;
    private MemorySegment meshletPipeline = MemorySegment.NULL;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier meshletDescCarrier;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier meshletVertCarrier;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier meshletPrimCarrier;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier meshletSceneUboCarrier;
    private MemorySegment meshletDescMapped = MemorySegment.NULL;
    private MemorySegment meshletVertMapped = MemorySegment.NULL;
    private MemorySegment meshletPrimMapped = MemorySegment.NULL;
    private MemorySegment meshletSceneUboMapped = MemorySegment.NULL;
    private boolean meshletBuffersAllocated = false;
    private int queuedMeshletCount = 0;
    private int queuedMeshletVertCount = 0;
    private int queuedMeshletPrimCount = 0;
    private int queuedMeshletTextureId = 0;

    private MemorySegment depthImage = MemorySegment.NULL;
    private MemorySegment depthMemory = MemorySegment.NULL;
    private MemorySegment depthImageView = MemorySegment.NULL;
    private final List<MemorySegment> framebuffers = new ArrayList<>();
    private final List<MemorySegment> swapchainImageViews = new ArrayList<>();
    private final Arena persistentDynArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
    private MemorySegment pDynColorAtt;
    private MemorySegment pDynDepthAtt;
    private MemorySegment pDynRenderInfo;

    private int colorFormat = 44; // VK_FORMAT_B8G8R8A8_UNORM
    private int currentWidth = 0;
    private int currentHeight = 0;
    private boolean initialized = false;
    private volatile int activeCompileMode = -1;
    private volatile String activeMacroSignature = "";

    private VulkanGraphicsPipeline() {}

    private static void extractFrustumPlanes(float[] m, MemorySegment dst, long offsetBytes) {
        // Gribb/Hartmann column-major clip-space frustum planes (L, R, B, T, N, F)
        float[] rows = {
                m[3] + m[0], m[7] + m[4], m[11] + m[8], m[15] + m[12],
                m[3] - m[0], m[7] - m[4], m[11] - m[8], m[15] - m[12],
                m[3] + m[1], m[7] + m[5], m[11] + m[9], m[15] + m[13],
                m[3] - m[1], m[7] - m[5], m[11] - m[9], m[15] - m[13],
                m[2], m[6], m[10], m[14],
                m[3] - m[2], m[7] - m[6], m[11] - m[10], m[15] - m[14]
        };
        for (int p = 0; p < 6; p++) {
            float a = rows[p * 4], b = rows[p * 4 + 1], c = rows[p * 4 + 2], d = rows[p * 4 + 3];
            float invLen = (float) (1.0 / Math.max(1e-6, Math.sqrt(a * a + b * b + c * c)));
            long pOff = offsetBytes + (long) p * 16L;
            dst.set(ValueLayout.JAVA_FLOAT, pOff, a * invLen);
            dst.set(ValueLayout.JAVA_FLOAT, pOff + 4L, b * invLen);
            dst.set(ValueLayout.JAVA_FLOAT, pOff + 8L, c * invLen);
            dst.set(ValueLayout.JAVA_FLOAT, pOff + 12L, d * invLen);
        }
    }

    public synchronized void init(MemorySegment device, int colorFormat, List<MemorySegment> imageViews, int width, int height) {
        this.device = device;
        this.colorFormat = colorFormat;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getPhysicalDeviceInfo() != null) {
            this.physicalDevice = ctx.getPhysicalDeviceInfo().device();
        }
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            // 1. Use Vulkan 1.4 Core Dynamic Rendering (bypass legacy VkRenderPass / VkFramebuffer when supported)
            if (ctx.isDynamicRenderingEnabled()) {
                this.renderPass = MemorySegment.NULL;
            } else {
                createRenderPass(colorFormat, arena, vkAlloc);
            }

            // 2. Create VkPipelineLayout (96 bytes push constant: mat4 + vec4 colorMod + int hasTex + int mode + float time + float cutout)
            createPipelineLayout(arena, vkAlloc);

            // 3. Load shader modules (supporting precompiled .spv or runtime libshaderc JIT)
            int mode = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().shaderCompileType;
            byte[] vertBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_vert.spv", mode == 1);
            byte[] fragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_frag.spv", mode == 1);
            this.vertModule = createShaderModule(device, vertBytes, arena, vkAlloc);
            this.fragModule = createShaderModule(device, fragBytes, arena, vkAlloc);
            this.activeCompileMode = mode;
            this.activeMacroSignature = net.chiretallyn.jing_zero.shader.JingZeroShaderSources.getActiveMacroSignature();

            int defaultKey = makeStateKey(BLEND_ALPHA, false, false, 3 /* VK_COMPARE_OP_LESS_OR_EQUAL */);
            this.pipeline = getOrCreatePipeline(defaultKey);

            // 4. Create Depth Buffer & Framebuffers
            createFramebuffers(imageViews, width, height);

            // 5. Initialize VK_EXT_mesh_shader terrain meshlet pipeline when supported
            initMeshletPipeline(mode, arena, vkAlloc);

            this.initialized = true;
            LOGGER.info("[VulkanGraphicsPipeline] Bare-metal graphics pipeline & depth render pass initialized successfully ({}x{}, shaderMode={}).",
                    width, height, mode == 1 ? "JIT" : "SPV");
        } catch (Throwable t) {
            LOGGER.error("[VulkanGraphicsPipeline] Failed to initialize graphics pipeline", t);
        }
    }

    private void createRenderPass(int colorFormat, Arena arena, MemorySegment vkAlloc) {
        MemorySegment attachments = VkAttachmentDescription.allocateArray(2, arena);

        // Attachment 0: Color Swapchain Image
        MemorySegment colorAtt = VkAttachmentDescription.asSlice(attachments, 0);
        VkAttachmentDescription.flags(colorAtt, 0);
        VkAttachmentDescription.format(colorAtt, colorFormat);
        VkAttachmentDescription.samples(colorAtt, 1 /* VK_SAMPLE_COUNT_1_BIT */);
        VkAttachmentDescription.loadOp(colorAtt, 1 /* VK_ATTACHMENT_LOAD_OP_CLEAR */);
        VkAttachmentDescription.storeOp(colorAtt, 0 /* VK_ATTACHMENT_STORE_OP_STORE */);
        VkAttachmentDescription.stencilLoadOp(colorAtt, 2 /* VK_ATTACHMENT_LOAD_OP_DONT_CARE */);
        VkAttachmentDescription.stencilStoreOp(colorAtt, 1 /* VK_ATTACHMENT_STORE_OP_DONT_CARE */);
        VkAttachmentDescription.initialLayout(colorAtt, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);
        VkAttachmentDescription.finalLayout(colorAtt, 1000001002 /* VK_IMAGE_LAYOUT_PRESENT_SRC_KHR */);

        // Attachment 1: Depth D32_SFLOAT
        MemorySegment depthAtt = VkAttachmentDescription.asSlice(attachments, 1);
        VkAttachmentDescription.flags(depthAtt, 0);
        VkAttachmentDescription.format(depthAtt, 126 /* VK_FORMAT_D32_SFLOAT */);
        VkAttachmentDescription.samples(depthAtt, 1 /* VK_SAMPLE_COUNT_1_BIT */);
        VkAttachmentDescription.loadOp(depthAtt, 1 /* VK_ATTACHMENT_LOAD_OP_CLEAR */);
        VkAttachmentDescription.storeOp(depthAtt, 1 /* VK_ATTACHMENT_STORE_OP_DONT_CARE */);
        VkAttachmentDescription.stencilLoadOp(depthAtt, 2 /* VK_ATTACHMENT_LOAD_OP_DONT_CARE */);
        VkAttachmentDescription.stencilStoreOp(depthAtt, 1 /* VK_ATTACHMENT_STORE_OP_DONT_CARE */);
        VkAttachmentDescription.initialLayout(depthAtt, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);
        VkAttachmentDescription.finalLayout(depthAtt, 3 /* VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);

        // Attachment References
        MemorySegment colorRef = VkAttachmentReference.allocate(arena);
        VkAttachmentReference.attachment(colorRef, 0);
        VkAttachmentReference.layout(colorRef, 2 /* VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL */);

        MemorySegment depthRef = VkAttachmentReference.allocate(arena);
        VkAttachmentReference.attachment(depthRef, 1);
        VkAttachmentReference.layout(depthRef, 3 /* VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);

        // Subpass Description
        MemorySegment subpassDesc = VkSubpassDescription.allocate(arena);
        VkSubpassDescription.flags(subpassDesc, 0);
        VkSubpassDescription.pipelineBindPoint(subpassDesc, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */);
        VkSubpassDescription.colorAttachmentCount(subpassDesc, 1);
        VkSubpassDescription.pColorAttachments(subpassDesc, colorRef);
        VkSubpassDescription.inputAttachmentCount(subpassDesc, 0);
        VkSubpassDescription.pInputAttachments(subpassDesc, MemorySegment.NULL);
        VkSubpassDescription.pResolveAttachments(subpassDesc, MemorySegment.NULL);
        VkSubpassDescription.pDepthStencilAttachment(subpassDesc, depthRef);
        VkSubpassDescription.preserveAttachmentCount(subpassDesc, 0);
        VkSubpassDescription.pPreserveAttachments(subpassDesc, MemorySegment.NULL);

        // Subpass Dependency (Color Attachment Output + Early Fragment Depth Tests)
        MemorySegment subpassDep = VkSubpassDependency.allocate(arena);
        VkSubpassDependency.srcSubpass(subpassDep, -1 /* VK_SUBPASS_EXTERNAL */);
        VkSubpassDependency.dstSubpass(subpassDep, 0);
        int attachmentStages = Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT()
                | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT();
        VkSubpassDependency.srcStageMask(subpassDep, attachmentStages);
        VkSubpassDependency.dstStageMask(subpassDep, attachmentStages);
        VkSubpassDependency.srcAccessMask(subpassDep, 0);
        VkSubpassDependency.dstAccessMask(subpassDep,
                Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT()
                        | Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT());
        VkSubpassDependency.dependencyFlags(subpassDep, 0);

        // RenderPass Create Info
        MemorySegment rpInfo = VkRenderPassCreateInfo.allocate(arena);
        VkRenderPassCreateInfo.sType(rpInfo, Vulkan.VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO());
        VkRenderPassCreateInfo.pNext(rpInfo, MemorySegment.NULL);
        VkRenderPassCreateInfo.flags(rpInfo, 0);
        VkRenderPassCreateInfo.attachmentCount(rpInfo, 2);
        VkRenderPassCreateInfo.pAttachments(rpInfo, attachments);
        VkRenderPassCreateInfo.subpassCount(rpInfo, 1);
        VkRenderPassCreateInfo.pSubpasses(rpInfo, subpassDesc);
        VkRenderPassCreateInfo.dependencyCount(rpInfo, 1);
        VkRenderPassCreateInfo.pDependencies(rpInfo, subpassDep);

        MemorySegment pRp = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateRenderPass(device, rpInfo, vkAlloc, pRp);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateRenderPass failed: " + res);
        }
        this.renderPass = MemorySegment.ofAddress(pRp.get(ValueLayout.JAVA_LONG, 0));
    }

    private void createPipelineLayout(Arena arena, MemorySegment vkAlloc) {
        MemorySegment descLayout = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getDescriptorSetLayout();
        MemorySegment pSetLayouts = arena.allocate(ValueLayout.JAVA_LONG);
        pSetLayouts.set(ValueLayout.JAVA_LONG, 0, descLayout.address());

        MemorySegment pushRange = VkPushConstantRange.allocate(arena);
        VkPushConstantRange.stageFlags(pushRange, 1 /* VK_SHADER_STAGE_VERTEX_BIT */ | 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */);
        VkPushConstantRange.offset(pushRange, 0);
        VkPushConstantRange.size(pushRange, 96); // 64 MVP + 16 colorMod + 4 hasTex + 4 mode + 4 time + 4 cutout

        MemorySegment layoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        VkPipelineLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
        VkPipelineLayoutCreateInfo.flags(layoutInfo, 0);
        VkPipelineLayoutCreateInfo.setLayoutCount(layoutInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(layoutInfo, pSetLayouts);
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(layoutInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(layoutInfo, pushRange);

        MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreatePipelineLayout(device, layoutInfo, vkAlloc, pLayout);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreatePipelineLayout failed: " + res);
        }
        this.pipelineLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));
    }

    public MemorySegment getOrCreatePipeline(int stateKey) {
        MemorySegment existing = pipelineVariants.get(stateKey);
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            existing = pipelineVariants.get(stateKey);
            if (existing != null) {
                return existing;
            }
            if (device.equals(MemorySegment.NULL) || vertModule.equals(MemorySegment.NULL) || fragModule.equals(MemorySegment.NULL)) {
                return pipeline;
            }
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
                MemorySegment created = buildPipelineVariant(stateKey, arena, vkAlloc);
                pipelineVariants.put(stateKey, created);
                return created;
            }
        }
    }

    private MemorySegment buildPipelineVariant(int stateKey, Arena arena, MemorySegment vkAlloc) {
        int blendMode = stateKey & 0x3;
        boolean depthTest = (stateKey & 4) != 0;
        boolean depthWrite = (stateKey & 8) != 0;
        int depthOp = (stateKey >>> 4) & 0x7;
        boolean depthBias = (stateKey & 128) != 0;

        MemorySegment stages = VkPipelineShaderStageCreateInfo.allocateArray(2, arena);

        MemorySegment vertStage = VkPipelineShaderStageCreateInfo.asSlice(stages, 0);
        VkPipelineShaderStageCreateInfo.sType(vertStage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(vertStage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(vertStage, 0);
        VkPipelineShaderStageCreateInfo.stage(vertStage, 1 /* VK_SHADER_STAGE_VERTEX_BIT */);
        VkPipelineShaderStageCreateInfo.module(vertStage, vertModule);
        VkPipelineShaderStageCreateInfo.pName(vertStage, arena.allocateFrom("main"));

        MemorySegment fragStage = VkPipelineShaderStageCreateInfo.asSlice(stages, 1);
        VkPipelineShaderStageCreateInfo.sType(fragStage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(fragStage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(fragStage, 0);
        VkPipelineShaderStageCreateInfo.stage(fragStage, 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */);
        VkPipelineShaderStageCreateInfo.module(fragStage, fragModule);
        VkPipelineShaderStageCreateInfo.pName(fragStage, arena.allocateFrom("main"));

        // Vertex Input: stride = 36 bytes (pos:12 + color:16 + uv:8)
        MemorySegment bindingDesc = VkVertexInputBindingDescription.allocate(arena);
        VkVertexInputBindingDescription.binding(bindingDesc, 0);
        VkVertexInputBindingDescription.stride(bindingDesc, 36);
        VkVertexInputBindingDescription.inputRate(bindingDesc, 0 /* VK_VERTEX_INPUT_RATE_VERTEX */);

        MemorySegment attrDescs = VkVertexInputAttributeDescription.allocateArray(3, arena);
        // Location 0: inPosition (vec3) -> VK_FORMAT_R32G32B32_SFLOAT (106)
        MemorySegment a0 = VkVertexInputAttributeDescription.asSlice(attrDescs, 0);
        VkVertexInputAttributeDescription.location(a0, 0);
        VkVertexInputAttributeDescription.binding(a0, 0);
        VkVertexInputAttributeDescription.format(a0, 106);
        VkVertexInputAttributeDescription.offset(a0, 0);

        // Location 1: inColor (vec4) -> VK_FORMAT_R32G32B32A32_SFLOAT (109)
        MemorySegment a1 = VkVertexInputAttributeDescription.asSlice(attrDescs, 1);
        VkVertexInputAttributeDescription.location(a1, 1);
        VkVertexInputAttributeDescription.binding(a1, 0);
        VkVertexInputAttributeDescription.format(a1, 109);
        VkVertexInputAttributeDescription.offset(a1, 12);

        // Location 2: inUV (vec2) -> VK_FORMAT_R32G32_SFLOAT (103)
        MemorySegment a2 = VkVertexInputAttributeDescription.asSlice(attrDescs, 2);
        VkVertexInputAttributeDescription.location(a2, 2);
        VkVertexInputAttributeDescription.binding(a2, 0);
        VkVertexInputAttributeDescription.format(a2, 103);
        VkVertexInputAttributeDescription.offset(a2, 28);

        MemorySegment vertexInputInfo = VkPipelineVertexInputStateCreateInfo.allocate(arena);
        VkPipelineVertexInputStateCreateInfo.sType(vertexInputInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO());
        VkPipelineVertexInputStateCreateInfo.pNext(vertexInputInfo, MemorySegment.NULL);
        VkPipelineVertexInputStateCreateInfo.flags(vertexInputInfo, 0);
        VkPipelineVertexInputStateCreateInfo.vertexBindingDescriptionCount(vertexInputInfo, 1);
        VkPipelineVertexInputStateCreateInfo.pVertexBindingDescriptions(vertexInputInfo, bindingDesc);
        VkPipelineVertexInputStateCreateInfo.vertexAttributeDescriptionCount(vertexInputInfo, 3);
        VkPipelineVertexInputStateCreateInfo.pVertexAttributeDescriptions(vertexInputInfo, attrDescs);

        // Input Assembly: Triangles
        MemorySegment inputAssembly = VkPipelineInputAssemblyStateCreateInfo.allocate(arena);
        VkPipelineInputAssemblyStateCreateInfo.sType(inputAssembly, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO());
        VkPipelineInputAssemblyStateCreateInfo.pNext(inputAssembly, MemorySegment.NULL);
        VkPipelineInputAssemblyStateCreateInfo.flags(inputAssembly, 0);
        VkPipelineInputAssemblyStateCreateInfo.topology(inputAssembly, 3 /* VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST */);
        VkPipelineInputAssemblyStateCreateInfo.primitiveRestartEnable(inputAssembly, 0);

        // Viewport State: dynamic viewport & scissor
        MemorySegment viewportState = VkPipelineViewportStateCreateInfo.allocate(arena);
        VkPipelineViewportStateCreateInfo.sType(viewportState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO());
        VkPipelineViewportStateCreateInfo.pNext(viewportState, MemorySegment.NULL);
        VkPipelineViewportStateCreateInfo.flags(viewportState, 0);
        VkPipelineViewportStateCreateInfo.viewportCount(viewportState, 1);
        VkPipelineViewportStateCreateInfo.pViewports(viewportState, MemorySegment.NULL);
        VkPipelineViewportStateCreateInfo.scissorCount(viewportState, 1);
        VkPipelineViewportStateCreateInfo.pScissors(viewportState, MemorySegment.NULL);

        // Rasterization State: no face culling, fill (with optional polygon offset for breaking cracks / decals)
        MemorySegment rasterizer = VkPipelineRasterizationStateCreateInfo.allocate(arena);
        VkPipelineRasterizationStateCreateInfo.sType(rasterizer, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO());
        VkPipelineRasterizationStateCreateInfo.pNext(rasterizer, MemorySegment.NULL);
        VkPipelineRasterizationStateCreateInfo.flags(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.depthClampEnable(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.rasterizerDiscardEnable(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.polygonMode(rasterizer, 0 /* VK_POLYGON_MODE_FILL */);
        VkPipelineRasterizationStateCreateInfo.cullMode(rasterizer, 0 /* VK_CULL_MODE_NONE */);
        VkPipelineRasterizationStateCreateInfo.frontFace(rasterizer, 0 /* VK_FRONT_FACE_COUNTER_CLOCKWISE */);
        VkPipelineRasterizationStateCreateInfo.depthBiasEnable(rasterizer, depthBias ? 1 : 0);
        VkPipelineRasterizationStateCreateInfo.depthBiasConstantFactor(rasterizer, depthBias ? -3.0f : 0.0f);
        VkPipelineRasterizationStateCreateInfo.depthBiasClamp(rasterizer, 0.0f);
        VkPipelineRasterizationStateCreateInfo.depthBiasSlopeFactor(rasterizer, depthBias ? -3.0f : 0.0f);
        VkPipelineRasterizationStateCreateInfo.lineWidth(rasterizer, 1.0f);

        // Multisample State
        MemorySegment multisampling = VkPipelineMultisampleStateCreateInfo.allocate(arena);
        VkPipelineMultisampleStateCreateInfo.sType(multisampling, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO());
        VkPipelineMultisampleStateCreateInfo.pNext(multisampling, MemorySegment.NULL);
        VkPipelineMultisampleStateCreateInfo.flags(multisampling, 0);
        VkPipelineMultisampleStateCreateInfo.rasterizationSamples(multisampling, 1 /* VK_SAMPLE_COUNT_1_BIT */);

        // Depth Stencil State
        MemorySegment depthStencil = VkPipelineDepthStencilStateCreateInfo.allocate(arena);
        VkPipelineDepthStencilStateCreateInfo.sType(depthStencil, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO());
        VkPipelineDepthStencilStateCreateInfo.pNext(depthStencil, MemorySegment.NULL);
        VkPipelineDepthStencilStateCreateInfo.flags(depthStencil, 0);
        VkPipelineDepthStencilStateCreateInfo.depthTestEnable(depthStencil, depthTest ? 1 : 0);
        VkPipelineDepthStencilStateCreateInfo.depthWriteEnable(depthStencil, depthWrite ? 1 : 0);
        VkPipelineDepthStencilStateCreateInfo.depthCompareOp(depthStencil, depthOp);
        VkPipelineDepthStencilStateCreateInfo.depthBoundsTestEnable(depthStencil, 0);
        VkPipelineDepthStencilStateCreateInfo.stencilTestEnable(depthStencil, 0);
        VkPipelineDepthStencilStateCreateInfo.minDepthBounds(depthStencil, 0.0f);
        VkPipelineDepthStencilStateCreateInfo.maxDepthBounds(depthStencil, 1.0f);

        // Color Blend State (0=None, 1=Standard Alpha, 2=Additive Glow)
        MemorySegment colorBlendAttachment = VkPipelineColorBlendAttachmentState.allocate(arena);
        if (blendMode == BLEND_NONE) {
            VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 0);
        } else if (blendMode == BLEND_ADDITIVE) {
            VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 1);
            VkPipelineColorBlendAttachmentState.srcColorBlendFactor(colorBlendAttachment, 6 /* VK_BLEND_FACTOR_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.dstColorBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.colorBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
            VkPipelineColorBlendAttachmentState.srcAlphaBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.dstAlphaBlendFactor(colorBlendAttachment, 0 /* VK_BLEND_FACTOR_ZERO */);
            VkPipelineColorBlendAttachmentState.alphaBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
        } else {
            VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 1);
            VkPipelineColorBlendAttachmentState.srcColorBlendFactor(colorBlendAttachment, 6 /* VK_BLEND_FACTOR_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.dstColorBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.colorBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
            VkPipelineColorBlendAttachmentState.srcAlphaBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.dstAlphaBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.alphaBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
        }
        VkPipelineColorBlendAttachmentState.colorWriteMask(colorBlendAttachment, 15 /* R | G | B | A */);

        MemorySegment colorBlending = VkPipelineColorBlendStateCreateInfo.allocate(arena);
        VkPipelineColorBlendStateCreateInfo.sType(colorBlending, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO());
        VkPipelineColorBlendStateCreateInfo.pNext(colorBlending, MemorySegment.NULL);
        VkPipelineColorBlendStateCreateInfo.flags(colorBlending, 0);
        VkPipelineColorBlendStateCreateInfo.logicOpEnable(colorBlending, 0);
        VkPipelineColorBlendStateCreateInfo.attachmentCount(colorBlending, 1);
        VkPipelineColorBlendStateCreateInfo.pAttachments(colorBlending, colorBlendAttachment);

        // Dynamic State: Viewport & Scissor
        MemorySegment pDynStates = arena.allocate(MemoryLayout.sequenceLayout(2, Vulkan.C_INT));
        pDynStates.setAtIndex(ValueLayout.JAVA_INT, 0, 0 /* VK_DYNAMIC_STATE_VIEWPORT */);
        pDynStates.setAtIndex(ValueLayout.JAVA_INT, 1, 1 /* VK_DYNAMIC_STATE_SCISSOR */);

        MemorySegment dynamicState = VkPipelineDynamicStateCreateInfo.allocate(arena);
        VkPipelineDynamicStateCreateInfo.sType(dynamicState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO());
        VkPipelineDynamicStateCreateInfo.pNext(dynamicState, MemorySegment.NULL);
        VkPipelineDynamicStateCreateInfo.flags(dynamicState, 0);
        VkPipelineDynamicStateCreateInfo.dynamicStateCount(dynamicState, 2);
        VkPipelineDynamicStateCreateInfo.pDynamicStates(dynamicState, pDynStates);

        // Create Graphics Pipeline (Dynamic Rendering via VkPipelineRenderingCreateInfo when renderPass == NULL)
        MemorySegment pipePNext = MemorySegment.NULL;
        if (renderPass.equals(MemorySegment.NULL)) {
            MemorySegment pColorFmt = arena.allocateFrom(ValueLayout.JAVA_INT, this.colorFormat);
            MemorySegment dynRenderInfo = VkPipelineRenderingCreateInfo.allocate(arena);
            dynRenderInfo.fill((byte) 0);
            VkPipelineRenderingCreateInfo.sType(dynRenderInfo, 1000044002 /* VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO */);
            VkPipelineRenderingCreateInfo.pNext(dynRenderInfo, MemorySegment.NULL);
            VkPipelineRenderingCreateInfo.viewMask(dynRenderInfo, 0);
            VkPipelineRenderingCreateInfo.colorAttachmentCount(dynRenderInfo, 1);
            VkPipelineRenderingCreateInfo.pColorAttachmentFormats(dynRenderInfo, pColorFmt);
            VkPipelineRenderingCreateInfo.depthAttachmentFormat(dynRenderInfo, 126 /* VK_FORMAT_D32_SFLOAT */);
            VkPipelineRenderingCreateInfo.stencilAttachmentFormat(dynRenderInfo, 0);
            pipePNext = dynRenderInfo;
        }

        MemorySegment pipelineInfo = VkGraphicsPipelineCreateInfo.allocate(arena);
        VkGraphicsPipelineCreateInfo.sType(pipelineInfo, Vulkan.VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO());
        VkGraphicsPipelineCreateInfo.pNext(pipelineInfo, pipePNext);
        VkGraphicsPipelineCreateInfo.flags(pipelineInfo, 0);
        VkGraphicsPipelineCreateInfo.stageCount(pipelineInfo, 2);
        VkGraphicsPipelineCreateInfo.pStages(pipelineInfo, stages);
        VkGraphicsPipelineCreateInfo.pVertexInputState(pipelineInfo, vertexInputInfo);
        VkGraphicsPipelineCreateInfo.pInputAssemblyState(pipelineInfo, inputAssembly);
        VkGraphicsPipelineCreateInfo.pTessellationState(pipelineInfo, MemorySegment.NULL);
        VkGraphicsPipelineCreateInfo.pViewportState(pipelineInfo, viewportState);
        VkGraphicsPipelineCreateInfo.pRasterizationState(pipelineInfo, rasterizer);
        VkGraphicsPipelineCreateInfo.pMultisampleState(pipelineInfo, multisampling);
        VkGraphicsPipelineCreateInfo.pDepthStencilState(pipelineInfo, depthStencil);
        VkGraphicsPipelineCreateInfo.pColorBlendState(pipelineInfo, colorBlending);
        VkGraphicsPipelineCreateInfo.pDynamicState(pipelineInfo, dynamicState);
        VkGraphicsPipelineCreateInfo.layout(pipelineInfo, pipelineLayout);
        VkGraphicsPipelineCreateInfo.renderPass(pipelineInfo, renderPass);
        VkGraphicsPipelineCreateInfo.subpass(pipelineInfo, 0);
        VkGraphicsPipelineCreateInfo.basePipelineHandle(pipelineInfo, MemorySegment.NULL);
        VkGraphicsPipelineCreateInfo.basePipelineIndex(pipelineInfo, -1);

        MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        int res = Vulkan.vkCreateGraphicsPipelines(device, pipeCache, 1, pipelineInfo, vkAlloc, pPipe);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateGraphicsPipelines failed: " + res);
        }
        return MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
    }

    private void createDepthResources(int width, int height, Arena arena, MemorySegment vkAlloc) {
        if (this.physicalDevice.equals(MemorySegment.NULL)) {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.getPhysicalDeviceInfo() != null) {
                this.physicalDevice = ctx.getPhysicalDeviceInfo().device();
            }
        }
        MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
        VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
        VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
        VkImageCreateInfo.flags(imgInfo, 0);
        VkImageCreateInfo.imageType(imgInfo, 1 /* VK_IMAGE_TYPE_2D */);
        VkImageCreateInfo.format(imgInfo, 126 /* VK_FORMAT_D32_SFLOAT */);

        MemorySegment extent = VkImageCreateInfo.extent(imgInfo);
        VkExtent3D.width(extent, Math.max(width, 1));
        VkExtent3D.height(extent, Math.max(height, 1));
        VkExtent3D.depth(extent, 1);

        VkImageCreateInfo.mipLevels(imgInfo, 1);
        VkImageCreateInfo.arrayLayers(imgInfo, 1);
        VkImageCreateInfo.samples(imgInfo, 1);
        VkImageCreateInfo.tiling(imgInfo, 0 /* VK_IMAGE_TILING_OPTIMAL */);
        VkImageCreateInfo.usage(imgInfo, 32 /* VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT */);
        VkImageCreateInfo.sharingMode(imgInfo, 0);
        VkImageCreateInfo.initialLayout(imgInfo, 0);

        MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateImage depth failed: " + res);
        }
        this.depthImage = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
        Vulkan.vkGetImageMemoryRequirements(device, this.depthImage, memReqs);
        int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 1 /* DEVICE_LOCAL */, arena);
        if (memType < 0) memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 0, arena);

        MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
        VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
        VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
        VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(memReqs));
        VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);

        MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
        res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkAllocateMemory depth failed: " + res);
        }
        this.depthMemory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
        Vulkan.vkBindImageMemory(device, this.depthImage, this.depthMemory, 0L);

        MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
        VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
        VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
        VkImageViewCreateInfo.flags(viewInfo, 0);
        VkImageViewCreateInfo.image(viewInfo, this.depthImage);
        VkImageViewCreateInfo.viewType(viewInfo, 1 /* VK_IMAGE_VIEW_TYPE_2D */);
        VkImageViewCreateInfo.format(viewInfo, 126 /* VK_FORMAT_D32_SFLOAT */);

        MemorySegment subres = VkImageViewCreateInfo.subresourceRange(viewInfo);
        VkImageSubresourceRange.aspectMask(subres, 2 /* VK_IMAGE_ASPECT_DEPTH_BIT */);
        VkImageSubresourceRange.baseMipLevel(subres, 0);
        VkImageSubresourceRange.levelCount(subres, 1);
        VkImageSubresourceRange.baseArrayLayer(subres, 0);
        VkImageSubresourceRange.layerCount(subres, 1);

        MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
        res = Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateImageView depth failed: " + res);
        }
        this.depthImageView = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
    }

    private int findMemoryType(int typeFilter, int properties, Arena arena) {
        if (physicalDevice.equals(MemorySegment.NULL)) return 0;
        MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
        Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);
        int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
        MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);
        for (int i = 0; i < typeCount; i++) {
            if ((typeFilter & (1 << i)) != 0) {
                MemorySegment slice = VkMemoryType.asSlice(memTypes, i);
                if ((VkMemoryType.propertyFlags(slice) & properties) == properties) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void destroyDepthResources(MemorySegment vkAlloc) {
        if (!device.equals(MemorySegment.NULL)) {
            if (!depthImageView.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImageView(device, depthImageView, vkAlloc);
                depthImageView = MemorySegment.NULL;
            }
            if (!depthImage.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImage(device, depthImage, vkAlloc);
                Vulkan.vkFreeMemory(device, depthMemory, vkAlloc);
                depthImage = MemorySegment.NULL;
                depthMemory = MemorySegment.NULL;
            }
        }
    }

    public synchronized void createFramebuffers(List<MemorySegment> imageViews, int width, int height) {
        destroyFramebuffers();
        this.swapchainImageViews.clear();
        if (imageViews != null) {
            this.swapchainImageViews.addAll(imageViews);
        }
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            destroyDepthResources(vkAlloc);
            createDepthResources(width, height, arena, vkAlloc);

            if (renderPass.equals(MemorySegment.NULL)) {
                return; // Dynamic Rendering renders directly to VkImageView without VkFramebuffer objects
            }

            for (MemorySegment view : imageViews) {
                MemorySegment pAttachments = arena.allocate(MemoryLayout.sequenceLayout(2, Vulkan.C_POINTER));
                pAttachments.setAtIndex(ValueLayout.JAVA_LONG, 0, view.address());
                pAttachments.setAtIndex(ValueLayout.JAVA_LONG, 1, depthImageView.address());

                MemorySegment fbInfo = VkFramebufferCreateInfo.allocate(arena);
                VkFramebufferCreateInfo.sType(fbInfo, Vulkan.VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO());
                VkFramebufferCreateInfo.pNext(fbInfo, MemorySegment.NULL);
                VkFramebufferCreateInfo.flags(fbInfo, 0);
                VkFramebufferCreateInfo.renderPass(fbInfo, renderPass);
                VkFramebufferCreateInfo.attachmentCount(fbInfo, 2);
                VkFramebufferCreateInfo.pAttachments(fbInfo, pAttachments);
                VkFramebufferCreateInfo.width(fbInfo, width);
                VkFramebufferCreateInfo.height(fbInfo, height);
                VkFramebufferCreateInfo.layers(fbInfo, 1);

                MemorySegment pFb = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateFramebuffer(device, fbInfo, vkAlloc, pFb);
                if (res != Vulkan.VK_SUCCESS()) {
                    throw new IllegalStateException("vkCreateFramebuffer failed: " + res);
                }
                framebuffers.add(MemorySegment.ofAddress(pFb.get(ValueLayout.JAVA_LONG, 0)));
            }
        }
    }

    private void destroyFramebuffers() {
        if (!device.equals(MemorySegment.NULL) && !framebuffers.isEmpty()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            for (MemorySegment fb : framebuffers) {
                if (!fb.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyFramebuffer(device, fb, vkAlloc);
                }
            }
            framebuffers.clear();
        }
    }

    private MemorySegment createShaderModule(MemorySegment device, byte[] spvBytes, Arena arena, MemorySegment vkAlloc) {
        MemorySegment pCode = arena.allocate(spvBytes.length, 4);
        MemorySegment.copy(MemorySegment.ofArray(spvBytes), 0L, pCode, 0L, spvBytes.length);

        MemorySegment info = VkShaderModuleCreateInfo.allocate(arena);
        VkShaderModuleCreateInfo.sType(info, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
        VkShaderModuleCreateInfo.pNext(info, MemorySegment.NULL);
        VkShaderModuleCreateInfo.flags(info, 0);
        VkShaderModuleCreateInfo.codeSize(info, spvBytes.length);
        VkShaderModuleCreateInfo.pCode(info, pCode);

        MemorySegment pMod = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateShaderModule(device, info, vkAlloc, pMod);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateShaderModule failed: " + res);
        }
        return MemorySegment.ofAddress(pMod.get(ValueLayout.JAVA_LONG, 0));
    }

    public boolean isInitialized() { return initialized; }
    public MemorySegment getRenderPass() { return renderPass; }
    public MemorySegment getPipelineLayout() { return pipelineLayout; }
    public MemorySegment getPipeline() { return pipeline; }
    public MemorySegment getFramebuffer(int imageIndex) {
        if (imageIndex >= 0 && imageIndex < framebuffers.size()) {
            return framebuffers.get(imageIndex);
        }
        return MemorySegment.NULL;
    }

    public MemorySegment getColorImageView(int imageIndex) {
        if (imageIndex >= 0 && imageIndex < swapchainImageViews.size()) {
            return swapchainImageViews.get(imageIndex);
        }
        return MemorySegment.NULL;
    }

    public MemorySegment getDepthImage() {
        return depthImage;
    }

    public MemorySegment getDepthImageView() {
        return depthImageView;
    }
    public int getWidth() { return currentWidth; }
    public int getHeight() { return currentHeight; }

    public int getColorFormat() {
        return colorFormat;
    }

    /**
     * Zero-allocation overload of {@link #beginDynamicRendering} using persistent TBBMalloc structs.
     */
    public void beginDynamicRendering(
            MemorySegment cmd,
            MemorySegment colorImageView,
            MemorySegment depthImageView,
            int width,
            int height,
            boolean clearColor,
            float r, float g, float b, float a,
            boolean clearDepth) {
        if (!VulkanContext.getInstance().isDynamicRenderingEnabled()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || colorImageView == null || colorImageView.equals(MemorySegment.NULL)) {
            return;
        }
        if (pDynColorAtt == null) {
            pDynColorAtt = VkRenderingAttachmentInfo.allocate(persistentDynArena);
            pDynColorAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(pDynColorAtt, 1000044001);
            VkRenderingAttachmentInfo.imageLayout(pDynColorAtt, 2);
            VkRenderingAttachmentInfo.storeOp(pDynColorAtt, 0);

            pDynDepthAtt = VkRenderingAttachmentInfo.allocate(persistentDynArena);
            pDynDepthAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(pDynDepthAtt, 1000044001);
            VkRenderingAttachmentInfo.imageLayout(pDynDepthAtt, 3);
            VkRenderingAttachmentInfo.storeOp(pDynDepthAtt, 0);

            pDynRenderInfo = VkRenderingInfo.allocate(persistentDynArena);
            pDynRenderInfo.fill((byte) 0);
            VkRenderingInfo.sType(pDynRenderInfo, 1000044000);
            VkRenderingInfo.layerCount(pDynRenderInfo, 1);
            VkRenderingInfo.colorAttachmentCount(pDynRenderInfo, 1);
        }
        VkRenderingAttachmentInfo.imageView(pDynColorAtt, colorImageView);
        VkRenderingAttachmentInfo.loadOp(pDynColorAtt, clearColor ? 1 : 0);
        if (clearColor) {
            MemorySegment cf = VkClearColorValue.float32(VkClearValue.color(VkRenderingAttachmentInfo.clearValue(pDynColorAtt)));
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 0, r);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 1, g);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 2, b);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 3, a);
        }
        boolean hasDepth = depthImageView != null && !depthImageView.equals(MemorySegment.NULL);
        if (hasDepth) {
            VkRenderingAttachmentInfo.imageView(pDynDepthAtt, depthImageView);
            VkRenderingAttachmentInfo.loadOp(pDynDepthAtt, clearDepth ? 1 : 0);
            if (clearDepth) {
                MemorySegment dcv = VkRenderingAttachmentInfo.clearValue(pDynDepthAtt);
                VkClearDepthStencilValue.depth(VkClearValue.depthStencil(dcv), 1.0f);
                VkClearDepthStencilValue.stencil(VkClearValue.depthStencil(dcv), 0);
            }
        }
        MemorySegment area = VkRenderingInfo.renderArea(pDynRenderInfo);
        VkOffset2D.x(VkRect2D.offset(area), 0);
        VkOffset2D.y(VkRect2D.offset(area), 0);
        VkExtent2D.width(VkRect2D.extent(area), Math.max(1, width));
        VkExtent2D.height(VkRect2D.extent(area), Math.max(1, height));
        VkRenderingInfo.pColorAttachments(pDynRenderInfo, pDynColorAtt);
        VkRenderingInfo.pDepthAttachment(pDynRenderInfo, hasDepth ? pDynDepthAtt : MemorySegment.NULL);
        Vulkan.vkCmdBeginRendering(cmd, pDynRenderInfo);
    }

    /**
     * Begins Vulkan 1.3 Dynamic Rendering ({@code vkCmdBeginRendering}) bypassing legacy {@code VkRenderPass}/{@code VkFramebuffer}
     * overhead when {@link VulkanContext#isDynamicRenderingEnabled()} is active.
     */
    public void beginDynamicRendering(
            MemorySegment cmd,
            MemorySegment colorImageView,
            MemorySegment depthImageView,
            int width,
            int height,
            boolean clearColor,
            float r, float g, float b, float a,
            boolean clearDepth,
            Arena arena) {
        if (!VulkanContext.getInstance().isDynamicRenderingEnabled()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || colorImageView == null || colorImageView.equals(MemorySegment.NULL)) {
            return;
        }
        MemorySegment colorAtt = VkRenderingAttachmentInfo.allocate(arena);
        colorAtt.fill((byte) 0);
        VkRenderingAttachmentInfo.sType(colorAtt, 1000044001 /* VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO */);
        VkRenderingAttachmentInfo.imageView(colorAtt, colorImageView);
        VkRenderingAttachmentInfo.imageLayout(colorAtt, 2 /* VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL */);
        VkRenderingAttachmentInfo.loadOp(colorAtt, clearColor ? 1 /* CLEAR */ : 0 /* LOAD */);
        VkRenderingAttachmentInfo.storeOp(colorAtt, 0 /* STORE */);
        if (clearColor) {
            MemorySegment cv = VkRenderingAttachmentInfo.clearValue(colorAtt);
            MemorySegment cf = VkClearColorValue.float32(VkClearValue.color(cv));
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 0, r);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 1, g);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 2, b);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 3, a);
        }

        MemorySegment depthAtt = MemorySegment.NULL;
        if (depthImageView != null && !depthImageView.equals(MemorySegment.NULL)) {
            depthAtt = VkRenderingAttachmentInfo.allocate(arena);
            depthAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(depthAtt, 1000044001 /* VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO */);
            VkRenderingAttachmentInfo.imageView(depthAtt, depthImageView);
            VkRenderingAttachmentInfo.imageLayout(depthAtt, 3 /* VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);
            VkRenderingAttachmentInfo.loadOp(depthAtt, clearDepth ? 1 /* CLEAR */ : 0 /* LOAD */);
            VkRenderingAttachmentInfo.storeOp(depthAtt, 0 /* STORE */);
            if (clearDepth) {
                MemorySegment dcv = VkRenderingAttachmentInfo.clearValue(depthAtt);
                VkClearDepthStencilValue.depth(VkClearValue.depthStencil(dcv), 1.0f);
                VkClearDepthStencilValue.stencil(VkClearValue.depthStencil(dcv), 0);
            }
        }

        MemorySegment rInfo = VkRenderingInfo.allocate(arena);
        rInfo.fill((byte) 0);
        VkRenderingInfo.sType(rInfo, 1000044000 /* VK_STRUCTURE_TYPE_RENDERING_INFO */);
        MemorySegment area = VkRenderingInfo.renderArea(rInfo);
        VkOffset2D.x(VkRect2D.offset(area), 0);
        VkOffset2D.y(VkRect2D.offset(area), 0);
        VkExtent2D.width(VkRect2D.extent(area), Math.max(1, width));
        VkExtent2D.height(VkRect2D.extent(area), Math.max(1, height));
        VkRenderingInfo.layerCount(rInfo, 1);
        VkRenderingInfo.colorAttachmentCount(rInfo, 1);
        VkRenderingInfo.pColorAttachments(rInfo, colorAtt);
        VkRenderingInfo.pDepthAttachment(rInfo, depthAtt);
        Vulkan.vkCmdBeginRendering(cmd, rInfo);
    }

    public void endDynamicRendering(MemorySegment cmd) {
        if (VulkanContext.getInstance().isDynamicRenderingEnabled()
                && cmd != null && !cmd.equals(MemorySegment.NULL)) {
            Vulkan.vkCmdEndRendering(cmd);
        }
    }

    /**
     * Live-reloads UI/composite shader modules and graphics pipeline variants when
     * {@code JZVideoConfig.shaderCompileType} switches between precompiled {@code .spv} and runtime JIT.
     */
    public synchronized void reloadShaders(int compileMode) {
        String currentMacroSig = net.chiretallyn.jing_zero.shader.JingZeroShaderSources.getActiveMacroSignature();
        boolean macroChangedInJit = (compileMode == 1) && !currentMacroSig.equals(activeMacroSignature);
        if (!initialized || device.equals(MemorySegment.NULL)
                || (compileMode == activeCompileMode && !macroChangedInJit)) {
            return;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            Vulkan.vkDeviceWaitIdle(device);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            for (MemorySegment pipe : pipelineVariants.values()) {
                if (pipe != null && !pipe.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyPipeline(device, pipe, vkAlloc);
                }
            }
            pipelineVariants.clear();
            pipeline = MemorySegment.NULL;
            if (!vertModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, vertModule, vkAlloc);
                vertModule = MemorySegment.NULL;
            }
            if (!fragModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, fragModule, vkAlloc);
                fragModule = MemorySegment.NULL;
            }

            boolean preferJit = (compileMode == 1);
            byte[] vertBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_vert.spv", preferJit);
            byte[] fragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_frag.spv", preferJit);
            this.vertModule = createShaderModule(device, vertBytes, arena, vkAlloc);
            this.fragModule = createShaderModule(device, fragBytes, arena, vkAlloc);
            this.activeCompileMode = compileMode;
            this.activeMacroSignature = currentMacroSig;
            this.pipeline = getOrCreatePipeline(makeStateKey(BLEND_ALPHA, false, false, 3));
            destroyMeshletPipelineAndModules(vkAlloc);
            initMeshletPipeline(compileMode, arena, vkAlloc);
            LOGGER.info("[VulkanGraphicsPipeline] Live-reloaded graphics shaders (mode={}).", preferJit ? "JIT" : "SPV");
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Live shader reload skipped: {}", t.getMessage());
        }
    }

    public synchronized void dispatchMeshTasks(MemorySegment cmd, int groupCountX, int groupCountY, int groupCountZ) {
        if (VulkanContext.getInstance().isMeshShaderEnabled()
                && cmd != null && !cmd.equals(MemorySegment.NULL)
                && groupCountX > 0 && groupCountY > 0 && groupCountZ > 0) {
            Vulkan.vkCmdDrawMeshTasksEXT(cmd, groupCountX, groupCountY, groupCountZ);
        }
    }

    public synchronized void dispatchMeshTasksIndirectCount(
            MemorySegment cmd,
            MemorySegment taskBuffer,
            long offset,
            MemorySegment countBuffer,
            long countOffset,
            int maxDrawCount,
            int stride) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isMeshShaderEnabled() || cmd == null || cmd.equals(MemorySegment.NULL)
                || taskBuffer == null || taskBuffer.equals(MemorySegment.NULL)
                || countBuffer == null || countBuffer.equals(MemorySegment.NULL)
                || maxDrawCount <= 0) {
            return;
        }
        MemorySegment pfn = ctx.getDeviceProc("vkCmdDrawMeshTasksIndirectCountEXT");
        if (pfn != null && !pfn.equals(MemorySegment.NULL)) {
            PFN_vkCmdDrawMeshTasksIndirectCountEXT.invoke(
                    pfn, cmd, taskBuffer, offset, countBuffer, countOffset, maxDrawCount, stride);
        } else {
            Vulkan.vkCmdDrawMeshTasksEXT(cmd, maxDrawCount, 1, 1);
        }
    }

    public boolean isMeshletPipelineReady() {
        return VulkanContext.getInstance().isMeshShaderEnabled()
                && !meshletPipeline.equals(MemorySegment.NULL)
                && !meshletPipelineLayout.equals(MemorySegment.NULL);
    }

    public MemorySegment getMeshletDescriptorSetLayout() {
        return meshletDescriptorSetLayout;
    }

    public MemorySegment getMeshletPipelineLayout() {
        return meshletPipelineLayout;
    }

    public synchronized boolean hasQueuedMeshlets() {
        return queuedMeshletCount > 0;
    }

    public synchronized void clearQueuedMeshlets() {
        queuedMeshletCount = 0;
        queuedMeshletVertCount = 0;
        queuedMeshletPrimCount = 0;
        queuedMeshletTextureId = 0;
    }

    private void initMeshletPipeline(int compileMode, Arena arena, MemorySegment vkAlloc) {
        if (!VulkanContext.getInstance().isMeshShaderEnabled()
                || (!VulkanContext.getInstance().isDynamicRenderingEnabled() && renderPass.equals(MemorySegment.NULL))) {
            return;
        }
        try {
            boolean preferJit = (compileMode == 1);
            byte[] taskBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/08_terrain_meshlet_task.spv", preferJit);
            byte[] meshBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/08_terrain_meshlet_mesh.spv", preferJit);
            byte[] mFragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/09_terrain_meshlet_frag.spv", preferJit);

            this.meshletTaskModule = createShaderModule(device, taskBytes, arena, vkAlloc);
            this.meshletMeshModule = createShaderModule(device, meshBytes, arena, vkAlloc);
            this.meshletFragModule = createShaderModule(device, mFragBytes, arena, vkAlloc);

            if (meshletDescriptorSetLayout.equals(MemorySegment.NULL)) {
                MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(4, arena);
                int[] stages = {MESHLET_STAGE_BITS, 0x80 /* MESH_BIT_EXT */, 0x80 /* MESH_BIT_EXT */, MESHLET_STAGE_BITS | 0x10 /* FRAGMENT_BIT */};
                int[] types = {7, 7, 7, 6 /* UNIFORM_BUFFER */};
                for (int i = 0; i < 4; i++) {
                    MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(bindings, i);
                    VkDescriptorSetLayoutBinding.binding(b, i);
                    VkDescriptorSetLayoutBinding.descriptorType(b, types[i]);
                    VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
                    VkDescriptorSetLayoutBinding.stageFlags(b, stages[i]);
                    VkDescriptorSetLayoutBinding.pImmutableSamplers(b, MemorySegment.NULL);
                }
                MemorySegment setInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
                VkDescriptorSetLayoutCreateInfo.sType(setInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
                VkDescriptorSetLayoutCreateInfo.pNext(setInfo, MemorySegment.NULL);
                VkDescriptorSetLayoutCreateInfo.flags(setInfo, 0);
                VkDescriptorSetLayoutCreateInfo.bindingCount(setInfo, 4);
                VkDescriptorSetLayoutCreateInfo.pBindings(setInfo, bindings);
                MemorySegment pSetLayout = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateDescriptorSetLayout(device, setInfo, vkAlloc, pSetLayout);
                if (res != Vulkan.VK_SUCCESS()) {
                    throw new IllegalStateException("vkCreateDescriptorSetLayout(meshlet) failed: " + res);
                }
                this.meshletDescriptorSetLayout = MemorySegment.ofAddress(pSetLayout.get(ValueLayout.JAVA_LONG, 0));
            }

            if (meshletPipelineLayout.equals(MemorySegment.NULL)) {
                MemorySegment texSetLayout = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager
                        .getInstance().getDescriptorSetLayout();
                MemorySegment pbrSetLayout = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager
                        .getInstance().getSet1DescriptorSetLayout();
                boolean hasTexSet = texSetLayout != null && !texSetLayout.equals(MemorySegment.NULL);
                boolean hasPbrSet = hasTexSet && pbrSetLayout != null && !pbrSetLayout.equals(MemorySegment.NULL);
                MemorySegment pSetLayouts = hasPbrSet
                        ? arena.allocateFrom(ValueLayout.JAVA_LONG, meshletDescriptorSetLayout.address(), texSetLayout.address(), pbrSetLayout.address())
                        : (hasTexSet
                        ? arena.allocateFrom(ValueLayout.JAVA_LONG, meshletDescriptorSetLayout.address(), texSetLayout.address())
                        : arena.allocateFrom(ValueLayout.JAVA_LONG, meshletDescriptorSetLayout.address()));
                MemorySegment pushRange = VkPushConstantRange.allocate(arena);
                VkPushConstantRange.stageFlags(pushRange, MESHLET_STAGE_BITS);
                VkPushConstantRange.offset(pushRange, 0);
                VkPushConstantRange.size(pushRange, 164); // mat4 viewProj (64) + vec4 frustumPlanes[6] (96) + uint meshletCount (4)

                MemorySegment layoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
                VkPipelineLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
                VkPipelineLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
                VkPipelineLayoutCreateInfo.flags(layoutInfo, 0);
                VkPipelineLayoutCreateInfo.setLayoutCount(layoutInfo, hasPbrSet ? 3 : (hasTexSet ? 2 : 1));
                VkPipelineLayoutCreateInfo.pSetLayouts(layoutInfo, pSetLayouts);
                VkPipelineLayoutCreateInfo.pushConstantRangeCount(layoutInfo, 1);
                VkPipelineLayoutCreateInfo.pPushConstantRanges(layoutInfo, pushRange);

                MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreatePipelineLayout(device, layoutInfo, vkAlloc, pLayout);
                if (res != Vulkan.VK_SUCCESS()) {
                    throw new IllegalStateException("vkCreatePipelineLayout(meshlet) failed: " + res);
                }
                this.meshletPipelineLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));
            }

            MemorySegment stages = VkPipelineShaderStageCreateInfo.allocateArray(3, arena);
            int[] stageFlags = {0x40 /* TASK_BIT_EXT */, 0x80 /* MESH_BIT_EXT */, 0x10 /* FRAGMENT_BIT */};
            MemorySegment[] mods = {meshletTaskModule, meshletMeshModule, meshletFragModule};
            MemorySegment entryName = arena.allocateFrom("main");
            for (int i = 0; i < 3; i++) {
                MemorySegment st = VkPipelineShaderStageCreateInfo.asSlice(stages, i);
                VkPipelineShaderStageCreateInfo.sType(st, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
                VkPipelineShaderStageCreateInfo.pNext(st, MemorySegment.NULL);
                VkPipelineShaderStageCreateInfo.flags(st, 0);
                VkPipelineShaderStageCreateInfo.stage(st, stageFlags[i]);
                VkPipelineShaderStageCreateInfo.module(st, mods[i]);
                VkPipelineShaderStageCreateInfo.pName(st, entryName);
                VkPipelineShaderStageCreateInfo.pSpecializationInfo(st, MemorySegment.NULL);
            }

            MemorySegment viewportState = VkPipelineViewportStateCreateInfo.allocate(arena);
            VkPipelineViewportStateCreateInfo.sType(viewportState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO());
            VkPipelineViewportStateCreateInfo.pNext(viewportState, MemorySegment.NULL);
            VkPipelineViewportStateCreateInfo.flags(viewportState, 0);
            VkPipelineViewportStateCreateInfo.viewportCount(viewportState, 1);
            VkPipelineViewportStateCreateInfo.pViewports(viewportState, MemorySegment.NULL);
            VkPipelineViewportStateCreateInfo.scissorCount(viewportState, 1);
            VkPipelineViewportStateCreateInfo.pScissors(viewportState, MemorySegment.NULL);

            MemorySegment rasterizer = VkPipelineRasterizationStateCreateInfo.allocate(arena);
            VkPipelineRasterizationStateCreateInfo.sType(rasterizer, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO());
            VkPipelineRasterizationStateCreateInfo.pNext(rasterizer, MemorySegment.NULL);
            VkPipelineRasterizationStateCreateInfo.flags(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.depthClampEnable(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.rasterizerDiscardEnable(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.polygonMode(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.cullMode(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.frontFace(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.depthBiasEnable(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.lineWidth(rasterizer, 1.0f);

            MemorySegment multisampling = VkPipelineMultisampleStateCreateInfo.allocate(arena);
            VkPipelineMultisampleStateCreateInfo.sType(multisampling, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO());
            VkPipelineMultisampleStateCreateInfo.pNext(multisampling, MemorySegment.NULL);
            VkPipelineMultisampleStateCreateInfo.flags(multisampling, 0);
            VkPipelineMultisampleStateCreateInfo.rasterizationSamples(multisampling, 1);

            MemorySegment depthStencil = VkPipelineDepthStencilStateCreateInfo.allocate(arena);
            VkPipelineDepthStencilStateCreateInfo.sType(depthStencil, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO());
            VkPipelineDepthStencilStateCreateInfo.pNext(depthStencil, MemorySegment.NULL);
            VkPipelineDepthStencilStateCreateInfo.flags(depthStencil, 0);
            VkPipelineDepthStencilStateCreateInfo.depthTestEnable(depthStencil, 1);
            VkPipelineDepthStencilStateCreateInfo.depthWriteEnable(depthStencil, 1);
            VkPipelineDepthStencilStateCreateInfo.depthCompareOp(depthStencil, 3 /* VK_COMPARE_OP_LESS_OR_EQUAL */);
            VkPipelineDepthStencilStateCreateInfo.depthBoundsTestEnable(depthStencil, 0);
            VkPipelineDepthStencilStateCreateInfo.stencilTestEnable(depthStencil, 0);
            VkPipelineDepthStencilStateCreateInfo.minDepthBounds(depthStencil, 0.0f);
            VkPipelineDepthStencilStateCreateInfo.maxDepthBounds(depthStencil, 1.0f);

            MemorySegment colorAtt = VkPipelineColorBlendAttachmentState.allocate(arena);
            VkPipelineColorBlendAttachmentState.blendEnable(colorAtt, 0);
            VkPipelineColorBlendAttachmentState.colorWriteMask(colorAtt, 15);

            MemorySegment colorBlending = VkPipelineColorBlendStateCreateInfo.allocate(arena);
            VkPipelineColorBlendStateCreateInfo.sType(colorBlending, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO());
            VkPipelineColorBlendStateCreateInfo.pNext(colorBlending, MemorySegment.NULL);
            VkPipelineColorBlendStateCreateInfo.flags(colorBlending, 0);
            VkPipelineColorBlendStateCreateInfo.logicOpEnable(colorBlending, 0);
            VkPipelineColorBlendStateCreateInfo.attachmentCount(colorBlending, 1);
            VkPipelineColorBlendStateCreateInfo.pAttachments(colorBlending, colorAtt);

            MemorySegment pDynStates = arena.allocateFrom(ValueLayout.JAVA_INT, 0 /* VIEWPORT */, 1 /* SCISSOR */);
            MemorySegment dynamicState = VkPipelineDynamicStateCreateInfo.allocate(arena);
            VkPipelineDynamicStateCreateInfo.sType(dynamicState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO());
            VkPipelineDynamicStateCreateInfo.pNext(dynamicState, MemorySegment.NULL);
            VkPipelineDynamicStateCreateInfo.flags(dynamicState, 0);
            VkPipelineDynamicStateCreateInfo.dynamicStateCount(dynamicState, 2);
            VkPipelineDynamicStateCreateInfo.pDynamicStates(dynamicState, pDynStates);

            MemorySegment meshletPNext = MemorySegment.NULL;
            if (renderPass.equals(MemorySegment.NULL)) {
                MemorySegment pColorFmt = arena.allocateFrom(ValueLayout.JAVA_INT, this.colorFormat);
                MemorySegment dynRenderInfo = VkPipelineRenderingCreateInfo.allocate(arena);
                dynRenderInfo.fill((byte) 0);
                VkPipelineRenderingCreateInfo.sType(dynRenderInfo, 1000044002 /* VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO */);
                VkPipelineRenderingCreateInfo.pNext(dynRenderInfo, MemorySegment.NULL);
                VkPipelineRenderingCreateInfo.viewMask(dynRenderInfo, 0);
                VkPipelineRenderingCreateInfo.colorAttachmentCount(dynRenderInfo, 1);
                VkPipelineRenderingCreateInfo.pColorAttachmentFormats(dynRenderInfo, pColorFmt);
                VkPipelineRenderingCreateInfo.depthAttachmentFormat(dynRenderInfo, 126 /* VK_FORMAT_D32_SFLOAT */);
                VkPipelineRenderingCreateInfo.stencilAttachmentFormat(dynRenderInfo, 0);
                meshletPNext = dynRenderInfo;
            }

            MemorySegment pInfo = VkGraphicsPipelineCreateInfo.allocate(arena);
            VkGraphicsPipelineCreateInfo.sType(pInfo, Vulkan.VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO());
            VkGraphicsPipelineCreateInfo.pNext(pInfo, meshletPNext);
            VkGraphicsPipelineCreateInfo.flags(pInfo, 0);
            VkGraphicsPipelineCreateInfo.stageCount(pInfo, 3);
            VkGraphicsPipelineCreateInfo.pStages(pInfo, stages);
            VkGraphicsPipelineCreateInfo.pVertexInputState(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.pInputAssemblyState(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.pTessellationState(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.pViewportState(pInfo, viewportState);
            VkGraphicsPipelineCreateInfo.pRasterizationState(pInfo, rasterizer);
            VkGraphicsPipelineCreateInfo.pMultisampleState(pInfo, multisampling);
            VkGraphicsPipelineCreateInfo.pDepthStencilState(pInfo, depthStencil);
            VkGraphicsPipelineCreateInfo.pColorBlendState(pInfo, colorBlending);
            VkGraphicsPipelineCreateInfo.pDynamicState(pInfo, dynamicState);
            VkGraphicsPipelineCreateInfo.layout(pInfo, meshletPipelineLayout);
            VkGraphicsPipelineCreateInfo.renderPass(pInfo, renderPass);
            VkGraphicsPipelineCreateInfo.subpass(pInfo, 0);
            VkGraphicsPipelineCreateInfo.basePipelineHandle(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.basePipelineIndex(pInfo, -1);

            MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
            MemorySegment pipeCache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
            int res = Vulkan.vkCreateGraphicsPipelines(device, pipeCache, 1, pInfo, vkAlloc, pPipe);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("vkCreateGraphicsPipelines(meshlet) failed: " + res);
            }
            this.meshletPipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
            LOGGER.info("[VulkanGraphicsPipeline] VK_EXT_mesh_shader terrain pipeline initialized (08_terrain_meshlet_task/mesh + 09_terrain_meshlet_frag).");
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Meshlet pipeline init skipped: {}", t.getMessage());
            destroyMeshletPipelineAndModules(vkAlloc);
        }
    }

    private synchronized boolean ensureMeshletStorageBuffers() {
        if (meshletBuffersAllocated) {
            return !meshletDescriptorSet.equals(MemorySegment.NULL);
        }
        if (!isMeshletPipelineReady()) {
            return false;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            VulkanContext ctx = VulkanContext.getInstance();
            long descBytes = (long) MESHLET_MAX_MESHLETS * 32L;
            long vertBytes = (long) MESHLET_MAX_VERTICES * 64L;
            long primBytes = (long) MESHLET_MAX_PRIMITIVES * 4L;
            long sceneUboBytes = 112L;

            meshletDescCarrier = ctx.allocateStreamingBuffer(descBytes, 32 /* STORAGE_BUFFER */).carrier();
            meshletVertCarrier = ctx.allocateStreamingBuffer(vertBytes, 32 /* STORAGE_BUFFER */).carrier();
            meshletPrimCarrier = ctx.allocateStreamingBuffer(primBytes, 32 /* STORAGE_BUFFER */).carrier();
            meshletSceneUboCarrier = ctx.allocateStreamingBuffer(sceneUboBytes, 16 /* UNIFORM_BUFFER */).carrier();

            meshletDescMapped = mapMeshletBuffer(meshletDescCarrier, descBytes, arena);
            meshletVertMapped = mapMeshletBuffer(meshletVertCarrier, vertBytes, arena);
            meshletPrimMapped = mapMeshletBuffer(meshletPrimCarrier, primBytes, arena);
            meshletSceneUboMapped = mapMeshletBuffer(meshletSceneUboCarrier, sceneUboBytes, arena);

            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            MemorySegment poolSizes = VkDescriptorPoolSize.allocateArray(2, arena);
            MemorySegment ps0 = VkDescriptorPoolSize.asSlice(poolSizes, 0);
            VkDescriptorPoolSize.type(ps0, 7 /* VK_DESCRIPTOR_TYPE_STORAGE_BUFFER */);
            VkDescriptorPoolSize.descriptorCount(ps0, 3);
            MemorySegment ps1 = VkDescriptorPoolSize.asSlice(poolSizes, 1);
            VkDescriptorPoolSize.type(ps1, 6 /* VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER */);
            VkDescriptorPoolSize.descriptorCount(ps1, 1);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkDescriptorPoolCreateInfo.flags(poolInfo, 0);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, 1);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 2);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSizes);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            meshletDescriptorPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
            VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
            VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, meshletDescriptorPool);
            VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, 1);
            VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, meshletDescriptorSetLayout.address()));

            MemorySegment pSet = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSet) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            meshletDescriptorSet = MemorySegment.ofAddress(pSet.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment bufInfos = VkDescriptorBufferInfo.allocateArray(4, arena);
            MemorySegment writes = VkWriteDescriptorSet.allocateArray(4, arena);
            MemorySegment[] bufs = {meshletDescCarrier.buffer(), meshletVertCarrier.buffer(), meshletPrimCarrier.buffer(), meshletSceneUboCarrier.buffer()};
            long[] sizes = {descBytes, vertBytes, primBytes, sceneUboBytes};
            int[] dTypes = {7, 7, 7, 6};
            for (int i = 0; i < 4; i++) {
                MemorySegment bi = VkDescriptorBufferInfo.asSlice(bufInfos, i);
                VkDescriptorBufferInfo.buffer(bi, bufs[i]);
                VkDescriptorBufferInfo.offset(bi, 0L);
                VkDescriptorBufferInfo.range(bi, sizes[i]);

                MemorySegment w = VkWriteDescriptorSet.asSlice(writes, i);
                VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(w, meshletDescriptorSet);
                VkWriteDescriptorSet.dstBinding(w, i);
                VkWriteDescriptorSet.dstArrayElement(w, 0);
                VkWriteDescriptorSet.descriptorCount(w, 1);
                VkWriteDescriptorSet.descriptorType(w, dTypes[i]);
                VkWriteDescriptorSet.pImageInfo(w, MemorySegment.NULL);
                VkWriteDescriptorSet.pBufferInfo(w, bi);
                VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
            }
            Vulkan.vkUpdateDescriptorSets(device, 4, writes, 0, MemorySegment.NULL);
            meshletBuffersAllocated = true;
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Failed creating meshlet SSBOs: {}", t.getMessage());
            return false;
        }
    }

    private MemorySegment mapMeshletBuffer(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier carrier,
                                           long sizeBytes, Arena arena) {
        MemorySegment pData = arena.allocate(Vulkan.C_POINTER);
        int res = VulkanFastCmd.mapMemory(device.address(), carrier.memory().address(), 0L, sizeBytes, 0, pData.address());
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkMapMemory(meshlet) failed: " + res);
        }
        return MemorySegment.ofAddress(pData.get(ValueLayout.JAVA_LONG, 0)).reinterpret(sizeBytes);
    }

    /**
     * Packs an indexed 36-byte terrain chunk mesh into GPU meshlets (max 64 vertices / 124 primitives per meshlet)
     * with world-space bounding spheres for {@code 08_terrain_meshlet_task.spv} frustum culling.
     */
    public synchronized int queueTerrainMeshlets(
            MemorySegment srcVertices36B,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount,
            float[] viewProj16) {
        return queueTerrainMeshlets(srcVertices36B, vertexCount, srcIndices32, indexCount, viewProj16, 0);
    }

    public synchronized int queueTerrainMeshlets(
            MemorySegment srcVertices36B,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount,
            float[] viewProj16,
            int textureId) {
        return queueTerrainMeshlets(srcVertices36B, vertexCount, srcIndices32, indexCount, viewProj16, textureId, 0f, 0f, 0f);
    }

    public synchronized int queueTerrainMeshlets(
            MemorySegment srcVertices36B,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount,
            float[] viewProj16,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ) {
        if (!isMeshletPipelineReady() || srcVertices36B == null || srcIndices32 == null
                || vertexCount <= 0 || indexCount < 3 || !ensureMeshletStorageBuffers()) {
            return 0;
        }
        if (viewProj16 != null && viewProj16.length >= 16) {
            System.arraycopy(viewProj16, 0, queuedMeshletViewProj16, 0, 16);
        }
        if (textureId > 0) {
            queuedMeshletTextureId = textureId;
        }

        var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
        int triCount = indexCount / 3;
        int triCursor = 0;
        int addedMeshlets = 0;
        int[] localVertRemap = new int[64];

        while (triCursor < triCount && queuedMeshletCount < MESHLET_MAX_MESHLETS) {
            int mVertCount = 0;
            int mPrimCount = 0;
            float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

            int vStart = queuedMeshletVertCount;
            int pStart = queuedMeshletPrimCount;

            while (triCursor < triCount && mPrimCount < 124) {
                int i0 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, triCursor * 3L * 4L);
                int i1 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, (triCursor * 3L + 1) * 4L);
                int i2 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, (triCursor * 3L + 2) * 4L);
                if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) {
                    triCursor++;
                    continue;
                }

                // Compute real triangle geometric normal & resolve KTX2 5-channel PBR slice
                long o0 = (long) i0 * 36L, o1 = (long) i1 * 36L, o2 = (long) i2 * 36L;
                float x0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0);
                float y0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 4L);
                float z0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 8L);
                float x1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1);
                float y1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 4L);
                float z1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 8L);
                float x2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2);
                float y2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 4L);
                float z2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 8L);
                float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
                float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
                float tnx = e1y * e2z - e1z * e2y;
                float tny = e1z * e2x - e1x * e2z;
                float tnz = e1x * e2y - e1y * e2x;
                float nLen = (float) Math.sqrt(tnx * tnx + tny * tny + tnz * tnz);
                if (nLen > 1e-6f) {
                    tnx /= nLen;
                    tny /= nLen;
                    tnz /= nLen;
                } else {
                    tnx = 0f;
                    tny = 1f;
                    tnz = 0f;
                }

                float uMid = (srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 28L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 28L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 28L)) / 3.0f;
                float vMid = (srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 32L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 32L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 32L)) / 3.0f;
                var ktx2 = pbrMgr.resolveAtlasTriangleMaterial(uMid, vMid);
                int triSlice = 0, triPhys = 0, triFlags = 0;
                if (ktx2 != null && ktx2.binding() != null && ktx2.binding().has5ChannelArray()) {
                    triSlice = ktx2.resolveFaceSlice(tnx, tny, tnz);
                    triPhys = ktx2.binding().sharedPhysicsSlice();
                    triFlags = ktx2.binding().pbrFlags();
                }

                int l0 = -1, l1 = -1, l2 = -1;
                for (int k = 0; k < mVertCount; k++) {
                    int g = localVertRemap[k];
                    if (g == i0) l0 = k;
                    if (g == i1) l1 = k;
                    if (g == i2) l2 = k;
                }
                int needed = (l0 < 0 ? 1 : 0) + (l1 < 0 && i1 != i0 ? 1 : 0)
                        + (l2 < 0 && i2 != i0 && i2 != i1 ? 1 : 0);
                if (mVertCount + needed > 64 || (vStart + mVertCount + needed) > MESHLET_MAX_VERTICES
                        || (pStart + mPrimCount + 1) > MESHLET_MAX_PRIMITIVES) {
                    break;
                }

                int[] globalPair = {i0, i1, i2};
                int[] localOut = new int[3];
                for (int t = 0; t < 3; t++) {
                    int gIdx = globalPair[t];
                    int found = -1;
                    for (int k = 0; k < mVertCount; k++) {
                        if (localVertRemap[k] == gIdx) {
                            found = k;
                            break;
                        }
                    }
                    if (found < 0) {
                        found = mVertCount;
                        localVertRemap[mVertCount++] = gIdx;
                        long srcOff = (long) gIdx * 36L;
                        float px = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff) + relOffX;
                        float py = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 4L) + relOffY;
                        float pz = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 8L) + relOffZ;
                        float r = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 12L);
                        float g = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 16L);
                        float b = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 20L);
                        float a = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 24L);
                        float u = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 28L);
                        float v = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 32L);
                        if (triSlice > 0 && ktx2 != null) {
                            u = ktx2.normalizeU(u);
                            v = ktx2.normalizeV(v);
                        }

                        if (px < minX) minX = px;
                        if (px > maxX) maxX = px;
                        if (py < minY) minY = py;
                        if (py > maxY) maxY = py;
                        if (pz < minZ) minZ = pz;
                        if (pz > maxZ) maxZ = pz;

                        long dstOff = (long) (vStart + found) * 64L;
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff, px);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 4L, py);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 8L, pz);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 12L, u);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 16L, tnx);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 20L, tny);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 24L, tnz);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 28L, v);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 32L, r);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 36L, g);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 40L, b);
                        meshletVertMapped.set(ValueLayout.JAVA_FLOAT, dstOff + 44L, a);
                        meshletVertMapped.set(ValueLayout.JAVA_INT, dstOff + 48L, (triSlice & 0xFFFF) | ((triPhys & 0xFFFF) << 16));
                        meshletVertMapped.set(ValueLayout.JAVA_INT, dstOff + 52L, triFlags);
                        meshletVertMapped.set(ValueLayout.JAVA_INT, dstOff + 56L, 0);
                        meshletVertMapped.set(ValueLayout.JAVA_INT, dstOff + 60L, 0);
                    }
                    localOut[t] = found;
                }

                int packed = (localOut[0] & 0xFF) | ((localOut[1] & 0xFF) << 8) | ((localOut[2] & 0xFF) << 16);
                meshletPrimMapped.set(ValueLayout.JAVA_INT, (long) (pStart + mPrimCount) * 4L, packed);
                mPrimCount++;
                triCursor++;
            }

            if (mPrimCount == 0) {
                break;
            }
            float cx = 0.5f * (minX + maxX);
            float cy = 0.5f * (minY + maxY);
            float cz = 0.5f * (minZ + maxZ);
            float dx = maxX - cx, dy = maxY - cy, dz = maxZ - cz;
            float radius = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) + 0.05f;

            long descOff = (long) queuedMeshletCount * 32L;
            meshletDescMapped.set(ValueLayout.JAVA_FLOAT, descOff, cx);
            meshletDescMapped.set(ValueLayout.JAVA_FLOAT, descOff + 4L, cy);
            meshletDescMapped.set(ValueLayout.JAVA_FLOAT, descOff + 8L, cz);
            meshletDescMapped.set(ValueLayout.JAVA_FLOAT, descOff + 12L, radius);
            meshletDescMapped.set(ValueLayout.JAVA_INT, descOff + 16L, vStart);
            meshletDescMapped.set(ValueLayout.JAVA_INT, descOff + 20L, mVertCount);
            meshletDescMapped.set(ValueLayout.JAVA_INT, descOff + 24L, pStart);
            meshletDescMapped.set(ValueLayout.JAVA_INT, descOff + 28L, mPrimCount);

            queuedMeshletVertCount += mVertCount;
            queuedMeshletPrimCount += mPrimCount;
            queuedMeshletCount++;
            addedMeshlets++;
        }
        return addedMeshlets;
    }

    /**
     * Dispatches all queued terrain meshlets inside the currently active {@code VkRenderPass}
     * via {@code vkCmdDrawMeshTasksEXT}.
     */
    public synchronized int flushQueuedMeshlets(MemorySegment cmd) {
        if (queuedMeshletCount <= 0 || !isMeshletPipelineReady()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || meshletDescriptorSet.equals(MemorySegment.NULL)) {
            clearQueuedMeshlets();
            return 0;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            updateMeshletSceneUbo();
            MemorySegment push = arena.allocate(164L, 4L);
            for (int i = 0; i < 16; i++) {
                push.set(ValueLayout.JAVA_FLOAT, (long) i * 4L, queuedMeshletViewProj16[i]);
            }
            extractFrustumPlanes(queuedMeshletViewProj16, push, 64L);
            push.set(ValueLayout.JAVA_INT, 160L, queuedMeshletCount);

            renderTerrainMeshlets(cmd, meshletDescriptorSet, push, queuedMeshletCount);
            return 1;
        } finally {
            clearQueuedMeshlets();
        }
    }

    private void updateMeshletSceneUbo() {
        if (meshletSceneUboMapped == null || meshletSceneUboMapped.equals(MemorySegment.NULL)) return;
        float sunX = 0.45f, sunY = 0.82f, sunZ = 0.35f, sunInt = 1.0f;
        float zenR = 0.45f, zenG = 0.65f, zenB = 0.95f, fogD = 0.012f;
        float horR = 0.68f, horG = 0.78f, horB = 0.92f, amb = 0.28f;
        float camX = 0f, camY = 64f, camZ = 0f;
        int tbX = 0, tbY = 0, tbZ = 0, tbW = 0;
        float renderDist = 192.0f;
        try {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
                var pos = mc.gameRenderer.getMainCamera().getPosition();
                camX = (float) pos.x;
                camY = (float) pos.y;
                camZ = (float) pos.z;
                if (mc.level != null) {
                    float pt = mc.getFrameTime();
                    float sa = mc.level.getSunAngle(pt);
                    float sx = (float) -Math.sin(sa), sy = (float) Math.cos(sa), sz = 0.25f;
                    float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
                    if (sl > 1e-4f) {
                        sunX = sx / sl;
                        sunY = sy / sl;
                        sunZ = sz / sl;
                    }
                    sunInt = Math.max(0.0f, Math.min(1.2f, (sunY + 0.14f) * 2.15f));
                    var skyCol = mc.level.getSkyColor(pos, pt);
                    zenR = (float) skyCol.x;
                    zenG = (float) skyCol.y;
                    zenB = (float) skyCol.z;
                    horR = Math.min(1.0f, zenR * 1.25f + 0.15f);
                    horG = Math.min(1.0f, zenG * 1.25f + 0.15f);
                    horB = Math.min(1.0f, zenB * 1.15f + 0.20f);
                }
                if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult bhr
                        && bhr.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
                    var bp = bhr.getBlockPos();
                    tbX = bp.getX();
                    tbY = bp.getY();
                    tbZ = bp.getZ();
                    tbW = 1;
                }
                if (mc.options != null) {
                    renderDist = mc.options.renderDistance().get() * 16.0f;
                }
            }
        } catch (Throwable ignored) {
        }
        var cfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
        float mipBias = cfg.mipLodBias;
        boolean has5Ch = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance()
                .getSet1DescriptorSet() != null
                && !net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance()
                .getSet1DescriptorSet().equals(MemorySegment.NULL);

        var bb = meshletSceneUboMapped.asByteBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bb.putFloat(sunX).putFloat(sunY).putFloat(sunZ).putFloat(sunInt);
        bb.putFloat(zenR).putFloat(zenG).putFloat(zenB).putFloat(fogD * Math.max(0.05f, cfg.fogMultiplier));
        bb.putFloat(horR).putFloat(horG).putFloat(horB).putFloat(amb);
        bb.putFloat(camX).putFloat(camY).putFloat(camZ).putFloat((float) ((System.nanoTime() * 1e-9) % 10000.0));
        bb.putInt(tbX).putInt(tbY).putInt(tbZ).putInt(tbW);
        bb.putFloat((float) Math.max(1, currentWidth)).putFloat((float) Math.max(1, currentHeight)).putFloat(renderDist).putFloat(mipBias);
        bb.putFloat(has5Ch ? 1.0f : 0.0f).putFloat(0f).putFloat(0f).putFloat(0f);
    }

    /**
     * Binds the compiled terrain meshlet graphics pipeline, descriptor sets, 164-byte push constants,
     * and dispatches {@code vkCmdDrawMeshTasksEXT}.
     */
    public void renderTerrainMeshlets(MemorySegment cmd, MemorySegment descriptorSet, MemorySegment pushConstants164, int meshletCount) {
        if (!isMeshletPipelineReady() || meshletCount <= 0
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || descriptorSet == null || descriptorSet.equals(MemorySegment.NULL)) {
            return;
        }
        long cmdAddr = cmd.address();
        VulkanFastCmd.cmdBindPipeline(cmdAddr, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */, meshletPipeline.address());
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
            var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
            MemorySegment texSet = (queuedMeshletTextureId > 0 && texMgr.hasTexture(queuedMeshletTextureId))
                    ? texMgr.getDescriptorSet(queuedMeshletTextureId)
                    : texMgr.getDefaultDescriptorSet();
            MemorySegment pbrSet = pbrMgr.getSet1DescriptorSet();
            boolean bindTex = texSet != null && !texSet.equals(MemorySegment.NULL);
            boolean bindPbr = bindTex && pbrSet != null && !pbrSet.equals(MemorySegment.NULL);
            MemorySegment pSets = bindPbr
                    ? arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSet.address(), texSet.address(), pbrSet.address())
                    : (bindTex
                    ? arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSet.address(), texSet.address())
                    : arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSet.address()));
            VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0, meshletPipelineLayout.address(), 0,
                    bindPbr ? 3 : (bindTex ? 2 : 1), pSets.address(), 0, 0L);
        }
        if (pushConstants164 != null && !pushConstants164.equals(MemorySegment.NULL)) {
            VulkanFastCmd.cmdPushConstants(cmdAddr, meshletPipelineLayout.address(), MESHLET_STAGE_BITS, 0, 164, pushConstants164.address());
        }
        dispatchMeshTasks(cmd, (meshletCount + 31) >>> 5, 1, 1);
    }

    private void destroyMeshletPipelineAndModules(MemorySegment vkAlloc) {
        if (!meshletPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, meshletPipeline, vkAlloc);
            meshletPipeline = MemorySegment.NULL;
        }
        if (!meshletTaskModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletTaskModule, vkAlloc);
            meshletTaskModule = MemorySegment.NULL;
        }
        if (!meshletMeshModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletMeshModule, vkAlloc);
            meshletMeshModule = MemorySegment.NULL;
        }
        if (!meshletFragModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletFragModule, vkAlloc);
            meshletFragModule = MemorySegment.NULL;
        }
    }

    private void destroyMeshletAll(MemorySegment vkAlloc) {
        clearQueuedMeshlets();
        destroyMeshletPipelineAndModules(vkAlloc);
        if (!meshletDescriptorPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorPool(device, meshletDescriptorPool, vkAlloc);
            meshletDescriptorPool = MemorySegment.NULL;
            meshletDescriptorSet = MemorySegment.NULL;
        }
        if (!meshletPipelineLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipelineLayout(device, meshletPipelineLayout, vkAlloc);
            meshletPipelineLayout = MemorySegment.NULL;
        }
        if (!meshletDescriptorSetLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorSetLayout(device, meshletDescriptorSetLayout, vkAlloc);
            meshletDescriptorSetLayout = MemorySegment.NULL;
        }
        meshletDescMapped = MemorySegment.NULL;
        meshletVertMapped = MemorySegment.NULL;
        meshletPrimMapped = MemorySegment.NULL;
        if (meshletDescCarrier != null) {
            meshletDescCarrier.close();
            meshletDescCarrier = null;
        }
        if (meshletVertCarrier != null) {
            meshletVertCarrier.close();
            meshletVertCarrier = null;
        }
        if (meshletPrimCarrier != null) {
            meshletPrimCarrier.close();
            meshletPrimCarrier = null;
        }
        meshletSceneUboMapped = MemorySegment.NULL;
        if (meshletSceneUboCarrier != null) {
            meshletSceneUboCarrier.close();
            meshletSceneUboCarrier = null;
        }
        meshletBuffersAllocated = false;
    }

    public synchronized void destroy() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            destroyFramebuffers();
            destroyDepthResources(vkAlloc);
            destroyMeshletAll(vkAlloc);
            for (MemorySegment pipe : pipelineVariants.values()) {
                if (pipe != null && !pipe.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyPipeline(device, pipe, vkAlloc);
                }
            }
            pipelineVariants.clear();
            pipeline = MemorySegment.NULL;
            if (!vertModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, vertModule, vkAlloc);
                vertModule = MemorySegment.NULL;
            }
            if (!fragModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, fragModule, vkAlloc);
                fragModule = MemorySegment.NULL;
            }
            if (!pipelineLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, pipelineLayout, vkAlloc);
                pipelineLayout = MemorySegment.NULL;
            }
            if (!renderPass.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyRenderPass(device, renderPass, vkAlloc);
                renderPass = MemorySegment.NULL;
            }
            initialized = false;
        }
    }
}
