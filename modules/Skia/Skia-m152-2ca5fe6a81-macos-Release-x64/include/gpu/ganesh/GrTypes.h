#ifndef GRTYPES_H
#define GRTYPES_H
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
typedef enum GrBackendApi {
    kOpenGL = 0,
    kVulkan = 1,
    kMetal = 2,
    kDirect3D = 3,
    kMock = 4,
    kUnsupported = 5,
    kOpenGL_GrBackend = 0
} GrBackendApi;
#endif

#ifndef __cplusplus
typedef enum GrSurfaceOrigin {
    kTopLeft_GrSurfaceOrigin = 0,
    kBottomLeft_GrSurfaceOrigin = 1
} GrSurfaceOrigin;
#endif

#ifndef __cplusplus
typedef enum GrGLBackendState {
    kRenderTarget_GrGLBackendState = 1,
    kTextureBinding_GrGLBackendState = 2,
    kView_GrGLBackendState = 4,
    kBlend_GrGLBackendState = 8,
    kMSAAEnable_GrGLBackendState = 16,
    kVertex_GrGLBackendState = 32,
    kStencil_GrGLBackendState = 64,
    kPixelStore_GrGLBackendState = 128,
    kProgram_GrGLBackendState = 256,
    kFixedFunction_GrGLBackendState = 512,
    kMisc_GrGLBackendState = 1024,
    kALL_GrGLBackendState = 65535
} GrGLBackendState;
#endif

typedef void* GrFlushInfo_handle;
#ifndef __cplusplus
typedef enum GrSemaphoresSubmitted {
    kNo = 0,
    kYes = -1
} GrSemaphoresSubmitted;
#endif

#ifndef __cplusplus
typedef enum GrPurgeResourceOptions {
    kAllResources = 0,
    kScratchResourcesOnly = 1
} GrPurgeResourceOptions;
#endif

#ifndef __cplusplus
typedef enum GrSyncCpu {
    kNo = 0,
    kYes = -1
} GrSyncCpu;
#endif

#ifndef __cplusplus
typedef enum GrMarkFrameBoundary {
    kNo = 0,
    kYes = -1
} GrMarkFrameBoundary;
#endif

typedef void* GrSubmitInfo_handle;

#ifdef __cplusplus
}
#endif
#endif // GRTYPES_H