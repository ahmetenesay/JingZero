#version 450

layout(location = 0) in vec4 fragColor;
layout(location = 1) in vec2 fragUV;

layout(set = 0, binding = 0) uniform sampler2D uTexture;

layout(push_constant) uniform PushConstants {
    mat4 mvp;
    vec4 colorModulator;
    int hasTexture;
    int shaderMode; // 0 = Standard, 1 = Sun Celestial + Rays, 2 = Moon Celestial + Halo
    float timeSec;
    float alphaCutout;
} push;

layout(location = 0) out vec4 outColor;

void main() {
    vec4 texColor = vec4(1.0);
    if (push.hasTexture != 0) {
        texColor = texture(uTexture, fragUV);
    }

    if (push.shaderMode == 1) {
        // Pure Procedural Sun: zero dependency on static texture, emit optical solar core, dynamic corona rays & halo
        vec2 p = fragUV - vec2(0.5);
        float dist = length(p);
        float angle = atan(p.y, p.x);

        float coreDisc = 1.0 - smoothstep(0.06, 0.12, dist);

        float rayA = pow(max(0.0, cos(angle * 4.0 + push.timeSec * 0.25)), 6.0);
        float rayB = pow(max(0.0, cos(angle * 8.0 - push.timeSec * 0.15 + 1.1)), 10.0);
        float angularRays = 0.55 + 0.45 * (rayA * 0.65 + rayB * 0.35);

        float edgeFade = smoothstep(0.48, 0.18, dist);
        float corona = exp(-dist * 8.5) * 1.35 * angularRays * edgeFade;
        float innerHalo = exp(-dist * 18.0) * 1.10 * edgeFade;

        vec3 sunGlow = vec3(1.0, 0.88, 0.58) * corona + vec3(1.0, 0.96, 0.85) * innerHalo;
        vec3 sunCore = vec3(1.0, 0.98, 0.92) * coreDisc * 2.5;
        vec3 rgb = (sunCore + sunGlow) * fragColor.rgb * fragColor.a;
        float a = clamp((coreDisc + (corona + innerHalo) * 0.95) * fragColor.a * edgeFade, 0.0, 1.0);
        if (a < 0.002) {
            discard;
        }
        outColor = vec4(rgb, a);
        return;
    }

    if (push.shaderMode == 2) {
        // Moon: Single Full Moon texture with procedural spherical phase shading & smooth shadow terminator
        // Decode moon phase (0-7) from Minecraft's UV atlas grid mapping
        int col = int(clamp(floor(fragUV.x * 4.0), 0.0, 3.0));
        int row = int(clamp(floor(fragUV.y * 2.0), 0.0, 1.0));
        int phase = col + row * 4;

        // Map local quad UV to [0, 1] across the single full moon texture
        vec2 localUV = fract(fragUV * vec2(4.0, 2.0));
        vec4 moonTex = texture(uTexture, localUV);

        // Disc coordinates centered at (0, 0), radius ~0.48
        vec2 p = localUV - vec2(0.5);
        float dist = length(p);
        float normRadius = 0.475;
        vec2 normXY = p / normRadius;
        float r2 = dot(normXY, normXY);

        // Anti-aliased outer circular disc rim
        float discMask = 1.0 - smoothstep(0.97, 1.0, r2);

        // 3D Sphere normal on the moon hemisphere facing camera
        float nz = sqrt(max(0.0, 1.0 - r2));
        vec3 moonNormal = vec3(normXY, nz);

        // Celestial light direction vector based on lunar phase (0: Full, 2: Last Quarter, 4: New, 6: First Quarter)
        // Phase angle rotates from 0 to 2*PI across the 8 phases
        float phaseAngle = (float(phase) / 8.0) * 6.28318530718;
        vec3 lightDir = vec3(-sin(phaseAngle), 0.0, cos(phaseAngle));

        // Diffuse illumination & soft terminator penumbra transition
        float diffuse = dot(moonNormal, lightDir);
        float terminator = smoothstep(-0.08, 0.08, diffuse);

        // Phase overrides: Full moon is completely lit, New moon is dark
        if (phase == 0) {
            terminator = 1.0;
        } else if (phase == 4) {
            terminator = 0.0;
        }

        // Ashen glow / Earthshine on the unlit lunar hemisphere
        vec3 earthshine = moonTex.rgb * vec3(0.035, 0.045, 0.065);
        vec3 litMoon = moonTex.rgb * 1.35;
        vec3 moonColor = mix(earthshine, litMoon, terminator);

        // Dynamic lunar aureole & silver rays around lit perimeter
        float angle = atan(p.y, p.x);
        float rayPattern = 0.75 + 0.25 * pow(max(0.0, cos(angle * 4.0 - push.timeSec * 0.10)), 8.0);
        float aureoleFade = exp(-max(0.0, dist - 0.40) * 14.0) * rayPattern * terminator;
        vec3 silverAureole = vec3(0.70, 0.82, 1.0) * aureoleFade * 0.65;

        // Quad edge fade to eliminate square boundary box
        float quadFade = smoothstep(0.495, 0.44, dist);

        // Transparency: lit side has full opacity, shadow side has subtle translucent earthshine
        float moonAlpha = mix(0.05, 1.0, terminator) * discMask;
        float totalAlpha = clamp((moonAlpha + aureoleFade * 0.5) * quadFade * fragColor.a, 0.0, 1.0);

        if (totalAlpha < 0.002) {
            discard;
        }

        vec3 finalRgb = (moonColor * discMask + silverAureole) * quadFade * fragColor.rgb * fragColor.a;
        outColor = vec4(finalRgb, totalAlpha);
        return;
    }

    if (push.shaderMode == 3) {
        // HDR Ray-Traced & Denoised Radiance -> Exposure + ACES Filmic Tone Mapping + Linear-to-sRGB
        vec3 hdr = max(texColor.rgb, vec3(0.0)) * 0.72;
        vec3 aces = (hdr * (2.51 * hdr + 0.03)) / (hdr * (2.43 * hdr + 0.59) + 0.14);
        vec3 srgb = pow(clamp(aces, 0.0, 1.0), vec3(1.0 / 2.2));
        outColor = vec4(srgb, 1.0);
        return;
    }

    vec4 finalColor = fragColor * texColor;
    if (finalColor.a < push.alphaCutout) {
        discard;
    }
    outColor = finalColor;
}
