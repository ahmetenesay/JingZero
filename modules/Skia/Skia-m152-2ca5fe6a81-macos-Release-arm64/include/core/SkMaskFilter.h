#ifndef SKMASKFILTER_H
#define SKMASKFILTER_H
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

typedef void* SkMaskFilter_handle;
SK_C_API void* SkMaskFilter_MakeBlur(int32_t style, float sigma, bool respectCTM);
SK_C_API void* SkMaskFilter_Deserialize(void* data, uint64_t size, void* procs);

#ifdef __cplusplus
}
#endif
#endif // SKMASKFILTER_H