#ifndef SURFACE_H
#define SURFACE_H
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

SK_C_API void* SkSurfaces_AsImage(void* arg0);
SK_C_API void* SkSurfaces_AsImageCopy(void* arg0, void* subset, int32_t arg2);

#ifdef __cplusplus
}
#endif
#endif // SURFACE_H