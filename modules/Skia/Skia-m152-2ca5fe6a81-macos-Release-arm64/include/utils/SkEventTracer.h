#ifndef SKEVENTTRACER_H
#define SKEVENTTRACER_H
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

typedef void* SkEventTracer_handle;
SK_C_API bool SkEventTracer_SetInstance(void* arg0);
SK_C_API void* SkEventTracer_GetInstance();
SK_C_API void* SkEventTracer_getCategoryGroupEnabled(void* self, void* name);
SK_C_API void* SkEventTracer_getCategoryGroupName(void* self, void* categoryEnabledFlag);
SK_C_API uint64_t SkEventTracer_addTraceEvent(void* self, char phase, void* categoryEnabledFlag, void* name, uint64_t id, int32_t numArgs, void* argNames, void* argTypes, void* argValues, uint8_t flags);
SK_C_API void SkEventTracer_updateTraceEventDuration(void* self, void* categoryEnabledFlag, void* name, uint64_t handle);
SK_C_API void SkEventTracer_newTracingSection(void* self, void* arg0);

#ifdef __cplusplus
}
#endif
#endif // SKEVENTTRACER_H