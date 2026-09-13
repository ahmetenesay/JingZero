#ifndef SKGRAPHICS_H
#define SKGRAPHICS_H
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

typedef void* SkGraphics_handle;
SK_C_API void SkGraphics_Init();
SK_C_API uint64_t SkGraphics_GetFontCacheLimit();
SK_C_API uint64_t SkGraphics_SetFontCacheLimit(uint64_t bytes);
SK_C_API uint64_t SkGraphics_GetFontCacheUsed();
SK_C_API int32_t SkGraphics_GetFontCacheCountUsed();
SK_C_API int32_t SkGraphics_GetFontCacheCountLimit();
SK_C_API int32_t SkGraphics_SetFontCacheCountLimit(int32_t count);
SK_C_API int32_t SkGraphics_GetTypefaceCacheCountLimit();
SK_C_API int32_t SkGraphics_SetTypefaceCacheCountLimit(int32_t count);
SK_C_API void SkGraphics_PurgeFontCache();
SK_C_API void SkGraphics_PurgePinnedFontCache();
SK_C_API uint64_t SkGraphics_GetResourceCacheTotalBytesUsed();
SK_C_API uint64_t SkGraphics_GetResourceCacheTotalByteLimit();
SK_C_API uint64_t SkGraphics_SetResourceCacheTotalByteLimit(uint64_t newLimit);
SK_C_API void SkGraphics_PurgeResourceCache();
SK_C_API uint64_t SkGraphics_GetResourceCacheSingleAllocationByteLimit();
SK_C_API uint64_t SkGraphics_SetResourceCacheSingleAllocationByteLimit(uint64_t newLimit);
SK_C_API void SkGraphics_DumpMemoryStatistics(void* dump);
SK_C_API void SkGraphics_PurgeAllCaches();

#ifdef __cplusplus
}
#endif
#endif // SKGRAPHICS_H