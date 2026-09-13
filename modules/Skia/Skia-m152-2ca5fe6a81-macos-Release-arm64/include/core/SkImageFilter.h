#ifndef SKIMAGEFILTER_H
#define SKIMAGEFILTER_H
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

typedef void* SkImageFilter_handle;
SK_C_API bool SkImageFilter_isColorFilterNode(void* self, void* filterPtr);
SK_C_API bool SkImageFilter_asColorFilter(void* self, void* filterPtr);
SK_C_API bool SkImageFilter_asAColorFilter(void* self, void* filterPtr);
SK_C_API int32_t SkImageFilter_countInputs(void* self);
SK_C_API void* SkImageFilter_getInput(void* self, int32_t i);
SK_C_API void* SkImageFilter_computeFastBounds(void* self, void* bounds);
SK_C_API bool SkImageFilter_canComputeFastBounds(void* self);
SK_C_API void* SkImageFilter_Deserialize(void* data, uint64_t size, void* procs);

#ifdef __cplusplus
}
#endif
#endif // SKIMAGEFILTER_H