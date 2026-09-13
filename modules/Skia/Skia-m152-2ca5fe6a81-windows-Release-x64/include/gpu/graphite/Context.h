#ifndef CONTEXT_H
#define CONTEXT_H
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

typedef void* skgpu_graphite_Context_handle;
SK_C_API int32_t skgpu_graphite_Context_backend(void* self);
SK_C_API void* skgpu_graphite_Context_insertRecording(void* self, void* arg0);
SK_C_API bool skgpu_graphite_Context_submit(void* self, void* submitInfo);
SK_C_API bool skgpu_graphite_Context_hasUnfinishedGpuWork(void* self);
SK_C_API bool skgpu_graphite_Context_hasPendingGPUWork(void* self);
SK_C_API void skgpu_graphite_Context_checkAsyncWorkCompletion(void* self);
SK_C_API void skgpu_graphite_Context_freeGpuResources(void* self);
SK_C_API uint64_t skgpu_graphite_Context_currentBudgetedBytes(void* self);
SK_C_API uint64_t skgpu_graphite_Context_currentPurgeableBytes(void* self);
SK_C_API uint64_t skgpu_graphite_Context_maxBudgetedBytes(void* self);
SK_C_API void skgpu_graphite_Context_setMaxBudgetedBytes(void* self, uint64_t bytes);
SK_C_API void skgpu_graphite_Context_dumpMemoryStatistics(void* self, void* traceMemoryDump);
SK_C_API bool skgpu_graphite_Context_isDeviceLost(void* self);
SK_C_API int32_t skgpu_graphite_Context_maxTextureSize(void* self);
SK_C_API bool skgpu_graphite_Context_supportsProtectedContent(void* self);
SK_C_API int32_t skgpu_graphite_Context_supportedGpuStats(void* self);
SK_C_API void skgpu_graphite_Context_syncPipelineData(void* self, uint64_t maxSize);
SK_C_API void skgpu_graphite_Context_startCapture(void* self);
SK_C_API void* skgpu_graphite_Context_contextID(void* self);

#ifdef __cplusplus
}
#endif
#endif // CONTEXT_H