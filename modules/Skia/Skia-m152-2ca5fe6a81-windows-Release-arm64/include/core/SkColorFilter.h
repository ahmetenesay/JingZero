#ifndef SKCOLORFILTER_H
#define SKCOLORFILTER_H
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

typedef void* SkColorFilter_handle;
SK_C_API bool SkColorFilter_asAColorMode(void* self, void* color, void* mode);
SK_C_API bool SkColorFilter_asAColorMatrix(void* self, void* matrix);
SK_C_API bool SkColorFilter_isAlphaUnchanged(void* self);
SK_C_API void* SkColorFilter_filterColor4f(void* self, void* srcColor, void* srcCS, void* dstCS);
SK_C_API void* SkColorFilter_makeComposed(void* self, void* inner);
SK_C_API void* SkColorFilter_Deserialize(void* data, uint64_t size, void* procs);
typedef void* SkColorFilters_handle;
SK_C_API void* SkColorFilters_Blend(uint32_t c, int32_t mode);
SK_C_API void* SkColorFilters_Matrix(void* rowMajor, int32_t clamp);
SK_C_API void* SkColorFilters_HSLAMatrix(void* rowMajor);
SK_C_API void* SkColorFilters_LinearToSRGBGamma();
SK_C_API void* SkColorFilters_SRGBToLinearGamma();
SK_C_API void* SkColorFilters_Lerp(float t, void* dst, void* src);
SK_C_API void* SkColorFilters_Table(void* table);
SK_C_API void* SkColorFilters_TableARGB(void* tableA, void* tableR, void* tableG, void* tableB);
SK_C_API void* SkColorFilters_Lighting(uint32_t mul, uint32_t add);

#ifdef __cplusplus
}
#endif
#endif // SKCOLORFILTER_H