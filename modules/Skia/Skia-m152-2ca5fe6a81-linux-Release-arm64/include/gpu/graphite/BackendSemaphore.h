#ifndef BACKENDSEMAPHORE_H
#define BACKENDSEMAPHORE_H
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

typedef void* skgpu_graphite_BackendSemaphore_handle;
SK_C_API bool skgpu_graphite_BackendSemaphore_isValid(void* self);
SK_C_API int32_t skgpu_graphite_BackendSemaphore_backend(void* self);

#ifdef __cplusplus
}
#endif
#endif // BACKENDSEMAPHORE_H