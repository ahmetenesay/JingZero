#ifndef GRYUVABACKENDTEXTURES_H
#define GRYUVABACKENDTEXTURES_H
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

typedef void* GrYUVABackendTextureInfo_handle;
SK_C_API void* GrYUVABackendTextureInfo_yuvaInfo(void* self);
SK_C_API int32_t GrYUVABackendTextureInfo_yuvColorSpace(void* self);
SK_C_API int32_t GrYUVABackendTextureInfo_mipmapped(void* self);
SK_C_API int32_t GrYUVABackendTextureInfo_textureOrigin(void* self);
SK_C_API int32_t GrYUVABackendTextureInfo_numPlanes(void* self);
SK_C_API void* GrYUVABackendTextureInfo_planeFormat(void* self, int32_t i);
SK_C_API bool GrYUVABackendTextureInfo_isValid(void* self);
typedef void* GrYUVABackendTextures_handle;
SK_C_API void* GrYUVABackendTextures_texture(void* self, int32_t i);
SK_C_API void* GrYUVABackendTextures_yuvaInfo(void* self);
SK_C_API int32_t GrYUVABackendTextures_numPlanes(void* self);
SK_C_API int32_t GrYUVABackendTextures_textureOrigin(void* self);
SK_C_API bool GrYUVABackendTextures_isValid(void* self);

#ifdef __cplusplus
}
#endif
#endif // GRYUVABACKENDTEXTURES_H