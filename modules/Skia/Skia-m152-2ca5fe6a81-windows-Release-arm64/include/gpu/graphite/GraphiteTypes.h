#ifndef GRAPHITETYPES_H
#define GRAPHITETYPES_H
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

typedef void* skgpu_graphite_InsertStatus_handle;
typedef void* skgpu_graphite_InsertRecordingInfo_handle;
typedef void* skgpu_graphite_InsertFinishInfo_handle;
#ifndef __cplusplus
typedef enum skgpu_graphite_SyncToCpu {
    kYes = -1,
    kNo = 0
} skgpu_graphite_SyncToCpu;
#endif

#ifndef __cplusplus
typedef enum skgpu_graphite_MarkFrameBoundary {
    kYes = -1,
    kNo = 0
} skgpu_graphite_MarkFrameBoundary;
#endif

typedef void* skgpu_graphite_SubmitInfo_handle;
#ifndef __cplusplus
typedef enum skgpu_graphite_Volatile {
    kNo = 0,
    kYes = -1
} skgpu_graphite_Volatile;
#endif

#ifndef __cplusplus
typedef enum skgpu_graphite_DepthStencilFlags {
    kNone = 0,
    kDepth = 1,
    kStencil = 2,
    kDepthStencil = 3
} skgpu_graphite_DepthStencilFlags;
#endif

#ifndef __cplusplus
typedef enum skgpu_graphite_SampleCount {
    k1 = 1,
    k2 = 2,
    k4 = 4,
    k8 = 8,
    k16 = 16
} skgpu_graphite_SampleCount;
#endif

SK_C_API int32_t skgpu_graphite_ToSampleCount(uint32_t sampleCount);
#ifndef __cplusplus
typedef enum skgpu_graphite_DrawTypeFlags {
    kNone = 0,
    kBitmapText_Mask = 1,
    kBitmapText_LCD = 2,
    kBitmapText_Color = 4,
    kSDFText = 8,
    kSDFText_LCD = 16,
    kDrawVertices = 32,
    kCircularArc = 64,
    kAnalyticRRect = 128,
    kPerEdgeAAQuad = 256,
    kNonAAFillRect = 512,
    kSimpleShape = 896,
    kNonSimpleShape = 1024,
    kDropShadows = 2048,
    kAnalyticClip = 4096,
    kLast = 4096
} skgpu_graphite_DrawTypeFlags;
#endif


#ifdef __cplusplus
}
#endif
#endif // GRAPHITETYPES_H