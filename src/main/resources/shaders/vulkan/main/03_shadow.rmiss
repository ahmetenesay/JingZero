#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

#include "common.glsl"

layout(location = 1) rayPayloadInEXT ShadowPayload shadowPrd;

void main() {
    // Ray reached the sun/sky without solid opaque occlusion;
    // preserve any partial transmittance accumulated through translucent glass panes in 06_translucent_alpha.rahit
    if (shadowPrd.visibility <= 0.0) {
        shadowPrd.visibility = 1.0;
    }
}
