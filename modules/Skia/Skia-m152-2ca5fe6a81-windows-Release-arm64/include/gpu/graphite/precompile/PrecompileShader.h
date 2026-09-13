#ifndef PRECOMPILESHADER_H
#define PRECOMPILESHADER_H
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

typedef void* skgpu_graphite_PrecompileShader_handle;
SK_C_API void* skgpu_graphite_PrecompileShader_makeWithLocalMatrix(void* self, bool isPerspective);
SK_C_API void* skgpu_graphite_PrecompileShader_makeWithWorkingColorSpace(void* self, void* inputCS, void* outputCS);
SK_C_API void* skgpu_graphite_PrecompileShaders_Empty();
SK_C_API void* skgpu_graphite_PrecompileShaders_Color();
SK_C_API void* skgpu_graphite_PrecompileShaders_Color_2(void* arg0);
#ifndef __cplusplus
typedef enum skgpu_graphite_PrecompileShaders_ImageShaderFlags {
    kNone = 0,
    kCubicSampling = 2,
    kIncludeAlphaOnly = 4,
    kAll = 6,
    kExcludeCubic = 4,
    kNoAlphaNoCubic = 0
} skgpu_graphite_PrecompileShaders_ImageShaderFlags;
#endif

#ifndef __cplusplus
typedef enum skgpu_graphite_PrecompileShaders_YUVImageShaderFlags {
    kNone = 0,
    kHardwareSamplingNoSwizzle = 2,
    kHardwareSampling = 4,
    kShaderBasedSampling = 8,
    kCubicSampling = 16,
    kExcludeCubic = 14,
    kNoCubicNoNonSwizzledHW = 10
} skgpu_graphite_PrecompileShaders_YUVImageShaderFlags;
#endif

SK_C_API void* skgpu_graphite_PrecompileShaders_MakeFractalNoise();
SK_C_API void* skgpu_graphite_PrecompileShaders_MakeTurbulence();
#ifndef __cplusplus
typedef enum skgpu_graphite_PrecompileShaders_GradientShaderFlags {
    kNone = 0,
    kSmall = 2,
    kMedium = 4,
    kLarge = 8,
    kAll = 14,
    kNoLarge = 6
} skgpu_graphite_PrecompileShaders_GradientShaderFlags;
#endif

SK_C_API void* skgpu_graphite_PrecompileShaders_LinearGradient(int32_t arg0, void* arg1);
SK_C_API void* skgpu_graphite_PrecompileShaders_RadialGradient(int32_t arg0, void* arg1);
SK_C_API void* skgpu_graphite_PrecompileShaders_TwoPointConicalGradient(int32_t arg0, void* arg1);
SK_C_API void* skgpu_graphite_PrecompileShaders_SweepGradient(int32_t arg0, void* arg1);
SK_C_API void* skgpu_graphite_PrecompileShaders_Picture();

#ifdef __cplusplus
}
#endif
#endif // PRECOMPILESHADER_H