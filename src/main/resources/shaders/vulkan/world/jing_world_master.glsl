#version 460

#if defined(STAGE_TASK) || defined(STAGE_MESH)
#extension GL_EXT_mesh_shader : require
#endif

#if defined(STAGE_RGEN) || defined(STAGE_RCHIT) || defined(STAGE_RMISS) || defined(STAGE_RAHIT) || defined(STAGE_RINT) || defined(STAGE_RCALL)
#extension GL_EXT_ray_tracing : require
#endif

#define PI 3.14159265358979323846
#define TWO_PI 6.28318530717958647692

// =============================================================
// VERTEX STAGE
// =============================================================
#if defined(STAGE_VERT)
layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;
layout(location = 0) out vec2 outUV;
layout(location = 1) out vec3 outNormal;

layout(push_constant) uniform VertPC { mat4 mvp; } uPC;

void main() {
    outUV = inUV;
    outNormal = inNormal;
    gl_Position = uPC.mvp * vec4(inPosition, 1.0);
}

// =============================================================
// FRAGMENT STAGE
// =============================================================
#elif defined(STAGE_FRAG)
layout(location = 0) in vec2 inUV;
layout(location = 0) out vec4 outColor;
layout(set = 0, binding = 0) uniform sampler2D uTex;

void main() {
    outColor = texture(uTex, inUV);
}

// =============================================================
// COMPUTE STAGE
// =============================================================
#elif defined(STAGE_COMP)
layout(local_size_x = 16, local_size_y = 16) in;
layout(set = 0, binding = 0) uniform sampler2D uInputTex;
layout(set = 0, binding = 1, rgba16f) uniform writeonly image2D uOutputImage;

void main() {
    ivec2 p = ivec2(gl_GlobalInvocationID.xy);
    vec4 c = texelFetch(uInputTex, p, 0);
    imageStore(uOutputImage, p, c);
}

// =============================================================
// GEOMETRY STAGE
// =============================================================
#elif defined(STAGE_GEOM)
layout(triangles) in;
layout(triangle_strip, max_vertices = 3) out;
layout(location = 0) in vec2 inUV[];
layout(location = 0) out vec2 outUV;

void main() {
    for (int i = 0; i < 3; ++i) {
        gl_Position = gl_in[i].gl_Position;
        outUV = inUV[i];
        EmitVertex();
    }
    EndPrimitive();
}

// =============================================================
// TESSELLATION CONTROL STAGE
// =============================================================
#elif defined(STAGE_TESC)
layout(vertices = 3) out;
layout(location = 0) in vec2 inUV[];
layout(location = 0) out vec2 outUV[];

void main() {
    outUV[gl_InvocationID] = inUV[gl_InvocationID];
    if (gl_InvocationID == 0) {
        gl_TessLevelOuter[0] = 4.0;
        gl_TessLevelOuter[1] = 4.0;
        gl_TessLevelOuter[2] = 4.0;
        gl_TessLevelInner[0] = 4.0;
    }
    gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
}

// =============================================================
// TESSELLATION EVALUATION STAGE
// =============================================================
#elif defined(STAGE_TESE)
layout(triangles, equal_spacing, ccw) in;
layout(location = 0) in vec2 inUV[];
layout(location = 0) out vec2 outUV;

void main() {
    vec3 b = gl_TessCoord;
    gl_Position = b.x * gl_in[0].gl_Position + b.y * gl_in[1].gl_Position + b.z * gl_in[2].gl_Position;
    outUV = b.x * inUV[0] + b.y * inUV[1] + b.z * inUV[2];
}

// =============================================================
// TASK SHADER STAGE
// =============================================================
#elif defined(STAGE_TASK)
layout(local_size_x = 32) in;
void main() {
    EmitMeshTasksEXT(1, 1, 1);
}

// =============================================================
// MESH SHADER STAGE
// =============================================================
#elif defined(STAGE_MESH)
layout(local_size_x = 32) in;
layout(triangles, max_vertices = 3, max_primitives = 1) out;
layout(location = 0) out vec2 outUV[];

void main() {
    SetMeshOutputsEXT(3, 1);
    gl_MeshVerticesEXT[0].gl_Position = vec4(-1.0, -1.0, 0.0, 1.0);
    gl_MeshVerticesEXT[1].gl_Position = vec4( 3.0, -1.0, 0.0, 1.0);
    gl_MeshVerticesEXT[2].gl_Position = vec4(-1.0,  3.0, 0.0, 1.0);
    outUV[0] = vec2(0.0, 0.0);
    outUV[1] = vec2(2.0, 0.0);
    outUV[2] = vec2(0.0, 2.0);
    gl_PrimitiveTriangleIndicesEXT[0] = uvec3(0, 1, 2);
}

// =============================================================
// RAY GENERATION STAGE
// =============================================================
#elif defined(STAGE_RGEN)
layout(set = 0, binding = 0) uniform accelerationStructureEXT uTLAS;
layout(set = 0, binding = 1, rgba16f) uniform image2D uOutRay;
layout(location = 0) rayPayloadEXT vec4 RayPayload;

void main() {
    uvec2 pixel = gl_LaunchIDEXT.xy;
    RayPayload = vec4(0.0);
    traceRayEXT(uTLAS, gl_RayFlagsOpaqueEXT, 0xFF, 0, 0, 0, vec3(0.0), 0.001, vec3(0.0, 0.0, 1.0), 1000.0, 0);
    imageStore(uOutRay, ivec2(pixel), RayPayload);
}

// =============================================================
// CLOSEST HIT STAGE
// =============================================================
#elif defined(STAGE_RCHIT)
hitAttributeEXT vec2 attribs;
layout(location = 0) rayPayloadInEXT vec4 RayPayload;
void main() {
    RayPayload = vec4(attribs, 1.0, 1.0);
}

// =============================================================
// MISS STAGE
// =============================================================
#elif defined(STAGE_RMISS)
layout(location = 0) rayPayloadInEXT vec4 RayPayload;
void main() {
    RayPayload = vec4(0.2, 0.4, 0.8, 1.0);
}

// =============================================================
// ANY-HIT STAGE
// =============================================================
#elif defined(STAGE_RAHIT)
hitAttributeEXT vec2 attribs;
void main() {
    if (attribs.x < 0.1) ignoreIntersectionEXT;
}

// =============================================================
// INTERSECTION STAGE
// =============================================================
#elif defined(STAGE_RINT)
void main() {
    reportIntersectionEXT(1.0, 0u);
}

// =============================================================
// CALLABLE STAGE
// =============================================================
#elif defined(STAGE_RCALL)
layout(location = 0) callableDataInEXT vec4 CallData;
void main() {
    CallData *= 0.5;
}

// =============================================================
// COMMON / GLSL INCLUDE FALLBACK
// =============================================================
#else
// Shared declarations when included as pure GLSL header
#endif
