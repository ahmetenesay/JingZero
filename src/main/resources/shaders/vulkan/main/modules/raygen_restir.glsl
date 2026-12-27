// =============================================================================
// JingZero Modular RayGen Sampling, Importance Samplers & ReSTIR Reservoirs
// Included by primary_raygen_impl.glsl
// =============================================================================

// =============================================================================
// 1. RNG, Spatiotemporal Blue Noise (STBN) & Owen-Scrambled Sobol
// =============================================================================

uint PCGHash(uint seed) {
    uint state = seed * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

float HashToFloat(uint hash) {
    return float(hash) / 4294967296.0;
}

float RandomFloat(inout uint seed) {
    seed = PCGHash(seed);
    return HashToFloat(seed);
}

float GoldenRatio1D(uint index) {
    return fract(float(index) * 0.618033988749895);
}

float SpatiotemporalBlueNoise(uvec2 pixelCoord, uint frameIndex) {
    return spatioTemporalBlueNoise1D(pixelCoord, frameIndex);
}

vec2 OwenScrambledSobol(uvec2 pixelCoord, uint sampleIndex, uint frameIndex) {
    uint i = ((frameIndex * 4u + sampleIndex) & 255u) + 1u;
    vec2 u;
    u.x = fract(float(bitfieldReverse(i)) / 4294967296.0);

    uint v = 0u;
    uint c = 0x80000000u;
    for (uint tmp = i; tmp != 0u; tmp >>= 1u) {
        if ((tmp & 1u) != 0u) {
            v ^= c;
        }
        c ^= (c >> 1u);
    }
    u.y = fract(float(v) / 4294967296.0);

    vec2 stbn = spatioTemporalBlueNoise2D(pixelCoord, frameIndex, sampleIndex * 19u);
    return fract(u + stbn);
}

vec2 HaltonJitter(uint frameIndex) {
    vec2 alpha = vec2(0.7548776662466927, 0.5698402909980532);
    return fract(alpha * float(frameIndex % 16u)) - 0.5;
}

float Luminance(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

float PowerHeuristic(float pdfF, float pdfG) {
    float f2 = pdfF * pdfF;
    float g2 = pdfG * pdfG;
    return f2 / (f2 + g2 + 1e-5);
}

// =============================================================================
// 2. Importance Sampling (Cosine Hemisphere & Heitz 2018 Smith-GGX VNDF)
// =============================================================================

vec3 CosineWeightedHemisphere(vec3 normal, float u1, float u2) {
    float phi = 2.0 * PI * u1;
    float cosTheta = sqrt(max(0.0, 1.0 - u2));
    float sinTheta = sqrt(max(0.0, u2));

    vec3 w = normalize(normal);
    vec3 tangent = abs(w.x) > 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 u = normalize(cross(tangent, w));
    vec3 v = cross(w, u);

    return normalize(u * (cos(phi) * sinTheta) + v * (sin(phi) * sinTheta) + w * cosTheta);
}

vec3 SampleGGXVNDF(vec3 N, vec3 V, float roughness, float u1, float u2) {
    vec3 up = abs(N.z) < 0.999 ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0);
    vec3 T = normalize(cross(up, N));
    vec3 B = cross(N, T);

    vec3 Ve = vec3(dot(V, T), dot(V, B), dot(V, N));
    if (Ve.z < 0.0) {
        Ve = -Ve;
    }

    float alpha = max(0.0001, roughness * roughness);
    vec3 Vh = normalize(vec3(alpha * Ve.x, alpha * Ve.y, Ve.z));

    float lensq = Vh.x * Vh.x + Vh.y * Vh.y;
    vec3 T1 = (lensq > 0.0) ? vec3(-Vh.y, Vh.x, 0.0) * inversesqrt(lensq) : vec3(1.0, 0.0, 0.0);
    vec3 T2 = cross(Vh, T1);

    float r = sqrt(clamp(u1, 0.0, 0.999999));
    float phi = 2.0 * PI * u2;
    float t1 = r * cos(phi);
    float t2 = r * sin(phi);
    float s = 0.5 * (1.0 + Vh.z);
    t2 = (1.0 - s) * sqrt(max(0.0, 1.0 - t1 * t1)) + s * t2;

    vec3 Nh = t1 * T1 + t2 * T2 + sqrt(max(0.0, 1.0 - t1 * t1 - t2 * t2)) * Vh;
    vec3 Ne = normalize(vec3(alpha * Nh.x, alpha * Nh.y, max(0.0, Nh.z)));
    vec3 H = normalize(Ne.x * T + Ne.y * B + Ne.z * N);

    return normalize(reflect(-V, H));
}

// =============================================================================
// 2.5 ReSTIR DI Spatiotemporal Emissive Reservoir Helpers
// =============================================================================

struct RestirReservoir {
    vec3 lightPos;
    vec3 lightColor;
    float W;
    float M;
};

RestirReservoir unpackReservoir(uvec4 raw) {
    RestirReservoir r;
    r.lightPos = vec3(uintBitsToFloat(raw.x), uintBitsToFloat(raw.y), uintBitsToFloat(raw.z));
    vec4 cw = unpackUnorm4x8(raw.w);
    r.lightColor = cw.rgb * 12.0;
    uint meta = (raw.w >> 24u) & 0xFFu;
    uint wBits = meta & 0x1Fu;
    uint mBits = (meta >> 5u) & 0x7u;
    r.W = (wBits > 0u) ? (jzSqr(float(wBits) * (1.0 / 31.0)) * 8.0) : 0.0;
    r.M = (wBits > 0u) ? float(mBits + 1u) : 0.0;
    return r;
}

uvec4 packReservoir(vec3 lightPos, vec3 lightColor, float W, float M) {
    if (W <= 1e-5 || M <= 0.0 || max(lightColor.r, max(lightColor.g, lightColor.b)) <= 1e-4) {
        return uvec4(0u);
    }
    vec3 normC = clamp(lightColor / 12.0, vec3(0.0), vec3(1.0));
    uint wBits = uint(clamp(round(sqrt(clamp(W, 0.0, 8.0) / 8.0) * 31.0), 1.0, 31.0));
    uint mBits = uint(clamp(round(M), 1.0, 8.0)) - 1u;
    uint meta = (wBits & 0x1Fu) | ((mBits & 0x7u) << 5u);
    uint packedRgb = packUnorm4x8(vec4(normC, 0.0)) & 0x00FFFFFFu;
    return uvec4(
        floatBitsToUint(lightPos.x),
        floatBitsToUint(lightPos.y),
        floatBitsToUint(lightPos.z),
        packedRgb | (meta << 24u)
    );
}

uvec4 loadPrevRestirReservoir(ivec2 coord, uint frameIdx) {
    if ((frameIdx & 1u) == 0u) {
        return imageLoad(imgRestirReservoirB, coord);
    } else {
        return imageLoad(imgRestirReservoirA, coord);
    }
}

void storeCurrRestirReservoir(ivec2 coord, uint frameIdx, uvec4 val) {
    if ((frameIdx & 1u) == 0u) {
        imageStore(imgRestirReservoirA, coord, val);
    } else {
        imageStore(imgRestirReservoirB, coord, val);
    }
}

float evalRestirTargetPdf(vec3 surfPos, vec3 surfN, vec3 lightPos, vec3 lightColor) {
    vec3 toL = lightPos - surfPos;
    float d2 = max(0.35, dot(toL, toL));
    if (d2 > 484.0) return 0.0; // 22m emissive reach
    vec3 L = toL * inversesqrt(d2);
    float ndl = max(0.0, dot(surfN, L));
    return Luminance(lightColor) * ndl / d2;
}
