#ifndef SKYUVAINFO_H
#define SKYUVAINFO_H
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

typedef void* SkYUVAInfo_handle;
SK_C_API int32_t SkYUVAInfo_PlaneDimensions(void* imageDimensions, int32_t arg1, int32_t arg2, int32_t arg3, void* planeDimensions);
SK_C_API int32_t SkYUVAInfo_NumPlanes(int32_t arg0);
SK_C_API int32_t SkYUVAInfo_NumChannelsInPlane(int32_t arg0, int32_t i);
SK_C_API bool SkYUVAInfo_HasAlpha(int32_t arg0);
SK_C_API int32_t SkYUVAInfo_planeConfig(void* self);
SK_C_API int32_t SkYUVAInfo_subsampling(void* self);
SK_C_API void* SkYUVAInfo_dimensions(void* self);
SK_C_API int32_t SkYUVAInfo_width(void* self);
SK_C_API int32_t SkYUVAInfo_height(void* self);
SK_C_API int32_t SkYUVAInfo_yuvColorSpace(void* self);
SK_C_API int32_t SkYUVAInfo_sitingX(void* self);
SK_C_API int32_t SkYUVAInfo_sitingY(void* self);
SK_C_API int32_t SkYUVAInfo_origin(void* self);
SK_C_API void* SkYUVAInfo_originMatrix(void* self);
SK_C_API void* SkYUVAInfo_inverseOriginMatrix(void* self);
SK_C_API bool SkYUVAInfo_hasAlpha(void* self);
SK_C_API int32_t SkYUVAInfo_planeDimensions(void* self, void* planeDimensions);
SK_C_API uint64_t SkYUVAInfo_computeTotalBytes(void* self, void* rowBytes, void* planeSizes);
SK_C_API int32_t SkYUVAInfo_numPlanes(void* self);
SK_C_API int32_t SkYUVAInfo_numChannelsInPlane(void* self, int32_t i);
SK_C_API void* SkYUVAInfo_makeSubsampling(void* self, int32_t arg0);
SK_C_API void* SkYUVAInfo_makeDimensions(void* self, void* arg0);
SK_C_API bool SkYUVAInfo_isValid(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKYUVAINFO_H