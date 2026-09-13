#ifndef PRECOMPILECOLORFILTER_H
#define PRECOMPILECOLORFILTER_H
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

typedef void* skgpu_graphite_PrecompileColorFilter_handle;
SK_C_API void* skgpu_graphite_PrecompileColorFilter_makeComposed(void* self, void* inner);
SK_C_API void* skgpu_graphite_PrecompileColorFilters_Blend();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_Matrix(bool clamp);
SK_C_API void* skgpu_graphite_PrecompileColorFilters_HSLAMatrix();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_LinearToSRGBGamma();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_SRGBToLinearGamma();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_Table();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_Lighting();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_HighContrast();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_Luma();
SK_C_API void* skgpu_graphite_PrecompileColorFilters_Overdraw();

#ifdef __cplusplus
}
#endif
#endif // PRECOMPILECOLORFILTER_H