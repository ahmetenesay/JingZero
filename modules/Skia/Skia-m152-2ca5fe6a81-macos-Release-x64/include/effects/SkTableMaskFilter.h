#ifndef SKTABLEMASKFILTER_H
#define SKTABLEMASKFILTER_H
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

typedef void* SkTableMaskFilter_handle;
SK_C_API void SkTableMaskFilter_MakeGammaTable(void* table, float gamma);
SK_C_API void SkTableMaskFilter_MakeClipTable(void* table, uint8_t min, uint8_t max);
SK_C_API void* SkTableMaskFilter_Create(void* table);
SK_C_API void* SkTableMaskFilter_CreateGamma(float gamma);
SK_C_API void* SkTableMaskFilter_CreateClip(uint8_t min, uint8_t max);

#ifdef __cplusplus
}
#endif
#endif // SKTABLEMASKFILTER_H