#ifndef GRMTLBACKENDSEMAPHORE_H
#define GRMTLBACKENDSEMAPHORE_H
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

SK_C_API void* GrBackendSemaphores_MakeMtl(void* event, uint64_t value);
SK_C_API void* GrBackendSemaphores_GetMtlHandle(void* arg0);
SK_C_API uint64_t GrBackendSemaphores_GetMtlValue(void* arg0);

#ifdef __cplusplus
}
#endif
#endif // GRMTLBACKENDSEMAPHORE_H