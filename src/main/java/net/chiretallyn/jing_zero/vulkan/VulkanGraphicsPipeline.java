package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * Bare-Metal Vulkan 1.4 UI Graphics Pipeline & RenderPass Subsystem (Zero LWJGL / Zero OpenGL).
 * <p>
 * Manages the native VkRenderPass, swapchain VkFramebuffers, push-constant pipeline layout,
 * and graphics pipeline compiled from basic_ui_vert.spv and basic_ui_frag.spv.
 */
public final class VulkanGraphicsPipeline {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");
    private static final VulkanGraphicsPipeline INSTANCE = new VulkanGraphicsPipeline();

    public static VulkanGraphicsPipeline getInstance() {
        return INSTANCE;
    }

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment renderPass = MemorySegment.NULL;
    private MemorySegment pipelineLayout = MemorySegment.NULL;
    private MemorySegment pipeline = MemorySegment.NULL;
    private final List<MemorySegment> framebuffers = new ArrayList<>();

    private int currentWidth = 0;
    private int currentHeight = 0;
    private boolean initialized = false;

    private VulkanGraphicsPipeline() {}

    public synchronized void init(MemorySegment device, int colorFormat, List<MemorySegment> imageViews, int width, int height) {
        this.device = device;
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            // 1. Create VkRenderPass
            createRenderPass(colorFormat, arena, vkAlloc);

            // 2. Create VkPipelineLayout (64 bytes push constant for mat4 MVP)
            createPipelineLayout(arena, vkAlloc);

            // 3. Create VkPipeline
            createPipeline(arena, vkAlloc);

            // 4. Create Framebuffers
            createFramebuffers(imageViews, width, height);

            this.initialized = true;
            LOGGER.info("[VulkanGraphicsPipeline] Bare-metal graphics pipeline & render pass initialized successfully ({}x{}).", width, height);
        } catch (Throwable t) {
            LOGGER.error("[VulkanGraphicsPipeline] Failed to initialize graphics pipeline", t);
        }
    }

    private void createRenderPass(int colorFormat, Arena arena, MemorySegment vkAlloc) {
        // Attachment Description
        MemorySegment attachmentDesc = VkAttachmentDescription.allocate(arena);
        VkAttachmentDescription.flags(attachmentDesc, 0);
        VkAttachmentDescription.format(attachmentDesc, colorFormat);
        VkAttachmentDescription.samples(attachmentDesc, 1 /* VK_SAMPLE_COUNT_1_BIT */);
        VkAttachmentDescription.loadOp(attachmentDesc, 1 /* VK_ATTACHMENT_LOAD_OP_CLEAR */);
        VkAttachmentDescription.storeOp(attachmentDesc, 0 /* VK_ATTACHMENT_STORE_OP_STORE */);
        VkAttachmentDescription.stencilLoadOp(attachmentDesc, 2 /* VK_ATTACHMENT_LOAD_OP_DONT_CARE */);
        VkAttachmentDescription.stencilStoreOp(attachmentDesc, 1 /* VK_ATTACHMENT_STORE_OP_DONT_CARE */);
        VkAttachmentDescription.initialLayout(attachmentDesc, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);
        VkAttachmentDescription.finalLayout(attachmentDesc, 1000001002 /* VK_IMAGE_LAYOUT_PRESENT_SRC_KHR */);

        // Attachment Reference
        MemorySegment colorRef = VkAttachmentReference.allocate(arena);
        VkAttachmentReference.attachment(colorRef, 0);
        VkAttachmentReference.layout(colorRef, 2 /* VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL */);

        // Subpass Description
        MemorySegment subpassDesc = VkSubpassDescription.allocate(arena);
        VkSubpassDescription.flags(subpassDesc, 0);
        VkSubpassDescription.pipelineBindPoint(subpassDesc, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */);
        VkSubpassDescription.colorAttachmentCount(subpassDesc, 1);
        VkSubpassDescription.pColorAttachments(subpassDesc, colorRef);
        VkSubpassDescription.inputAttachmentCount(subpassDesc, 0);
        VkSubpassDescription.pInputAttachments(subpassDesc, MemorySegment.NULL);
        VkSubpassDescription.pResolveAttachments(subpassDesc, MemorySegment.NULL);
        VkSubpassDescription.pDepthStencilAttachment(subpassDesc, MemorySegment.NULL);
        VkSubpassDescription.preserveAttachmentCount(subpassDesc, 0);
        VkSubpassDescription.pPreserveAttachments(subpassDesc, MemorySegment.NULL);

        // Subpass Dependency
        MemorySegment subpassDep = VkSubpassDependency.allocate(arena);
        VkSubpassDependency.srcSubpass(subpassDep, -1 /* VK_SUBPASS_EXTERNAL */);
        VkSubpassDependency.dstSubpass(subpassDep, 0);
        VkSubpassDependency.srcStageMask(subpassDep, 128 /* VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT */);
        VkSubpassDependency.dstStageMask(subpassDep, 128 /* VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT */);
        VkSubpassDependency.srcAccessMask(subpassDep, 0);
        VkSubpassDependency.dstAccessMask(subpassDep, 256 /* VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT */);
        VkSubpassDependency.dependencyFlags(subpassDep, 0);

        // RenderPass Create Info
        MemorySegment rpInfo = VkRenderPassCreateInfo.allocate(arena);
        VkRenderPassCreateInfo.sType(rpInfo, Vulkan.VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO());
        VkRenderPassCreateInfo.pNext(rpInfo, MemorySegment.NULL);
        VkRenderPassCreateInfo.flags(rpInfo, 0);
        VkRenderPassCreateInfo.attachmentCount(rpInfo, 1);
        VkRenderPassCreateInfo.pAttachments(rpInfo, attachmentDesc);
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
        VkPushConstantRange.size(pushRange, 80); // 16 floats MVP (64) + hasTexture (4) + padding (12)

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

    private void createPipeline(Arena arena, MemorySegment vkAlloc) {
        byte[] vertBytes = loadResourceBytes("/assets/jing_zero/shaders/basic_ui_vert.spv");
        byte[] fragBytes = loadResourceBytes("/assets/jing_zero/shaders/basic_ui_frag.spv");

        MemorySegment vertModule = createShaderModule(device, vertBytes, arena, vkAlloc);
        MemorySegment fragModule = createShaderModule(device, fragBytes, arena, vkAlloc);

        MemorySegment stages = VkPipelineShaderStageCreateInfo.allocateArray(2, arena);

        // Vertex Stage
        MemorySegment vertStage = VkPipelineShaderStageCreateInfo.asSlice(stages, 0);
        VkPipelineShaderStageCreateInfo.sType(vertStage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(vertStage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(vertStage, 0);
        VkPipelineShaderStageCreateInfo.stage(vertStage, 1 /* VK_SHADER_STAGE_VERTEX_BIT */);
        VkPipelineShaderStageCreateInfo.module(vertStage, vertModule);
        VkPipelineShaderStageCreateInfo.pName(vertStage, arena.allocateFrom("main"));

        // Fragment Stage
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

        // Rasterization State: no face culling, fill
        MemorySegment rasterizer = VkPipelineRasterizationStateCreateInfo.allocate(arena);
        VkPipelineRasterizationStateCreateInfo.sType(rasterizer, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO());
        VkPipelineRasterizationStateCreateInfo.pNext(rasterizer, MemorySegment.NULL);
        VkPipelineRasterizationStateCreateInfo.flags(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.depthClampEnable(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.rasterizerDiscardEnable(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.polygonMode(rasterizer, 0 /* VK_POLYGON_MODE_FILL */);
        VkPipelineRasterizationStateCreateInfo.cullMode(rasterizer, 0 /* VK_CULL_MODE_NONE */);
        VkPipelineRasterizationStateCreateInfo.frontFace(rasterizer, 0 /* VK_FRONT_FACE_COUNTER_CLOCKWISE */);
        VkPipelineRasterizationStateCreateInfo.depthBiasEnable(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.lineWidth(rasterizer, 1.0f);

        // Multisample State
        MemorySegment multisampling = VkPipelineMultisampleStateCreateInfo.allocate(arena);
        VkPipelineMultisampleStateCreateInfo.sType(multisampling, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO());
        VkPipelineMultisampleStateCreateInfo.pNext(multisampling, MemorySegment.NULL);
        VkPipelineMultisampleStateCreateInfo.flags(multisampling, 0);
        VkPipelineMultisampleStateCreateInfo.rasterizationSamples(multisampling, 1 /* VK_SAMPLE_COUNT_1_BIT */);

        // Color Blend State: Standard alpha blending
        MemorySegment colorBlendAttachment = VkPipelineColorBlendAttachmentState.allocate(arena);
        VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 1);
        VkPipelineColorBlendAttachmentState.srcColorBlendFactor(colorBlendAttachment, 6 /* VK_BLEND_FACTOR_SRC_ALPHA */);
        VkPipelineColorBlendAttachmentState.dstColorBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
        VkPipelineColorBlendAttachmentState.colorBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
        VkPipelineColorBlendAttachmentState.srcAlphaBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
        VkPipelineColorBlendAttachmentState.dstAlphaBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
        VkPipelineColorBlendAttachmentState.alphaBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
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
        VkGraphicsPipelineCreateInfo.pDepthStencilState(pipelineInfo, MemorySegment.NULL);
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
        this.pipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));

        // Clean up temporary shader modules
        Vulkan.vkDestroyShaderModule(device, vertModule, vkAlloc);
        Vulkan.vkDestroyShaderModule(device, fragModule, vkAlloc);
    }

    public synchronized void createFramebuffers(List<MemorySegment> imageViews, int width, int height) {
        destroyFramebuffers();
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            for (MemorySegment view : imageViews) {
                MemorySegment pAttachments = arena.allocate(Vulkan.C_POINTER);
                pAttachments.set(ValueLayout.JAVA_LONG, 0, view.address());

                MemorySegment fbInfo = VkFramebufferCreateInfo.allocate(arena);
                VkFramebufferCreateInfo.sType(fbInfo, Vulkan.VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO());
                VkFramebufferCreateInfo.pNext(fbInfo, MemorySegment.NULL);
                VkFramebufferCreateInfo.flags(fbInfo, 0);
                VkFramebufferCreateInfo.renderPass(fbInfo, renderPass);
                VkFramebufferCreateInfo.attachmentCount(fbInfo, 1);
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

    private byte[] loadResourceBytes(String path) {
        try (InputStream is = getClass().getResourceAsStream(path)) {
            if (is == null) {
                throw new IllegalStateException("Shader resource not found: " + path);
            }
            return is.readAllBytes();
        } catch (Exception e) {
            throw new RuntimeException("Failed reading shader resource: " + path, e);
        }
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

    public synchronized void destroy() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            destroyFramebuffers();
            if (!pipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, pipeline, vkAlloc);
                pipeline = MemorySegment.NULL;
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
