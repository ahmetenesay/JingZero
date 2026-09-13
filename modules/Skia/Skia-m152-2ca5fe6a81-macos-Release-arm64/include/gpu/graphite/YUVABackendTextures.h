#ifndef YUVABACKENDTEXTURES_H
#define YUVABACKENDTEXTURES_H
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

typedef void* skgpu_graphite_YUVABackendTextureInfo_handle;
SK_C_API void* skgpu_graphite_YUVABackendTextureInfo_planeTextureInfo(void* self, int32_t i);
SK_C_API void* skgpu_graphite_YUVABackendTextureInfo_yuvaInfo(void* self);
SK_C_API int32_t skgpu_graphite_YUVABackendTextureInfo_yuvColorSpace(void* self);
SK_C_API int32_t skgpu_graphite_YUVABackendTextureInfo_mipmapped(void* self);
SK_C_API int32_t skgpu_graphite_YUVABackendTextureInfo_numPlanes(void* self);
SK_C_API bool skgpu_graphite_YUVABackendTextureInfo_isValid(void* self);
typedef void* skgpu_graphite_YUVABackendTextures_handle;
SK_C_API void* skgpu_graphite_YUVABackendTextures_planeTexture(void* self, int32_t i);
SK_C_API void* skgpu_graphite_YUVABackendTextures_yuvaInfo(void* self);
SK_C_API int32_t skgpu_graphite_YUVABackendTextures_yuvColorSpace(void* self);
SK_C_API int32_t skgpu_graphite_YUVABackendTextures_numPlanes(void* self);
SK_C_API bool skgpu_graphite_YUVABackendTextures_isValid(void* self);

#ifdef __cplusplus
}
#endif
#endif // YUVABACKENDTEXTURES_H