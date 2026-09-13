#ifndef RECORDER_H
#define RECORDER_H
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

typedef void* skgpu_graphite_RecorderOptions_handle;
typedef void* skgpu_graphite_Recorder_handle;
SK_C_API int32_t skgpu_graphite_Recorder_backend(void* self);
SK_C_API int32_t skgpu_graphite_Recorder_type(void* self);
SK_C_API void* skgpu_graphite_Recorder_cpuRecorder(void* self);
SK_C_API void* skgpu_graphite_Recorder_clientImageProvider(void* self);
SK_C_API void* skgpu_graphite_Recorder_clientImageProvider_2(void* self);
SK_C_API int32_t skgpu_graphite_Recorder_maxTextureSize(void* self);
SK_C_API void skgpu_graphite_Recorder_addFinishInfo(void* self, void* arg0);
SK_C_API void skgpu_graphite_Recorder_freeGpuResources(void* self);
SK_C_API uint64_t skgpu_graphite_Recorder_currentBudgetedBytes(void* self);
SK_C_API uint64_t skgpu_graphite_Recorder_currentPurgeableBytes(void* self);
SK_C_API uint64_t skgpu_graphite_Recorder_maxBudgetedBytes(void* self);
SK_C_API void skgpu_graphite_Recorder_setMaxBudgetedBytes(void* self, uint64_t bytes);
SK_C_API void skgpu_graphite_Recorder_dumpMemoryStatistics(void* self, void* traceMemoryDump);

#ifdef __cplusplus
}
#endif
#endif // RECORDER_H