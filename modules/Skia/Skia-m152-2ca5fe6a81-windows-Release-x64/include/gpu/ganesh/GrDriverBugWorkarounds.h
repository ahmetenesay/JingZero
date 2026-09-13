#ifndef GRDRIVERBUGWORKAROUNDS_H
#define GRDRIVERBUGWORKAROUNDS_H
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#ifdef _WIN32
  #define SK_C_API __declspec(dllexport)
#else
  #define SK_C_API __attribute__((visibility("default")))
#endif
#ifdef __cplusplus
extern "C" {
#endif

#ifndef __cplusplus
typedef enum GrDriverBugWorkaroundType {
    ADD_AND_TRUE_TO_LOOP_CONDITION = 0,
    DISABLE_BLEND_EQUATION_ADVANCED = 1,
    DISABLE_DISCARD_FRAMEBUFFER = 2,
    DISABLE_DUAL_SOURCE_BLENDING_SUPPORT = 3,
    DISABLE_TEXTURE_STORAGE = 4,
    DISALLOW_LARGE_INSTANCED_DRAW = 5,
    EMULATE_ABS_INT_FUNCTION = 6,
    ENSURE_PREVIOUS_FRAMEBUFFER_NOT_DELETED = 7,
    FLUSH_ON_FRAMEBUFFER_CHANGE = 8,
    FLUSH_QUERIES_BEFORE_DELETING_OR_UNBINDING_FBO = 9,
    FORCE_UPDATE_SCISSOR_STATE_WHEN_BINDING_FBO0 = 10,
    GL_CLEAR_BROKEN = 11,
    MAX_FRAGMENT_UNIFORM_VECTORS_32 = 12,
    MAX_MSAA_SAMPLE_COUNT_4 = 13,
    PACK_PARAMETERS_WORKAROUND_WITH_PACK_BUFFER = 14,
    REMOVE_POW_WITH_CONSTANT_EXPONENT = 15,
    REWRITE_DO_WHILE_LOOPS = 16,
    UNBIND_ATTACHMENTS_ON_BOUND_RENDER_FBO_DELETE = 17,
    UNFOLD_SHORT_CIRCUIT_AS_TERNARY_OPERATION = 18,
    NUMBER_OF_GPU_DRIVER_BUG_WORKAROUND_TYPES = 19
} GrDriverBugWorkaroundType;
#endif

typedef void* GrDriverBugWorkarounds_handle;
SK_C_API void GrDriverBugWorkarounds_applyOverrides(void* self, void* workarounds);

#ifdef __cplusplus
}
#endif
#endif // GRDRIVERBUGWORKAROUNDS_H