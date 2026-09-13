#ifndef SKSURFACEGANESH_H
#define SKSURFACEGANESH_H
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

SK_C_API void* SkSurfaces_RenderTarget(void* context, int32_t budgeted, void* imageInfo, int32_t sampleCount, int32_t surfaceOrigin, void* surfaceProps, bool shouldCreateWithMips, bool isProtected);
SK_C_API void* SkSurfaces_RenderTarget_2(void* context, int32_t budgeted, void* imageInfo, int32_t sampleCount, void* surfaceProps);
SK_C_API void* SkSurfaces_RenderTarget_3(void* context, int32_t budgeted, void* imageInfo);
SK_C_API void SkSurfaces_ResolveMSAA(void* surface);
SK_C_API int32_t skgpu_ganesh_Flush(void* arg0);
SK_C_API int32_t skgpu_ganesh_Flush_2(void* arg0);
SK_C_API void skgpu_ganesh_FlushAndSubmit(void* arg0);
SK_C_API void skgpu_ganesh_FlushAndSubmit_2(void* arg0);

#ifdef __cplusplus
}
#endif
#endif // SKSURFACEGANESH_H