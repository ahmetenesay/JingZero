#ifndef GRRECORDINGCONTEXT_H
#define GRRECORDINGCONTEXT_H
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

typedef void* GrRecordingContext_handle;
SK_C_API bool GrRecordingContext_abandoned(void* self);
SK_C_API bool GrRecordingContext_colorTypeSupportedAsSurface(void* self, int32_t colorType);
SK_C_API int32_t GrRecordingContext_maxTextureSize(void* self);
SK_C_API int32_t GrRecordingContext_maxRenderTargetSize(void* self);
SK_C_API bool GrRecordingContext_colorTypeSupportedAsImage(void* self, int32_t arg0);
SK_C_API bool GrRecordingContext_supportsProtectedContent(void* self);
SK_C_API int32_t GrRecordingContext_maxSurfaceSampleCountForColorType(void* self, int32_t colorType);
SK_C_API void* GrRecordingContext_asRecorder(void* self);
SK_C_API void* sk_GrAsDirectContext(void* base);

#ifdef __cplusplus
}
#endif
#endif // GRRECORDINGCONTEXT_H