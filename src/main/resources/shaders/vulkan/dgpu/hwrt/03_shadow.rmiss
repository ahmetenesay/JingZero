#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

#include "modules/hwrt_core_types.glsl"

layout(location = 1) rayPayloadInEXT ShadowPayload shadowPrd;

void main() {
    // Ray reached the sun/sky without solid opaque occlusion;
    // preserve any partial transmittance accumulated through translucent glass panes in 06_translucent_alpha.rahit
    if (shadowPrd.visibility <= float16_t(0.0)) {
        shadowPrd.visibility = float16_t(1.0);
    }
}
