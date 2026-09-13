#ifndef SKUNPREMULTIPLY_H
#define SKUNPREMULTIPLY_H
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

typedef void* SkUnPreMultiply_handle;
SK_C_API void* SkUnPreMultiply_GetScaleTable();
SK_C_API uint32_t SkUnPreMultiply_GetScale(uint32_t alpha);
SK_C_API uint32_t SkUnPreMultiply_ApplyScale(uint32_t scale, uint32_t component);
SK_C_API uint32_t SkUnPreMultiply_PMColorToColor(uint32_t c);

#ifdef __cplusplus
}
#endif
#endif // SKUNPREMULTIPLY_H