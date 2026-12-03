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

    private MemorySegment depthImage = MemorySegment.NULL;
    private MemorySegment depthMemory = MemorySegment.NULL;
    private MemorySegment depthImageView = MemorySegment.NULL;
    private final List<MemorySegment> framebuffers = new ArrayList<>();

    private int currentWidth = 0;
    private int currentHeight = 0;
    private boolean initialized = false;
    private volatile int activeCompileMode = -1;
    private volatile String activeMacroSignature = "";

    private VulkanGraphicsPipeline() {}

    public synchronized void init(MemorySegment device, int colorFormat, List<MemorySegment> imageViews, int width, int height) {
        this.device = device;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getPhysicalDeviceInfo() != null) {
            this.physicalDevice = ctx.getPhysicalDeviceInfo().device();
        }
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            // 1. Create VkRenderPass (Color + D32_SFLOAT Depth)
            createRenderPass(colorFormat, arena, vkAlloc);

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

            this.initialized = true;
            LOGGER.info("[VulkanGraphicsPipeline] Bare-metal graphics pipeline & depth render pass initialized successfully ({}x{}, shaderMode={}).",
                    width, height, mode == 1 ? "JIT" : "SPV");
        } catch (Throwable t) {
            LOGGER.error("[VulkanGraphicsPipeline] Failed to initialize graphics pipeline", t);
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
            LOGGER.info("[VulkanGraphicsPipeline] Live-reloaded graphics shaders (mode={}).", preferJit ? "JIT" : "SPV");
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Live shader reload skipped: {}", t.getMessage());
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

        // Create Graphics Pipeline
        MemorySegment pipelineInfo = VkGraphicsPipelineCreateInfo.allocate(arena);
        VkGraphicsPipelineCreateInfo.sType(pipelineInfo, Vulkan.VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO());
        VkGraphicsPipelineCreateInfo.pNext(pipelineInfo, MemorySegment.NULL);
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
        int res = Vulkan.vkCreateGraphicsPipelines(device, MemorySegment.NULL, 1, pipelineInfo, vkAlloc, pPipe);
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
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            destroyDepthResources(vkAlloc);
            createDepthResources(width, height, arena, vkAlloc);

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
    public int getWidth() { return currentWidth; }
    public int getHeight() { return currentHeight; }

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

    public void dispatchMeshTasks(MemorySegment cmd, int groupCountX, int groupCountY, int groupCountZ) {
        if (VulkanContext.getInstance().isMeshShaderEnabled()
                && cmd != null && !cmd.equals(MemorySegment.NULL)
                && groupCountX > 0 && groupCountY > 0 && groupCountZ > 0) {
            Vulkan.vkCmdDrawMeshTasksEXT(cmd, groupCountX, groupCountY, groupCountZ);
        }
    }

    public synchronized void destroy() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            destroyFramebuffers();
            destroyDepthResources(vkAlloc);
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
