#ifndef GRD3DBACKENDSURFACE_H
#define GRD3DBACKENDSURFACE_H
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

SK_C_API void GrBackendTextures_SetD3DResourceState(void* arg0, int32_t arg1);
SK_C_API void GrBackendRenderTargets_SetD3DResourceState(void* arg0, int32_t arg1);

#ifdef __cplusplus
}
#endif
#endif // GRD3DBACKENDSURFACE_H