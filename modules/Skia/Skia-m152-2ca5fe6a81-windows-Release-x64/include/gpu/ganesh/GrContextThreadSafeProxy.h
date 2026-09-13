#ifndef GRCONTEXTTHREADSAFEPROXY_H
#define GRCONTEXTTHREADSAFEPROXY_H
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

typedef void* GrContextThreadSafeProxy_handle;
SK_C_API int32_t GrContextThreadSafeProxy_maxSurfaceSampleCountForColorType(void* self, int32_t colorType);
SK_C_API bool GrContextThreadSafeProxy_isValid(void* self);

#ifdef __cplusplus
}
#endif
#endif // GRCONTEXTTHREADSAFEPROXY_H