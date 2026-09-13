#ifndef PRECOMPILECONTEXT_H
#define PRECOMPILECONTEXT_H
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

typedef void* skgpu_graphite_PrecompileContext_handle;
SK_C_API void skgpu_graphite_PrecompileContext_reportPipelineStats(void* self, int32_t option);

#ifdef __cplusplus
}
#endif
#endif // PRECOMPILECONTEXT_H