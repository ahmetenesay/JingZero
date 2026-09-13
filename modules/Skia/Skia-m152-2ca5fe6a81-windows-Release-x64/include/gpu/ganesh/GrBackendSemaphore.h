#ifndef GRBACKENDSEMAPHORE_H
#define GRBACKENDSEMAPHORE_H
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

typedef void* GrBackendSemaphore_handle;
SK_C_API int32_t GrBackendSemaphore_backend(void* self);
SK_C_API bool GrBackendSemaphore_isInitialized(void* self);

#ifdef __cplusplus
}
#endif
#endif // GRBACKENDSEMAPHORE_H