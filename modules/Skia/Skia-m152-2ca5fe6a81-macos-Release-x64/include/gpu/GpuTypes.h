#ifndef GPUTYPES_H
#define GPUTYPES_H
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
typedef enum skgpu_BackendApi {
    kDawn = 0,
    kMetal = 1,
    kVulkan = 2,
    kMock = 3,
    kUnsupported = 4
} skgpu_BackendApi;
#endif

#ifndef __cplusplus
typedef enum skgpu_Budgeted {
    kNo = 0,
    kYes = -1
} skgpu_Budgeted;
#endif

#ifndef __cplusplus
typedef enum skgpu_CallbackResult {
    kFailed = 0,
    kSuccess = -1
} skgpu_CallbackResult;
#endif

#ifndef __cplusplus
typedef enum skgpu_Mipmapped {
    kNo = 0,
    kYes = -1
} skgpu_Mipmapped;
#endif

#ifndef __cplusplus
typedef enum skgpu_Protected {
    kNo = 0,
    kYes = -1
} skgpu_Protected;
#endif

#ifndef __cplusplus
typedef enum skgpu_Renderable {
    kNo = 0,
    kYes = -1
} skgpu_Renderable;
#endif

#ifndef __cplusplus
typedef enum skgpu_Origin {
    kTopLeft = 0,
    kBottomLeft = 1
} skgpu_Origin;
#endif

#ifndef __cplusplus
typedef enum skgpu_GpuStatsFlags {
    kNone = 0,
    kElapsedTime = 1,
    kOcclusionPassSamples = 2
} skgpu_GpuStatsFlags;
#endif

typedef void* skgpu_GpuStats_handle;

#ifdef __cplusplus
}
#endif
#endif // GPUTYPES_H