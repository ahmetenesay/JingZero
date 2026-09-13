#ifndef TEXTUREINFO_H
#define TEXTUREINFO_H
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

typedef void* skgpu_graphite_TextureInfo_handle;
SK_C_API bool skgpu_graphite_TextureInfo_isValid(void* self);
SK_C_API int32_t skgpu_graphite_TextureInfo_backend(void* self);
SK_C_API int32_t skgpu_graphite_TextureInfo_isProtected(void* self);
SK_C_API int32_t skgpu_graphite_TextureInfo_sampleCount(void* self);
SK_C_API int32_t skgpu_graphite_TextureInfo_mipmapped(void* self);
SK_C_API bool skgpu_graphite_TextureInfo_canBeFulfilledBy(void* self, void* that);
SK_C_API void* skgpu_graphite_TextureInfo_toString(void* self);

#ifdef __cplusplus
}
#endif
#endif // TEXTUREINFO_H