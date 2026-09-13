#ifndef SKEXECUTOR_H
#define SKEXECUTOR_H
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

typedef void* SkExecutor_handle;
SK_C_API void* SkExecutor_GetDefault();
SK_C_API void SkExecutor_SetDefault(void* arg0);
SK_C_API int32_t SkExecutor_discardAllPendingWork(void* self);
SK_C_API void SkExecutor_borrow(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKEXECUTOR_H