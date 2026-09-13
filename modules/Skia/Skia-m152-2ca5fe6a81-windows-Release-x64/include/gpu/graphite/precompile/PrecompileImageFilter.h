#ifndef PRECOMPILEIMAGEFILTER_H
#define PRECOMPILEIMAGEFILTER_H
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

typedef void* skgpu_graphite_PrecompileImageFilter_handle;
SK_C_API void* skgpu_graphite_PrecompileImageFilters_Arithmetic(void* background, void* foreground);
SK_C_API void* skgpu_graphite_PrecompileImageFilters_Blend(int32_t bm, void* background, void* foreground);
SK_C_API void* skgpu_graphite_PrecompileImageFilters_Blur(void* input);
SK_C_API void* skgpu_graphite_PrecompileImageFilters_DisplacementMap(void* input);
SK_C_API void* skgpu_graphite_PrecompileImageFilters_Lighting(void* input);
SK_C_API void* skgpu_graphite_PrecompileImageFilters_MatrixConvolution(void* input);
SK_C_API void* skgpu_graphite_PrecompileImageFilters_Morphology(void* input);

#ifdef __cplusplus
}
#endif
#endif // PRECOMPILEIMAGEFILTER_H