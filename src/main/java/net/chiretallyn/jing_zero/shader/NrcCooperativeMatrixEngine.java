package net.chiretallyn.jing_zero.shader;

import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * <h1>NrcCooperativeMatrixEngine</h1>
 * Cross-vendor Vulkan {@code GL_KHR_cooperative_matrix} compute foundation (NVIDIA Tensor Cores,
 * AMD WMMA, Intel XMX) for:
 * <ol>
 *   <li><b>NRC (Neural Radiance Caching):</b> Small FP16 MLP inference directly in Vulkan compute
 *       with zero OpenCL, TensorRT, or ONNX Runtime dependency.</li>
 *   <li><b>3D Spherical Harmonics (SH L2) Projection:</b> Dense matrix irradiance projection for
 *       voxel world probes.</li>
 *   <li><b>Custom {@code .jznn} Binary Weight Format:</b> Lightweight header + FP16 weight payload
 *       exportable directly from Python/PyTorch.</li>
 * </ol>
 * Automatically falls back to a portable FP16/FP32 ALU shader path when the GPU does not expose
 * {@code VK_KHR_cooperative_matrix}.
 */
public final class NrcCooperativeMatrixEngine {

    /**
     * Pure Java-string Vulkan compute shader implementing a 16x16 dense FP16 MLP step (NRC)
     * + optional 3D SH L2 projection via {@code GL_KHR_cooperative_matrix} (Tensor Core / WMMA / XMX)
     * with a portable FP16/FP32 fallback macro.
     */
    public static final String NRC_COOPMAT_COMP_GLSL = """
            #version 460
            #extension GL_EXT_shader_explicit_arithmetic_types_float16 : require
            #extension GL_KHR_memory_scope_semantics : enable
            #ifdef JZ_ENABLE_COOPMAT
            #extension GL_KHR_cooperative_matrix : enable
            #endif
            
            layout(local_size_x = 32, local_size_y = 1, local_size_z = 1) in;
            
            layout(set = 0, binding = 0, std430) readonly buffer WeightsBuf {
                float16_t weights[]; // [hidden x hidden] dense layer tiles
            };
            layout(set = 0, binding = 1, std430) readonly buffer InputFeaturesBuf {
                float16_t inputs[];  // [batch x 16] encoded pos/dir/normal/roughness
            };
            layout(set = 0, binding = 2, std430) writeonly buffer OutputRadianceBuf {
                float16_t outputs[]; // [batch x 16] cached RGB radiance + SH terms
            };
            
            layout(push_constant) uniform NrcPush {
                uint batchCount;
                uint mode; // 0 = NRC MLP inference, 1 = SH L2 irradiance projection
            } push;
            
            void main() {
                uint tileIdx = gl_WorkGroupID.x;
                uint baseOffset = tileIdx * 256u; // 16x16 FP16 tile
                if (tileIdx * 16u >= push.batchCount) {
                    return;
                }
            #ifdef JZ_ENABLE_COOPMAT
                coopmat<float16_t, gl_ScopeSubgroup, 16, 16, gl_MatrixUseA> matA;
                coopmat<float16_t, gl_ScopeSubgroup, 16, 16, gl_MatrixUseB> matB;
                coopmat<float16_t, gl_ScopeSubgroup, 16, 16, gl_MatrixUseAccumulator> matC;
                matC = coopmat<float16_t, gl_ScopeSubgroup, 16, 16, gl_MatrixUseAccumulator>(float16_t(0.0));
                coopMatLoad(matA, inputs, baseOffset, 16u, gl_CooperativeMatrixLayoutRowMajor);
                coopMatLoad(matB, weights, 0u, 16u, gl_CooperativeMatrixLayoutRowMajor);
                matC = coopMatMulAdd(matA, matB, matC);
                // Branchless ReLU / Soft-clamp activation for NRC (mode 0) vs linear SH projection (mode 1)
                if (push.mode == 0u) {
                    for (int i = 0; i < matC.length(); ++i) {
                        matC[i] = max(matC[i], float16_t(0.0));
                    }
                }
                coopMatStore(matC, outputs, baseOffset, 16u, gl_CooperativeMatrixLayoutRowMajor);
            #else
                // Portable FP16/FP32 ALU fallback when VK_KHR_cooperative_matrix is unavailable
                uint lane = gl_LocalInvocationID.x;
                if (lane < 16u) {
                    uint row = lane;
                    for (uint col = 0u; col < 16u; ++col) {
                        float acc = 0.0;
                        for (uint k = 0u; k < 16u; ++k) {
                            acc += float(inputs[baseOffset + row * 16u + k]) * float(weights[k * 16u + col]);
                        }
                        if (push.mode == 0u) {
                            acc = max(acc, 0.0);
                        }
                        outputs[baseOffset + row * 16u + col] = float16_t(acc);
                    }
                }
            #endif
            }
            """;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-NRC");
    private static final int JZNN_MAGIC = 0x4E4E5A4A; // "JZNN" little-endian
    private static final int JZNN_VERSION = 1;
    private static final NrcCooperativeMatrixEngine INSTANCE = new NrcCooperativeMatrixEngine();
    private volatile byte[] cachedSpv = null;
    private volatile boolean cachedCoopMatFlag = false;
    private NrcCooperativeMatrixEngine() {
    }

    public static NrcCooperativeMatrixEngine getInstance() {
        return INSTANCE;
    }

    /**
     * Loads a lightweight {@code .jznn} binary weight file exported from Python/PyTorch.
     * Layout: {@code [magic="JZNN", version=1, inDim, hiddenDim, outDim, float16 weights...]}.
     */
    public static JznnModel loadJznnModel(Path path) throws IOException {
        byte[] bytes = Files.readAllBytes(path);
        if (bytes.length < 20) {
            throw new IOException("Invalid .jznn file (too small): " + path);
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int magic = buf.getInt();
        int version = buf.getInt();
        int inDim = buf.getInt();
        int hiddenDim = buf.getInt();
        int outDim = buf.getInt();
        if (magic != JZNN_MAGIC || version != JZNN_VERSION || inDim <= 0 || hiddenDim <= 0 || outDim <= 0) {
            throw new IOException("Invalid .jznn header in " + path);
        }
        int weightShorts = (bytes.length - 20) / 2;
        short[] weightsFp16 = new short[weightShorts];
        for (int i = 0; i < weightShorts; i++) {
            weightsFp16[i] = buf.getShort();
        }
        return new JznnModel(inDim, hiddenDim, outDim, weightsFp16);
    }

    public boolean isHardwareCoopMatAvailable() {
        return VulkanContext.getInstance().isCooperativeMatrixEnabled();
    }

    /**
     * Compiles the NRC / SH compute shader with {@code -DJZ_ENABLE_COOPMAT} when the active GPU
     * supports {@code VK_KHR_cooperative_matrix}, otherwise compiles the portable FP16 fallback.
     */
    public synchronized byte[] getOrCompileSpv() {
        boolean useCoopMat = isHardwareCoopMatAvailable();
        if (cachedSpv != null && cachedCoopMatFlag == useCoopMat) {
            return cachedSpv;
        }
        String src = useCoopMat
                ? "#define JZ_ENABLE_COOPMAT 1\n" + NRC_COOPMAT_COMP_GLSL
                : NRC_COOPMAT_COMP_GLSL;
        byte[] spv = ShadercCompiler.compileGlslToSpv(
                "nrc_coopmat.comp",
                src,
                net.chiretallyn.shaderc.Shaderc.shaderc_compute_shader(),
                JingZeroShaderSources.buildActiveJitMacros()
        );
        if (spv != null && spv.length >= 20) {
            cachedSpv = spv;
            cachedCoopMatFlag = useCoopMat;
            LOGGER.info("[NrcCooperativeMatrixEngine] Compiled NRC/SH shader ({} bytes, coopMat={}).",
                    spv.length, useCoopMat);
        }
        return cachedSpv;
    }

    public record JznnModel(int inputDim, int hiddenDim, int outputDim, short[] weightsFp16) {
    }
}
