#ifndef SKCAPABILITIES_H
#define SKCAPABILITIES_H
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

typedef void* SkCapabilities_handle;
SK_C_API void* SkCapabilities_RasterBackend();
SK_C_API int32_t SkCapabilities_skslVersion(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKCAPABILITIES_H