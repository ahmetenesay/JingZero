#version 460

// ==============================================================================
// JingZero Hardware Meshlet Sun Shadow Map Depth-Only Alpha-Test Fragment Shader
// ==============================================================================
// Solid opaque blocks return with ZERO texture fetches (pure Early-Z/ROP speed);
// translucent water/glass are discarded; alpha-cutout leaves/plants test alpha
// so tree canopies cast crisp wind-animated dappled sunlight onto terrain!
// ==============================================================================

layout(location = 0) in vec2 inUv;
layout(location = 1) flat in uvec2 inSliceAndFlags;

layout(std140, set = 0, binding = 3) uniform Tier3SceneUBO {
    vec4 sunDirIntensity;
    vec4 skyZenithFog;
    vec4 skyHorizonAmbient;
    vec4 camPosTime;
    ivec4 targetedBlockPos;
    vec4 mipAdaptiveParams;
    vec4 dimFlags;
    mat4 prevViewProj;
    vec4 prevCamDelta;
} scene;

layout(set = 1, binding = 0) uniform sampler2D uBlockAtlas;
layout(set = 2, binding = 0) uniform sampler2DArray BlockTextures;

void main() {
    uint pbrFlags = inSliceAndFlags.y;
    // Translucent water/glass (2048u) AND transparent optical dielectrics like Diamond Block (32768u)
    // must NOT cast pitch-black opaque depth shadows — mask-0x02 HWRT handles their colored caustics!
    if ((pbrFlags & (2048u | 32768u)) != 0u) {
        discard;
    }
    // Alpha-cutout foliage (leaves, tall grass, flowers, vines, rails): alpha test at mip 1 for fast cache-friendly dappled shadows
    if ((pbrFlags & 1024u) != 0u) {
        uint sliceId = inSliceAndFlags.x & 0xFFFFu;
        bool use5Ch = (scene.dimFlags.x > 0.5) && ((pbrFlags & 1u) != 0u) && (sliceId > 0u);
        float alpha = use5Ch
        ? textureLod(BlockTextures, vec3(inUv, float(sliceId)), 1.0).a
        : textureLod(uBlockAtlas, inUv, 1.0).a;
        if (alpha < 0.48) {
            discard;
        }
    }
}
