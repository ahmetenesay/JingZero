#ifndef SKCOLORMATRIXFILTER_H
#define SKCOLORMATRIXFILTER_H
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

typedef void* SkColorMatrixFilter_handle;
SK_C_API void* SkColorMatrixFilter_MakeLightingFilter(uint32_t mul, uint32_t add);

#ifdef __cplusplus
}
#endif
#endif // SKCOLORMATRIXFILTER_H