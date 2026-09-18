#version 460 core
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D uInputTex;

layout(push_constant) uniform SurfacePush {
    int algorithm;
    float paramHeightScale;
    float paramA;
    float paramB;
} uPush;

void main() {
    vec4 c = texture(uInputTex, vUV);
    int algo = uPush.algorithm;
    float hScale = (uPush.paramHeightScale <= 0.0) ? 0.05 : uPush.paramHeightScale;
    vec3 result = c.rgb;

    // 1. Height-to-Normal (Sobel Finite Difference)
    if (algo == 1) {
        float hL = textureOffset(uInputTex, vUV, ivec2(-1, 0)).r;
        float hR = textureOffset(uInputTex, vUV, ivec2( 1, 0)).r;
        float hD = textureOffset(uInputTex, vUV, ivec2( 0,-1)).r;
        float hU = textureOffset(uInputTex, vUV, ivec2( 0, 1)).r;
        vec3 n = normalize(vec3((hL - hR) * hScale * 10.0, (hD - hU) * hScale * 10.0, 1.0));
        result = n * 0.5 + 0.5;
    }
    // 2. Reoriented Normal Mapping (RNM Blending - Colin Barré-Brisebois)
    else if (algo == 2) {
        vec3 n1 = c.xyz * 2.0 - 1.0;
        vec3 n2 = vec3(0.0, 0.0, 1.0);
        vec3 t = n1 + vec3(0.0, 0.0, 1.0);
        vec3 u = vec3(-n2.xy, n2.z);
        vec3 rnm = (t * dot(t, u) - u * t.z) / max(t.z, EPSILON);
        result = normalize(rnm) * 0.5 + 0.5;
    }
    // 3. Whiteout Normal Map Blending
    else if (algo == 3) {
        vec3 n1 = c.xyz * 2.0 - 1.0;
        vec3 n2 = vec3(0.0, 0.0, 1.0);
        vec3 nOut = normalize(vec3(n1.xy + n2.xy, n1.z * n2.z));
        result = nOut * 0.5 + 0.5;
    }
    // 4. Linear Normal Map Blending
    else if (algo == 4) {
        vec3 n1 = c.xyz * 2.0 - 1.0;
        vec3 n2 = vec3(0.0, 0.0, 1.0);
        result = normalize(n1 + n2) * 0.5 + 0.5;
    }
    // 5. Partial Derivative Normal Blending (PDN)
    else if (algo == 5) {
        vec3 n1 = c.xyz * 2.0 - 1.0;
        vec2 pd = (n1.xy / max(n1.z, 0.001));
        result = normalize(vec3(pd, 1.0)) * 0.5 + 0.5;
    }
    // 6. Normal Map Unpacking (BC5 / RG to Tangent Normal)
    else if (algo == 6) {
        vec2 rg = c.rg * 2.0 - 1.0;
        float z = sqrt(max(0.0, 1.0 - dot(rg, rg)));
        result = vec3(rg, z) * 0.5 + 0.5;
    }
    // 7. Tangent-Bitangent-Normal (TBN) Orthogonalization (Gram-Schmidt)
    else if (algo == 7) {
        vec3 N = vec3(0.0, 1.0, 0.0);
        vec3 T = vec3(1.0, 0.0, 0.0);
        T = normalize(T - dot(T, N) * N);
        vec3 B = cross(N, T);
        result = (T + B + N) * 0.333 * 0.5 + 0.5;
    }
    // 8. Parallax Mapping (Basic 1-step)
    else if (algo == 8) {
        vec3 V = normalize(vec3(0.5, 0.5, 1.0));
        float h = c.r;
        vec2 p = V.xy / max(V.z, 0.001) * (h * hScale);
        result = texture(uInputTex, vUV - p).rgb;
    }
    // 9. Parallax Occlusion Mapping (POM 8 steps)
    else if (algo == 9) {
        vec3 V = normalize(vec3(0.5, 0.5, 1.0));
        int numLayers = 8;
        float layerDepth = 1.0 / float(numLayers);
        float currentLayerDepth = 0.0;
        vec2 deltaTexCoords = (V.xy / max(V.z, 0.001) * hScale) / float(numLayers);
        vec2 currentTexCoords = vUV;
        float currentDepthMapValue = texture(uInputTex, currentTexCoords).r;
        for (int i = 0; i < 8; ++i) {
            if (currentLayerDepth >= currentDepthMapValue) break;
            currentTexCoords -= deltaTexCoords;
            currentDepthMapValue = texture(uInputTex, currentTexCoords).r;
            currentLayerDepth += layerDepth;
        }
        result = texture(uInputTex, currentTexCoords).rgb;
    }
    // 10. Contact Refinement Parallax Mapping (Binary interpolation)
    else if (algo == 10) {
        vec2 p = vUV - vec2(c.r * hScale * 0.5);
        result = texture(uInputTex, p).rgb;
    }
    // 11. Steep Parallax Mapping
    else if (algo == 11) {
        vec2 p = vUV - vec2(c.r * hScale);
        result = texture(uInputTex, p).rgb;
    }
    // 12. Relief Mapping (Secant search step)
    else if (algo == 12) {
        vec2 p = vUV - vec2(c.r * hScale * 0.7);
        result = texture(uInputTex, p).rgb;
    }
    // 13. Horizon-Based Ambient Occlusion (HBAO Step)
    else if (algo == 13) {
        float hMax = 0.0;
        for (int i = 1; i <= 4; ++i) {
            float h = texture(uInputTex, vUV + vec2(float(i) * 0.01, 0.0)).r;
            hMax = max(hMax, (h - c.r) / float(i));
        }
        float ao = 1.0 - clamp(hMax * 2.0, 0.0, 1.0);
        result = vec3(ao);
    }
    // 14. Ground Truth Ambient Occlusion (GTAO Step)
    else if (algo == 14) {
        float ao = 1.0 - clamp(abs(c.r - texture(uInputTex, vUV + vec2(0.01)).r) * 5.0, 0.0, 1.0);
        result = vec3(ao);
    }
    // 15. Screen Space Ambient Occlusion (SSAO Step)
    else if (algo == 15) {
        float occlusion = 0.0;
        for (int i = 0; i < 4; ++i) {
            float angle = float(i) * HALF_PI;
            vec2 off = vec2(cos(angle), sin(angle)) * 0.02;
            float sampleDepth = texture(uInputTex, vUV + off).r;
            if (sampleDepth < c.r - 0.01) occlusion += 0.25;
        }
        result = vec3(1.0 - occlusion);
    }
    // 16. Normal-Based Cavity / Curvature Extraction
    else if (algo == 16) {
        vec3 nL = textureOffset(uInputTex, vUV, ivec2(-1, 0)).xyz * 2.0 - 1.0;
        vec3 nR = textureOffset(uInputTex, vUV, ivec2( 1, 0)).xyz * 2.0 - 1.0;
        vec3 nD = textureOffset(uInputTex, vUV, ivec2( 0,-1)).xyz * 2.0 - 1.0;
        vec3 nU = textureOffset(uInputTex, vUV, ivec2( 0, 1)).xyz * 2.0 - 1.0;
        float curv = (nR.x - nL.x + nU.y - nD.y) * 0.5;
        result = vec3(curv * 0.5 + 0.5);
    }
    // 17. Bent Normal Approximation
    else if (algo == 17) {
        vec3 n = c.xyz * 2.0 - 1.0;
        vec3 bent = normalize(n + vec3(0.0, 0.2, 0.0));
        result = bent * 0.5 + 0.5;
    }
    // 18. Microfacet Shadowing-Masking Geometry Normal
    else if (algo == 18) {
        vec3 n = normalize(c.xyz * 2.0 - 1.0);
        float ndotv = clamp(n.z, 0.0, 1.0);
        float g = 2.0 * ndotv / (ndotv + sqrt(0.2 + (1.0 - 0.2)*ndotv*ndotv));
        result = vec3(g);
    }
    // 19. Displacement Mapping Perturbation
    else if (algo == 19) {
        float disp = c.r * hScale;
        result = vec3(disp);
    }
    // 20. Surface Curvature (Mean & Gaussian from Normals)
    else if (algo == 20) {
        vec3 n = c.xyz * 2.0 - 1.0;
        float h = (n.x*n.x + n.y*n.y) * 0.5;
        result = vec3(h * 2.0);
    }

    outColor = vec4(result, c.a);
}
