#ifndef SKTRACEMEMORYDUMP_H
#define SKTRACEMEMORYDUMP_H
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

typedef void* SkTraceMemoryDump_handle;
SK_C_API void SkTraceMemoryDump_dumpNumericValue(void* self, void* dumpName, void* valueName, void* units, uint64_t value);
SK_C_API void SkTraceMemoryDump_dumpStringValue(void* self, void* arg0, void* arg1, void* arg2);
SK_C_API void SkTraceMemoryDump_setMemoryBacking(void* self, void* dumpName, void* backingType, void* backingObjectId);
SK_C_API int32_t SkTraceMemoryDump_getRequestedDetails(void* self);
SK_C_API bool SkTraceMemoryDump_shouldDumpWrappedObjects(void* self);
SK_C_API void SkTraceMemoryDump_dumpWrappedState(void* self, void* arg0, bool arg1);
SK_C_API bool SkTraceMemoryDump_shouldDumpUnbudgetedObjects(void* self);
SK_C_API void SkTraceMemoryDump_dumpBudgetedState(void* self, void* arg0, bool arg1);
SK_C_API bool SkTraceMemoryDump_shouldDumpSizelessObjects(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKTRACEMEMORYDUMP_H