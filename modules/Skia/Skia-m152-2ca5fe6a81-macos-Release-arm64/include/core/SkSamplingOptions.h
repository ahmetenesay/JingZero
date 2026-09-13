#ifndef SKSAMPLINGOPTIONS_H
#define SKSAMPLINGOPTIONS_H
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

#ifndef __cplusplus
typedef enum SkFilterMode {
    kNearest = 0,
    kLinear = 1,
    kLast = 1
} SkFilterMode;
#endif

#ifndef __cplusplus
typedef enum SkMipmapMode {
    kNone = 0,
    kNearest = 1,
    kLinear = 2,
    kLast = 2
} SkMipmapMode;
#endif

typedef void* SkCubicResampler_handle;
SK_C_API void* SkCubicResampler_Mitchell();
SK_C_API void* SkCubicResampler_CatmullRom();
typedef void* SkSamplingOptions_handle;
SK_C_API void* SkSamplingOptions_Aniso(int32_t maxAniso);
SK_C_API bool SkSamplingOptions_isAniso(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKSAMPLINGOPTIONS_H