#ifndef GRDIRECTCONTEXT_H
#define GRDIRECTCONTEXT_H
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

typedef void* GrDirectContext_handle;
SK_C_API void* GrDirectContext_MakeMock(void* arg0, void* arg1);
SK_C_API void* GrDirectContext_MakeMock_2(void* arg0);
SK_C_API void GrDirectContext_resetContext(void* self, uint32_t state);
SK_C_API void GrDirectContext_resetGLTextureBindings(void* self);
SK_C_API void GrDirectContext_abandonContext(void* self);
SK_C_API bool GrDirectContext_abandoned(void* self);
SK_C_API bool GrDirectContext_isDeviceLost(void* self);
SK_C_API bool GrDirectContext_oomed(void* self);
SK_C_API void GrDirectContext_releaseResourcesAndAbandonContext(void* self);
SK_C_API void GrDirectContext_getResourceCacheLimits(void* self, void* maxResources, void* maxResourceBytes);
SK_C_API uint64_t GrDirectContext_getResourceCacheLimit(void* self);
SK_C_API void GrDirectContext_getResourceCacheUsage(void* self, void* resourceCount, void* resourceBytes);
SK_C_API uint64_t GrDirectContext_getResourceCachePurgeableBytes(void* self);
SK_C_API void GrDirectContext_setResourceCacheLimits(void* self, int32_t maxResources, uint64_t maxResourceBytes);
SK_C_API void GrDirectContext_setResourceCacheLimit(void* self, uint64_t maxResourceBytes);
SK_C_API void GrDirectContext_freeGpuResources(void* self);
SK_C_API void GrDirectContext_purgeUnlockedResources(void* self, uint64_t bytesToPurge, bool preferScratchResources);
SK_C_API void GrDirectContext_purgeUnlockedResources_2(void* self, int32_t opts);
SK_C_API int32_t GrDirectContext_supportedGpuStats(void* self);
SK_C_API bool GrDirectContext_wait(void* self, int32_t numSemaphores, void* waitSemaphores, bool deleteSemaphoresAfterWait);
SK_C_API void GrDirectContext_flushAndSubmit(void* self, int32_t sync);
SK_C_API int32_t GrDirectContext_flush(void* self, void* info);
SK_C_API void GrDirectContext_flush_2(void* self);
SK_C_API int32_t GrDirectContext_flush_3(void* self, void* surface, int32_t access, void* info);
SK_C_API int32_t GrDirectContext_flush_4(void* self, void* surface, void* info, void* newState);
SK_C_API void GrDirectContext_flushAndSubmit_2(void* self, void* surface, int32_t sync);
SK_C_API void GrDirectContext_flush_5(void* self, void* surface);
SK_C_API bool GrDirectContext_submit(void* self, void* arg0);
SK_C_API bool GrDirectContext_submit_2(void* self, int32_t sync);
SK_C_API void GrDirectContext_checkAsyncWorkCompletion(void* self);
SK_C_API void GrDirectContext_dumpMemoryStatistics(void* self, void* traceMemoryDump);
SK_C_API bool GrDirectContext_supportsDistanceFieldText(void* self);
SK_C_API bool GrDirectContext_canDetectNewVkPipelineCacheData(void* self);
SK_C_API bool GrDirectContext_hasNewVkPipelineCacheData(void* self);
SK_C_API void GrDirectContext_storeVkPipelineCacheData(void* self);
SK_C_API void GrDirectContext_storeVkPipelineCacheData_2(void* self, uint64_t maxSize);
SK_C_API bool GrDirectContext_precompileShader(void* self, void* key, void* data);
SK_C_API void* GrDirectContext_directContextID(void* self);

#ifdef __cplusplus
}
#endif
#endif // GRDIRECTCONTEXT_H