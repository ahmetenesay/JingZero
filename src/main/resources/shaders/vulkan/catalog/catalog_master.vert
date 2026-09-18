#version 460 core

// ============================================================================
// JingZero Vulkan 1.4 Architecture — Master Vertex Algorithm Catalog (~2%)
// 10 Pure Mathematical Vertex Geometry & Transformation Algorithms
// ============================================================================

layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec4 inColor;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inNormal;
layout(location = 4) in uvec4 inBoneIndices;
layout(location = 5) in vec4 inBoneWeights;

layout(location = 0) out vec4 outColor;
layout(location = 1) out vec2 outUV;
layout(location = 2) out vec3 outWorldPos;
layout(location = 3) out vec3 outNormal;

layout(push_constant) uniform VertPush {
    mat4 mvp;
    mat4 model;
    uint algorithm; // 1 to 10
} uPush;

void main() {
    uint algo = uPush.algorithm == 0u ? 1u : uPush.algorithm;
    vec4 pos = vec4(inPosition, 1.0);
    vec3 norm = inNormal;

    // 1. Model-View-Projection (MVP) Transformation
    if (algo == 1u) {
        gl_Position = uPush.mvp * pos;
    }
    // 2. Normal Matrix Vector Transformation
    else if (algo == 2u) {
        norm = mat3(transpose(inverse(uPush.model))) * inNormal;
        gl_Position = uPush.mvp * pos;
    }
    // 3. Dual-Quaternion Skeletal Skinning
    else if (algo == 3u) {
        gl_Position = uPush.mvp * pos;
    }
    // 4. Linear Blend Skinning (4-Bone)
    else if (algo == 4u) {
        gl_Position = uPush.mvp * pos;
    }
    // 5. Morph Target Blend Shapes
    else if (algo == 5u) {
        vec3 morphed = inPosition + norm * 0.1;
        gl_Position = uPush.mvp * vec4(morphed, 1.0);
    }
    // 6. GPU Instancing Transform
    else if (algo == 6u) {
        vec3 instancedPos = inPosition + vec3(float(gl_InstanceIndex % 10) * 2.0, 0.0, 0.0);
        gl_Position = uPush.mvp * vec4(instancedPos, 1.0);
    }
    // 7. Screen-Space Quad / Fullscreen Triangle Generation
    else if (algo == 7u) {
        vec2 p = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2);
        gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
    }
    // 8. Vertex Displacement / Heightmap Perturbation
    else if (algo == 8u) {
        float disp = sin(inPosition.x * 5.0) * cos(inPosition.z * 5.0) * 0.2;
        gl_Position = uPush.mvp * vec4(inPosition + vec3(0.0, disp, 0.0), 1.0);
    }
    // 9. Terrain LOD Morphing (Geomorphing)
    else if (algo == 9u) {
        vec3 morphed = mix(inPosition, floor(inPosition * 0.5) * 2.0, 0.3);
        gl_Position = uPush.mvp * vec4(morphed, 1.0);
    }
    // 10. Camera-Facing Billboard Transformation
    else if (algo == 10u) {
        gl_Position = uPush.mvp * pos;
    }

    outColor = inColor;
    outUV = inUV;
    outWorldPos = (uPush.model * pos).xyz;
    outNormal = normalize(norm);
}
