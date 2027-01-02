// ==============================================================================
// JingZero Bare-Metal Vulkan 1.4 HWRT Modular Include Hub
// ==============================================================================
// Every subsystem lives in its own single-purpose module under dgpu/hwrt/modules/
// for minimal symbol footprint, VGPR register live-range discipline, and fast
// glslangValidator/glslc compilation + spirv-link stage merging.
// Lightweight stages (03_shadow.rmiss, 06_translucent_alpha.rahit,
// 07_shadow_alpha.rahit) include ONLY modules/hwrt_core_types.glsl directly!
// ==============================================================================

#ifndef JING_COMMON_HWRT_GLSL
#define JING_COMMON_HWRT_GLSL

#include "modules/hwrt_core_types.glsl"
#include "modules/hwrt_pbr_optics.glsl"
#include "modules/hwrt_foliage_bsdf.glsl"
#include "modules/hwrt_shadows_cache.glsl"
#include "modules/hwrt_sky_astronomy.glsl"
#include "modules/hwrt_direct_ibl.glsl"
#include "modules/hwrt_aerial_atmo.glsl"
#include "modules/hwrt_end_celestials.glsl"
#include "modules/hwrt_fluid_water.glsl"
#include "modules/hwrt_clouds_wmo.glsl"
#include "modules/hwrt_enchant_glint.glsl"
#include "modules/hwrt_nether_portal.glsl"

#endif // JING_COMMON_HWRT_GLSL
