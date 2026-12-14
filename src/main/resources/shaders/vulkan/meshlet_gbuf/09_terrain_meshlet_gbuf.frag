#version 460

// ==============================================================================
// JingZero Hybrid Meshlet Primary Visibility G-Buffer Fragment Shader (4-MRT)
// ==============================================================================
// Executes opaque primary terrain visibility directly on RTX hardware rasterizers
// (paired with 08_terrain_meshlet_task/mesh + Hi-Z occlusion culling), outputting
// Albedo+AO, WorldNormal+Roughness, Exact MotionVectors+Metal+Emissive, and
// WorldPos+ValidMask so HWRT RayGen can skip primary traceRayEXT for raster hits!
// ==============================================================================

layout (location = 0) in vec3 inNormal;
layout (location = 1) in vec2 inUv;
layout (location = 2) in vec4 inColor;
layout (location = 3) in vec3 inWorldPos;
layout (location = 4) flat in uvec2 inSliceAndFlags;
layout (location = 5) in vec4 inCurrClipPos;
layout (location = 6) in vec4 inPrevClipPos;

layout (std140, set = 0, binding = 3) uniform Tier3SceneUBO {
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

layout (set = 1, binding = 0) uniform sampler2D uBlockAtlas;

layout (set = 2, binding = 0) uniform sampler2DArray BlockTextures;
layout (set = 2, binding = 1) uniform sampler2DArray BlockNormalTextures;
layout (set = 2, binding = 2) uniform sampler2DArray BlockAoTextures;
layout (set = 2, binding = 3) uniform sampler2DArray BlockEdgeTextures;
layout (set = 2, binding = 4) uniform sampler2DArray BlockRHGSBMTextures;

layout (location = 0) out vec4 outGbufAlbedoAo;      // RGBA16F: rgb = linear albedo, a = AO
layout (location = 1) out vec4 outGbufNormalRough;   // RGBA16F: rgb = world shading normal, a = roughness
layout (location = 2) out vec4 outGbufMotionMetal;   // RGBA16F: rg = screen-space UV motion (prevUV - currUV), b = metalness, a = emissiveFlag
layout (location = 3) out vec4 outGbufWorldPosValid; // RGBA32F: xyz = exact world position, w = 1.0 (valid raster primary hit)

float jzSrgbToLinear(float c) { float x = clamp(c, 0.0, 1.0); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzSrgbToLinear(vec3 c) { vec3 x = clamp(c, vec3(0.0), vec3(1.0)); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }

void main() {
    uint sliceId = inSliceAndFlags.x & 0xFFFFu;
    uint physId = (inSliceAndFlags.x >> 16u) & 0xFFFFu;
    uint pbrFlags = inSliceAndFlags.y;
    bool use5Ch = (scene.dimFlags.x > 0.5) && ((pbrFlags & 1u) != 0u) && (sliceId > 0u);

    // Cutout / translucent blocks stay on exact HWRT primary traversal for OMM + glass/water refraction
    if ((pbrFlags & (1024u | 2048u)) != 0u) {
        discard;
    }

    float screenW = max(1.0, scene.mipAdaptiveParams.x);
    float screenH = max(1.0, scene.mipAdaptiveParams.y);
    float resNorm = sqrt(screenW * screenH) / sqrt(1920.0 * 1080.0);
    float gradScale = exp2(clamp(scene.mipAdaptiveParams.w, -1.5, 1.5)) / clamp(sqrt(resNorm), 0.70, 1.40);
    vec2 dUdx = dFdx(inUv) * gradScale;
    vec2 dUdy = dFdy(inUv) * gradScale;

    vec3 albedo;
    float alpha;
    vec3 geomN = normalize(inNormal);
    vec3 shadingN = geomN;
    float ao = 1.0;
    float roughness = 0.72;
    float metalness = 0.0;

    if (use5Ch) {
        float diffSlice = float(sliceId);
        float physSlice = ((pbrFlags & 512u) != 0u && physId > 0u) ? float(physId) : diffSlice;
        vec2 uv = inUv;
        vec3 upRef = abs(geomN.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        vec3 T = normalize(cross(upRef, geomN));
        vec3 B = cross(geomN, T);
        vec3 viewW = scene.camPosTime.xyz - inWorldPos;
        float hitDist = length(viewW);

        // Continuous 50%-Centered 3D Relief POM inside Hybrid G-Buffer so DLSS/XeSS/AA toggles NEVER strip/break POM!
        if ((pbrFlags & 256u) != 0u && hitDist < 20.0) {
            vec3 Vw = viewW / max(hitDist, 1e-4);
            vec3 viewTS = vec3(dot(Vw, T), dot(Vw, B), dot(Vw, geomN));
            float vz = abs(viewTS.z);
            float distFade = 1.0 - smoothstep(12.0, 20.0, hitDist);
            float angleTaper = smoothstep(0.06, 0.24, vz);
            float depthPom = 0.075 * distFade * angleTaper;
            if (depthPom > 1e-4) {
                vec2 dirUV = vec2(-viewTS.x, -viewTS.y) * (depthPom / max(vz, 0.24));
                vec2 uvTop = uv - dirUV * 0.5;
                float tPrev = 0.0, tCurr = 0.0, hPrev = texture(BlockRHGSBMTextures, vec3(uvTop, physSlice)).r;
                float hCurr = hPrev;
                bool hit = (hPrev >= 1.0 - 1e-4);
                const int STEPS = 12;
                float dt = 1.0 / float(STEPS);
                if (!hit) {
                    for (int s = 1; s <= STEPS; ++s) {
                        tCurr = float(s) * dt;
                        hCurr = texture(BlockRHGSBMTextures, vec3(uvTop + dirUV * tCurr, physSlice)).r;
                        if (hCurr >= (1.0 - tCurr)) { hit = true; break; }
                        tPrev = tCurr;
                        hPrev = hCurr;
                    }
                }
                float tHit = hit ? tCurr : 1.0;
                if (hit && tCurr > tPrev) {
                    float loDiff = hPrev - (1.0 - tPrev);
                    float hiDiff = hCurr - (1.0 - tCurr);
                    float sec = (abs(hiDiff - loDiff) > 1e-4) ? clamp(-loDiff / (hiDiff - loDiff), 0.0, 1.0) : 0.5;
                    tHit = mix(tPrev, tCurr, sec);
                    vec2 midUV = uvTop + dirUV * tHit;
                    float hM = texture(BlockRHGSBMTextures, vec3(midUV, physSlice)).r;
                    if (hM >= (1.0 - tHit)) tHit = mix(tPrev, tHit, 0.5); else tHit = mix(tHit, tCurr, 0.5);
                }
                uv = uvTop + dirUV * tHit;
            }
        }

        vec4 diff = textureGrad(BlockTextures, vec3(uv, diffSlice), dUdx, dUdy);
        albedo = diff.rgb;
        alpha = diff.a;
        if ((pbrFlags & 16u) == 0u) {
            albedo *= jzSrgbToLinear(inColor.rgb);
        } else {
            float lumaShade = max(inColor.r, max(inColor.g, inColor.b));
            albedo *= jzSrgbToLinear(clamp(lumaShade, 0.25, 1.0));
        }

        if ((pbrFlags & 32u) != 0u) {
            vec3 rawN = textureGrad(BlockNormalTextures, vec3(uv, physSlice), dUdx, dUdy).rgb * 2.0 - 1.0;
            shadingN = normalize(T * rawN.x + B * rawN.y + geomN * max(0.15, rawN.z));
        }
        if ((pbrFlags & 64u) != 0u) {
            ao = clamp(textureGrad(BlockAoTextures, vec3(uv, physSlice), dUdx, dUdy).r, 0.25, 1.0);
        }
        if ((pbrFlags & 256u) != 0u) {
            vec3 rhg = textureGrad(BlockRHGSBMTextures, vec3(uv, physSlice), dUdx, dUdy).rgb;
            roughness = clamp(1.0 - rhg.g, 0.06, 0.96);
            metalness = clamp(rhg.b, 0.0, 1.0);
        }
    } else {
        vec4 texColor = textureGrad(uBlockAtlas, inUv, dUdx, dUdy);
        albedo = jzSrgbToLinear(texColor.rgb * inColor.rgb);
        alpha = texColor.a * inColor.a;
    }

    if (alpha < 0.5) {
        discard;
    }

    // Analytical Screen-Space Motion Vector (prevUV - currUV) for Zero-Ghosting Reprojection & XeSS/DLSS
    vec2 motionUv = vec2(0.0);
    if (scene.dimFlags.w > 0.5 && abs(inCurrClipPos.w) > 1e-5 && abs(inPrevClipPos.w) > 1e-5) {
        vec2 currNdc = inCurrClipPos.xy / inCurrClipPos.w;
        vec2 prevNdc = inPrevClipPos.xy / inPrevClipPos.w;
        vec2 currUv = vec2(currNdc.x * 0.5 + 0.5, 0.5 - currNdc.y * 0.5);
        vec2 prevUv = vec2(prevNdc.x * 0.5 + 0.5, 0.5 - prevNdc.y * 0.5);
        vec2 mv = prevUv - currUv;
        motionUv = all(equal(mv, mv)) ? clamp(mv, vec2(-1.0), vec2(1.0)) : vec2(0.0);
    }

    float emissiveHint = ((pbrFlags & 8u) != 0u) ? 1.0 : 0.0;

    outGbufAlbedoAo = vec4(max(albedo, vec3(0.0)), ao);
    outGbufNormalRough = vec4(normalize(shadingN), roughness);
    outGbufMotionMetal = vec4(motionUv, metalness, emissiveHint);
    outGbufWorldPosValid = vec4(inWorldPos, 1.0);
}
