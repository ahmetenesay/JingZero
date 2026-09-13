#ifndef BACKENDTEXTURE_H
#define BACKENDTEXTURE_H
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

typedef void* skgpu_graphite_BackendTexture_handle;
SK_C_API bool skgpu_graphite_BackendTexture_isValid(void* self);
SK_C_API int32_t skgpu_graphite_BackendTexture_backend(void* self);
SK_C_API void* skgpu_graphite_BackendTexture_dimensions(void* self);
SK_C_API void* skgpu_graphite_BackendTexture_info(void* self);

#ifdef __cplusplus
}
#endif
#endif // BACKENDTEXTURE_H