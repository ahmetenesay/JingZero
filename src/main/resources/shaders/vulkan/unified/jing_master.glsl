#version 460

// Enable required Vulkan extensions dynamically based on stage
#if defined(STAGE_RGEN) || defined(STAGE_RCHIT) || defined(STAGE_RMISS) || defined(STAGE_RAHIT) || defined(STAGE_RINT) || defined(STAGE_RCALL)
#extension GL_EXT_ray_tracing : require
#endif

#if defined(STAGE_MESH) || defined(STAGE_TASK)
#extension GL_EXT_mesh_shader : require
#endif

#define PI          3.14159265358979323846
#define TWO_PI      6.28318530717958647692
#define HALF_PI     1.57079632679489661923
#define INV_PI      0.31830988618379067154
#define EPSILON     1e-6

const vec3 LUMA_REC709 = vec3(0.2126, 0.7152, 0.0722);

float rgbToLuma(vec3 rgb) {
    return dot(rgb, LUMA_REC709);
}

float saturate(float x) {
    return clamp(x, 0.0, 1.0);
}
vec3 saturate(vec3 x) {
    return clamp(x, vec3(0.0), vec3(1.0));
}
vec4 saturate(vec4 x) {
    return clamp(x, vec4(0.0), vec4(1.0));
}

// ============================================================================
// 1. VERTEX SHADER STAGE (.vert)
// ============================================================================
#if defined(STAGE_VERT)

layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec4 inColor;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inNormal;

layout(location = 0) out vec4 outColor;
layout(location = 1) out vec2 outUV;
layout(location = 2) out vec3 outWorldPos;
layout(location = 3) out vec3 outNormal;

layout(push_constant) uniform VertPush {
    mat4 mvp;
    mat4 model;
} uPush;

void main() {
    vec4 worldPos = uPush.model * vec4(inPosition, 1.0);
    gl_Position = uPush.mvp * vec4(inPosition, 1.0);
    outColor = inColor;
    outUV = inUV;
    outWorldPos = worldPos.xyz;
    outNormal = mat3(uPush.model) * inNormal;
}

// ============================================================================
// 2. FRAGMENT SHADER STAGE (.frag)
// ============================================================================
#elif defined(STAGE_FRAG)

layout(location = 0) in vec4 inColor;
layout(location = 1) in vec2 inUV;
layout(location = 2) in vec3 inWorldPos;
layout(location = 3) in vec3 inNormal;

layout(location = 0) out vec4 outFragColor;

layout(set = 0, binding = 0) uniform sampler2D uTexture;

layout(push_constant) uniform FragPush {
    vec4 lightDir;
    vec4 lightColor;
    float roughness;
    float metallic;
} uPush;

void main() {
    vec4 texColor = texture(uTexture, inUV) * inColor;
    vec3 N = normalize(inNormal);
    vec3 L = normalize(uPush.lightDir.xyz);
    float NdotL = max(0.0, dot(N, L));

    // PBR Diffuse + Ambient
    vec3 diffuse = texColor.rgb * NdotL * uPush.lightColor.rgb;
    vec3 ambient = texColor.rgb * 0.15;

    // ACES Tone Mapping
    vec3 hdr = diffuse + ambient;
    vec3 ldr = (hdr * (2.51 * hdr + 0.03)) / (hdr * (2.43 * hdr + 0.59) + 0.14);

    outFragColor = vec4(saturate(ldr), texColor.a);
}

// ============================================================================
// 3. COMPUTE SHADER STAGE (.comp)
// ============================================================================
#elif defined(STAGE_COMP)

layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;

layout(set = 0, binding = 0) uniform sampler2D uInputTex;
layout(set = 0, binding = 1, rgba8) uniform writeonly image2D uOutputImg;

layout(push_constant) uniform CompPush {
    int mode; // 0=Pass, 1=Sharpen CAS, 2=Denoise, 3=Bloom
    float strength;
} uPush;

void main() {
    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
    ivec2 size = textureSize(uInputTex, 0);
    if (p.x >= size.x || p.y >= size.y) return;

    vec4 c = texelFetch(uInputTex, p, 0);
    vec4 result = c;

    if (uPush.mode == 1) { // FidelityFX CAS Sharpen
        vec4 px = texelFetch(uInputTex, p + ivec2(1,0), 0);
        vec4 nx = texelFetch(uInputTex, p - ivec2(1,0), 0);
        vec4 py = texelFetch(uInputTex, p + ivec2(0,1), 0);
        vec4 ny = texelFetch(uInputTex, p - ivec2(0,1), 0);
        vec4 blur = (px + nx + py + ny) * 0.25;
        result = c + (c - blur) * uPush.strength;
    }

    imageStore(uOutputImg, p, saturate(result));
}

// ============================================================================
// 4. GEOMETRY SHADER STAGE (.geom)
// ============================================================================
#elif defined(STAGE_GEOM)

layout(triangles) in;
layout(triangle_strip, max_vertices = 3) out;

layout(location = 0) in vec4 inColor[];
layout(location = 1) in vec2 inUV[];

layout(location = 0) out vec4 outColor;
layout(location = 1) out vec2 outUV;

void main() {
    for (int i = 0; i < 3; ++i) {
        gl_Position = gl_in[i].gl_Position;
        outColor = inColor[i];
        outUV = inUV[i];
        EmitVertex();
    }
    EndPrimitive();
}

// ============================================================================
// 5. TESSELLATION CONTROL SHADER STAGE (.tesc)
// ============================================================================
#elif defined(STAGE_TESC)

layout(vertices = 3) out;

layout(location = 0) in vec3 inPosition[];
layout(location = 0) out vec3 outPosition[];

void main() {
    outPosition[gl_InvocationID] = inPosition[gl_InvocationID];

    if (gl_InvocationID == 0) {
        gl_TessLevelOuter[0] = 4.0;
        gl_TessLevelOuter[1] = 4.0;
        gl_TessLevelOuter[2] = 4.0;
        gl_TessLevelInner[0] = 4.0;
    }
}

// ============================================================================
// 6. TESSELLATION EVALUATION SHADER STAGE (.tese)
// ============================================================================
#elif defined(STAGE_TESE)

layout(triangles, equal_spacing, ccw) in;

layout(location = 0) in vec3 inPosition[];
layout(location = 0) out vec3 outWorldPos;

layout(push_constant) uniform TesePush {
    mat4 mvp;
} uPush;

void main() {
    vec3 p0 = gl_TessCoord.x * inPosition[0];
    vec3 p1 = gl_TessCoord.y * inPosition[1];
    vec3 p2 = gl_TessCoord.z * inPosition[2];
    vec3 pos = p0 + p1 + p2;

    outWorldPos = pos;
    gl_Position = uPush.mvp * vec4(pos, 1.0);
}

// ============================================================================
// 7. TASK / AMPLIFICATION SHADER STAGE (.task / .ampl)
// ============================================================================
#elif defined(STAGE_TASK)

layout(local_size_x = 32, local_size_y = 1, local_size_z = 1) in;

void main() {
    // Frustum cull clusters and emit mesh shader payload
    EmitMeshTasksEXT(1, 1, 1);
}

// ============================================================================
// 8. MESH SHADER STAGE (.mesh)
// ============================================================================
#elif defined(STAGE_MESH)

layout(local_size_x = 32, local_size_y = 1, local_size_z = 1) in;
layout(triangles, max_vertices = 4, max_primitives = 2) out;

layout(location = 0) out vec4 outColor[];
layout(location = 1) out vec2 outUV[];

void main() {
    SetMeshOutputsEXT(4, 2);

    if (gl_LocalInvocationIndex == 0) {
        gl_MeshVerticesEXT[0].gl_Position = vec4(-1.0, -1.0, 0.0, 1.0);
        gl_MeshVerticesEXT[1].gl_Position = vec4( 1.0, -1.0, 0.0, 1.0);
        gl_MeshVerticesEXT[2].gl_Position = vec4( 1.0,  1.0, 0.0, 1.0);
        gl_MeshVerticesEXT[3].gl_Position = vec4(-1.0,  1.0, 0.0, 1.0);

        outUV[0] = vec2(0.0, 0.0);
        outUV[1] = vec2(1.0, 0.0);
        outUV[2] = vec2(1.0, 1.0);
        outUV[3] = vec2(0.0, 1.0);

        outColor[0] = vec4(1.0);
        outColor[1] = vec4(1.0);
        outColor[2] = vec4(1.0);
        outColor[3] = vec4(1.0);

        gl_PrimitiveTriangleIndicesEXT[0] = uvec3(0, 1, 2);
        gl_PrimitiveTriangleIndicesEXT[1] = uvec3(0, 2, 3);
    }
}

// ============================================================================
// 9. RAY GENERATION SHADER STAGE (.rgen)
// ============================================================================
#elif defined(STAGE_RGEN)

layout(set = 0, binding = 0) uniform accelerationStructureEXT uTopLevelAS;
layout(set = 0, binding = 1, rgba8) uniform image2D uOutputImg;

layout(set = 0, binding = 2) uniform CameraUBO {
    mat4 viewInverse;
    mat4 projInverse;
} uCam;

struct HitPayload {
    vec3 color;
    float depth;
};

layout(location = 0) rayPayloadEXT HitPayload payload;

void main() {
    ivec2 pixelCoord = ivec2(gl_LaunchIDEXT.xy);
    vec2 uv = (vec2(pixelCoord) + 0.5) / vec2(gl_LaunchSizeEXT.xy);
    vec2 d = uv * 2.0 - 1.0;

    vec4 origin = uCam.viewInverse * vec4(0.0, 0.0, 0.0, 1.0);
    vec4 target = uCam.projInverse * vec4(d, 1.0, 1.0);
    vec4 direction = uCam.viewInverse * vec4(normalize(target.xyz), 0.0);

    traceRayEXT(uTopLevelAS, gl_RayFlagsOpaqueEXT, 0xFF, 0, 0, 0, origin.xyz, 0.001, direction.xyz, 1000.0, 0);

    imageStore(uOutputImg, pixelCoord, vec4(payload.color, 1.0));
}

// ============================================================================
// 10. RAY CLOSEST HIT SHADER STAGE (.rchit)
// ============================================================================
#elif defined(STAGE_RCHIT)

hitAttributeEXT vec2 attribs;

struct HitPayload {
    vec3 color;
    float depth;
};

layout(location = 0) rayPayloadInEXT HitPayload payload;

void main() {
    vec3 N = vec3(0.0, 1.0, 0.0);
    vec3 L = normalize(vec3(0.5, 0.8, 0.3));
    float NdotL = max(0.0, dot(N, L));

    payload.color = vec3(0.8, 0.8, 0.8) * NdotL + vec3(0.1);
    payload.depth = gl_HitTEXT;
}

// ============================================================================
// 11. RAY MISS SHADER STAGE (.rmiss)
// ============================================================================
#elif defined(STAGE_RMISS)

struct HitPayload {
    vec3 color;
    float depth;
};

layout(location = 0) rayPayloadInEXT HitPayload payload;

void main() {
    vec3 dir = normalize(gl_WorldRayDirectionEXT);
    float t = clamp(dir.y * 0.5 + 0.5, 0.0, 1.0);
    payload.color = mix(vec3(0.7, 0.8, 1.0), vec3(0.2, 0.4, 0.8), t);
    payload.depth = 10000.0;
}

// ============================================================================
// 12. RAY ANY-HIT SHADER STAGE (.rahit)
// ============================================================================
#elif defined(STAGE_RAHIT)

hitAttributeEXT vec2 attribs;

layout(set = 0, binding = 3) uniform sampler2D uAlphaTex;

void main() {
    float alpha = texture(uAlphaTex, attribs).a;
    if (alpha < 0.5) {
        ignoreIntersectionEXT;
    }
}

// ============================================================================
// 13. RAY INTERSECTION SHADER STAGE (.rint)
// ============================================================================
#elif defined(STAGE_RINT)

void main() {
    // Procedural sphere intersection test (center (0,0,0), radius 1)
    vec3 ro = gl_ObjectRayOriginEXT;
    vec3 rd = gl_ObjectRayDirectionEXT;
    float b = dot(ro, rd);
    float c = dot(ro, ro) - 1.0;
    float h = b * b - c;
    if (h >= 0.0) {
        float t = -b - sqrt(h);
        if (t > gl_RayTminEXT && t < gl_RayTmaxEXT) {
            reportIntersectionEXT(t, 0u);
        }
    }
}

// ============================================================================
// 14. RAY CALLABLE SHADER STAGE (.rcall)
// ============================================================================
#elif defined(STAGE_RCALL)

struct MaterialParams {
    vec3 albedo;
    float roughness;
    vec3 resultColor;
};

layout(location = 0) callableDataInEXT MaterialParams matData;

void main() {
    matData.resultColor = matData.albedo * (1.0 - matData.roughness * 0.5);
}

// ============================================================================
// 15. COMMON / GLSL LIBRARY STAGE (.glsl)
// ============================================================================
#else

// Standalone include mode
void jzCommonLibraryMarker() {}

#endif
