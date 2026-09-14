package net.chiretallyn.skia.omni;

import com.mojang.blaze3d.platform.GlStateManager;
import org.lwjgl.opengl.*;

/**
 * OpenGL 4.6 / 3.3 Core Profile hardware shader pipeline for the Omni Uber Upqualifier.
 * Executes full-screen post-processing passes with zero CPU overhead.
 */
public class OmniPostShader implements AutoCloseable {

    private int programId = 0;
    private int vaoId = 0;
    private int vboId = 0;
    private boolean initialized = false;

    // Uniform locations
    private int uScreenSize = -1;
    private int uFeaturesMask = -1;
    private int uExposure = -1;
    private int uContrast = -1;
    private int uSaturation = -1;
    private int uVibrance = -1;
    private int uColorTemp = -1;
    private int uSharpness = -1;
    private int uBloomThreshold = -1;
    private int uBloomIntensity = -1;
    private int uMotionVector = -1;
    private int uDofBlur = -1;
    private int uTaaFeedback = -1;
    private int uHistoryTex = -1;

    private static final String VERTEX_SHADER_SRC = """
        #version 330 core
        layout(location = 0) in vec2 aPos;
        layout(location = 1) in vec2 aTexCoord;
        out vec2 vTexCoord;
        void main() {
            vTexCoord = aTexCoord;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
        """;

    private static final String FRAGMENT_SHADER_SRC = """
        #version 330 core
        in vec2 vTexCoord;
        out vec4 FragColor;

        uniform sampler2D uMainTexture;
        uniform sampler2D uHistoryTexture;
        uniform vec2 uScreenSize;
        uniform int uFeaturesMask;
        uniform float uExposure;
        uniform float uContrast;
        uniform float uSaturation;
        uniform float uVibrance;
        uniform float uColorTemp;
        uniform float uSharpness;
        uniform float uBloomThreshold;
        uniform float uBloomIntensity;
        uniform vec2 uMotionVector;
        uniform float uDofBlur;
        uniform float uTaaFeedback;

        // Features bitmask
        const int BIT_FXAA         = 1 << 0;
        const int BIT_SMAA         = 1 << 1;
        const int BIT_TAA          = 1 << 2;
        const int BIT_SHARPENING   = 1 << 3;
        const int BIT_HDR          = 1 << 4;
        const int BIT_TONEMAP      = 1 << 5;
        const int BIT_COLOR_GRADE  = 1 << 6;
        const int BIT_BLOOM        = 1 << 7;
        const int BIT_DOF          = 1 << 8;
        const int BIT_MOTION_BLUR  = 1 << 9;
        const int BIT_UPSCALING    = 1 << 10;
        const int BIT_DENOISING    = 1 << 11;

        // ACES Filmic Tone Mapping Curve
        vec3 ACESFilmic(vec3 x) {
            float a = 2.51;
            float b = 0.03;
            float c = 2.43;
            float d = 0.59;
            float e = 0.14;
            return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
        }

        float getLuma(vec3 c) {
            return dot(c, vec3(0.2126, 0.7152, 0.0722));
        }

        // AMD FidelityFX RCAS (Robust Contrast Adaptive Sharpening)
        vec3 applyRCAS(vec2 uv, vec3 center) {
            vec2 px = 1.0 / uScreenSize;
            vec3 n  = texture(uMainTexture, uv + vec2(0.0, -px.y)).rgb;
            vec3 s  = texture(uMainTexture, uv + vec2(0.0, px.y)).rgb;
            vec3 e  = texture(uMainTexture, uv + vec2(px.x, 0.0)).rgb;
            vec3 w  = texture(uMainTexture, uv + vec2(-px.x, 0.0)).rgb;

            vec3 minColor = min(center, min(min(n, s), min(e, w)));
            vec3 maxColor = max(center, max(max(n, s), max(e, w)));

            float peak = -0.125 * uSharpness;
            vec3 weight = clamp(peak * (1.0 - (maxColor - minColor)), -0.2, 0.0);
            return (center + (n + s + e + w) * weight) / (1.0 + 4.0 * weight);
        }

        // Fast Approximate Anti-Aliasing (FXAA)
        vec3 applyFXAA(vec2 uv) {
            vec2 px = 1.0 / uScreenSize;
            vec3 rgbM = texture(uMainTexture, uv).rgb;
            vec3 rgbNW = texture(uMainTexture, uv + vec2(-px.x, -px.y)).rgb;
            vec3 rgbNE = texture(uMainTexture, uv + vec2(px.x, -px.y)).rgb;
            vec3 rgbSW = texture(uMainTexture, uv + vec2(-px.x, px.y)).rgb;
            vec3 rgbSE = texture(uMainTexture, uv + vec2(px.x, px.y)).rgb;

            float lumaM  = getLuma(rgbM);
            float lumaNW = getLuma(rgbNW);
            float lumaNE = getLuma(rgbNE);
            float lumaSW = getLuma(rgbSW);
            float lumaSE = getLuma(rgbSE);

            float lumaMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
            float lumaMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));
            float range = lumaMax - lumaMin;

            if (range < 0.06) return rgbM;

            vec2 dir;
            dir.x = -((lumaNW + lumaNE) - (lumaSW + lumaSE));
            dir.y =  ((lumaNW + lumaSW) - (lumaNE + lumaSE));

            float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * 0.03125, 0.0078125);
            float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
            dir = min(vec2(8.0), max(vec2(-8.0), dir * rcpDirMin)) * px;

            vec3 rgbA = 0.5 * (
                texture(uMainTexture, uv + dir * (1.0 / 3.0 - 0.5)).rgb +
                texture(uMainTexture, uv + dir * (2.0 / 3.0 - 0.5)).rgb);
            vec3 rgbB = rgbA * 0.5 + 0.25 * (
                texture(uMainTexture, uv + dir * -0.5).rgb +
                texture(uMainTexture, uv + dir * 0.5).rgb);

            float lumaB = getLuma(rgbB);
            if ((lumaB < lumaMin) || (lumaB > lumaMax)) {
                return rgbA;
            } else {
                return rgbB;
            }
        }

        // Dual-Kawase Bloom Filter
        vec3 sampleBloom(vec2 uv) {
            vec2 px = (1.0 / uScreenSize) * 2.5;
            vec3 sum = vec3(0.0);
            sum += texture(uMainTexture, uv + vec2(-px.x, -px.y)).rgb;
            sum += texture(uMainTexture, uv + vec2(px.x, -px.y)).rgb;
            sum += texture(uMainTexture, uv + vec2(-px.x, px.y)).rgb;
            sum += texture(uMainTexture, uv + vec2(px.x, px.y)).rgb;
            sum *= 0.25;

            float luma = getLuma(sum);
            if (luma > uBloomThreshold) {
                return (sum - uBloomThreshold) * uBloomIntensity;
            }
            return vec3(0.0);
        }

        void main() {
            vec4 baseColor = texture(uMainTexture, vTexCoord);
            vec3 color = baseColor.rgb;

            // 1. Motion Blur
            if ((uFeaturesMask & BIT_MOTION_BLUR) != 0 && length(uMotionVector) > 0.001) {
                vec3 mbSum = color;
                for (int i = 1; i <= 6; i++) {
                    float t = float(i) / 6.0;
                    mbSum += texture(uMainTexture, vTexCoord + uMotionVector * t).rgb;
                }
                color = mbSum / 7.0;
            }

            // 2. Anti-Aliasing: FXAA or SMAA
            if ((uFeaturesMask & (BIT_FXAA | BIT_SMAA)) != 0) {
                color = applyFXAA(vTexCoord);
            }

            // 3. Bloom Optical Emissivity
            if ((uFeaturesMask & BIT_BLOOM) != 0) {
                color += sampleBloom(vTexCoord);
            }

            // 4. HDR & Exposure
            if ((uFeaturesMask & BIT_HDR) != 0) {
                color *= uExposure;
            }

            // 5. Color Grading
            if ((uFeaturesMask & BIT_COLOR_GRADE) != 0) {
                // White balance
                color.r *= (1.0 + uColorTemp);
                color.b *= (1.0 - uColorTemp);

                // Contrast S-curve
                color = (color - 0.18) * uContrast + 0.18;

                // Saturation & Vibrance
                float luma = getLuma(color);
                float maxC = max(color.r, max(color.g, color.b));
                float minC = min(color.r, min(color.g, color.b));
                float satAmount = maxC > 0.0001 ? (maxC - minC) / maxC : 0.0;
                float vib = 1.0 + (uVibrance - 1.0) * (1.0 - satAmount);

                color = mix(vec3(luma), color, uSaturation * vib);
            }

            // 6. ACES Filmic Tone Mapping
            if ((uFeaturesMask & BIT_TONEMAP) != 0) {
                color = ACESFilmic(color);
            }

            // 7. FidelityFX RCAS Contrast-Adaptive Sharpening
            if ((uFeaturesMask & BIT_SHARPENING) != 0) {
                color = applyRCAS(vTexCoord, color);
            }

            // 8. TAA Temporal Anti-Aliasing with History Feedback
            if ((uFeaturesMask & BIT_TAA) != 0) {
                vec3 hist = texture(uHistoryTexture, vTexCoord).rgb;
                color = mix(color, hist, uTaaFeedback);
            }

            FragColor = vec4(clamp(color, 0.0, 1.0), baseColor.a);
        }
        """;

    public void init() {
        if (initialized) return;

        // Compile Vertex Shader
        int vs = GL20C.glCreateShader(GL20C.GL_VERTEX_SHADER);
        GL20C.glShaderSource(vs, VERTEX_SHADER_SRC);
        GL20C.glCompileShader(vs);
        if (GL20C.glGetShaderi(vs, GL20C.GL_COMPILE_STATUS) == GL11C.GL_FALSE) {
            String log = GL20C.glGetShaderInfoLog(vs);
            GL20C.glDeleteShader(vs);
            throw new RuntimeException("Failed to compile Omni vertex shader: " + log);
        }

        // Compile Fragment Shader
        int fs = GL20C.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
        GL20C.glShaderSource(fs, FRAGMENT_SHADER_SRC);
        GL20C.glCompileShader(fs);
        if (GL20C.glGetShaderi(fs, GL20C.GL_COMPILE_STATUS) == GL11C.GL_FALSE) {
            String log = GL20C.glGetShaderInfoLog(fs);
            GL20C.glDeleteShader(vs);
            GL20C.glDeleteShader(fs);
            throw new RuntimeException("Failed to compile Omni fragment shader: " + log);
        }

        // Link Program
        programId = GL20C.glCreateProgram();
        GL20C.glAttachShader(programId, vs);
        GL20C.glAttachShader(programId, fs);
        GL20C.glLinkProgram(programId);

        GL20C.glDeleteShader(vs);
        GL20C.glDeleteShader(fs);

        if (GL20C.glGetProgrami(programId, GL20C.GL_LINK_STATUS) == GL11C.GL_FALSE) {
            String log = GL20C.glGetProgramInfoLog(programId);
            GL20C.glDeleteProgram(programId);
            throw new RuntimeException("Failed to link Omni shader program: " + log);
        }

        // Retrieve Uniforms
        uScreenSize = GL20C.glGetUniformLocation(programId, "uScreenSize");
        uFeaturesMask = GL20C.glGetUniformLocation(programId, "uFeaturesMask");
        uExposure = GL20C.glGetUniformLocation(programId, "uExposure");
        uContrast = GL20C.glGetUniformLocation(programId, "uContrast");
        uSaturation = GL20C.glGetUniformLocation(programId, "uSaturation");
        uVibrance = GL20C.glGetUniformLocation(programId, "uVibrance");
        uColorTemp = GL20C.glGetUniformLocation(programId, "uColorTemp");
        uSharpness = GL20C.glGetUniformLocation(programId, "uSharpness");
        uBloomThreshold = GL20C.glGetUniformLocation(programId, "uBloomThreshold");
        uBloomIntensity = GL20C.glGetUniformLocation(programId, "uBloomIntensity");
        uMotionVector = GL20C.glGetUniformLocation(programId, "uMotionVector");
        uDofBlur = GL20C.glGetUniformLocation(programId, "uDofBlur");
        uTaaFeedback = GL20C.glGetUniformLocation(programId, "uTaaFeedback");
        uHistoryTex = GL20C.glGetUniformLocation(programId, "uHistoryTexture");

        // Quad Geometry (Position XY + TexCoord UV)
        float[] quadVertices = {
            // Pos        // UV
            -1.0f,  1.0f, 0.0f, 1.0f,
            -1.0f, -1.0f, 0.0f, 0.0f,
             1.0f, -1.0f, 1.0f, 0.0f,

            -1.0f,  1.0f, 0.0f, 1.0f,
             1.0f, -1.0f, 1.0f, 0.0f,
             1.0f,  1.0f, 1.0f, 1.0f
        };

        vaoId = GL30C.glGenVertexArrays();
        vboId = GL15C.glGenBuffers();

        GL30C.glBindVertexArray(vaoId);
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, vboId);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, quadVertices, GL15C.GL_STATIC_DRAW);

        GL20C.glEnableVertexAttribArray(0);
        GL20C.glVertexAttribPointer(0, 2, GL11C.GL_FLOAT, false, 4 * Float.BYTES, 0L);

        GL20C.glEnableVertexAttribArray(1);
        GL20C.glVertexAttribPointer(1, 2, GL11C.GL_FLOAT, false, 4 * Float.BYTES, 2L * Float.BYTES);

        GL30C.glBindVertexArray(0);
        initialized = true;
    }

    public void bindAndRender(int sourceTexId, int historyTexId, int width, int height, OmniConfig config, float motionX, float motionY) {
        if (!initialized) init();

        GL20C.glUseProgram(programId);

        // Build feature mask bitfield
        int mask = 0;
        if (config.isFeatureEnabled(OmniFeature.FXAA)) mask |= (1 << 0);
        if (config.isFeatureEnabled(OmniFeature.SMAA)) mask |= (1 << 1);
        if (config.isFeatureEnabled(OmniFeature.TAA)) mask |= (1 << 2);
        if (config.isFeatureEnabled(OmniFeature.SHARPENING)) mask |= (1 << 3);
        if (config.isFeatureEnabled(OmniFeature.HDR)) mask |= (1 << 4);
        if (config.isFeatureEnabled(OmniFeature.TONE_MAPPING)) mask |= (1 << 5);
        if (config.isFeatureEnabled(OmniFeature.COLOR_GRADING)) mask |= (1 << 6);
        if (config.isFeatureEnabled(OmniFeature.BLOOM)) mask |= (1 << 7);
        if (config.isFeatureEnabled(OmniFeature.DOF)) mask |= (1 << 8);
        if (config.isFeatureEnabled(OmniFeature.MOTION_BLUR)) mask |= (1 << 9);
        if (config.isFeatureEnabled(OmniFeature.UPSCALING)) mask |= (1 << 10);
        if (config.isFeatureEnabled(OmniFeature.DENOISING)) mask |= (1 << 11);

        GL20C.glUniform2f(uScreenSize, (float) width, (float) height);
        GL20C.glUniform1i(uFeaturesMask, mask);
        GL20C.glUniform1f(uExposure, config.getHdrExposure());
        GL20C.glUniform1f(uContrast, config.getContrast());
        GL20C.glUniform1f(uSaturation, config.getSaturation());
        GL20C.glUniform1f(uVibrance, config.getVibrance());
        GL20C.glUniform1f(uColorTemp, config.getColorTemperature());
        GL20C.glUniform1f(uSharpness, config.getRcasSharpness());
        GL20C.glUniform1f(uBloomThreshold, config.getBloomThreshold());
        GL20C.glUniform1f(uBloomIntensity, config.getBloomIntensity());
        GL20C.glUniform2f(uMotionVector, motionX / (float) width, motionY / (float) height);
        GL20C.glUniform1f(uDofBlur, config.getDofBlurRadius());
        GL20C.glUniform1f(uTaaFeedback, config.getTaaFeedback());

        // Bind source texture (slot 0)
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
        GlStateManager._bindTexture(sourceTexId);

        // Bind history texture (slot 1) for TAA
        if (historyTexId > 0 && config.isFeatureEnabled(OmniFeature.TAA)) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE1);
            GlStateManager._bindTexture(historyTexId);
            GL20C.glUniform1i(uHistoryTex, 1);
        }

        // Draw full-screen quad
        GL30C.glBindVertexArray(vaoId);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 6);
        GL30C.glBindVertexArray(0);

        GL20C.glUseProgram(0);
    }

    @Override
    public void close() {
        if (initialized) {
            GL20C.glDeleteProgram(programId);
            GL30C.glDeleteVertexArrays(vaoId);
            GL15C.glDeleteBuffers(vboId);
            initialized = false;
        }
    }
}
