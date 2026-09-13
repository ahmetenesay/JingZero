#ifndef SKIMAGEFILTERS_H
#define SKIMAGEFILTERS_H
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

typedef void* SkImageFilters_handle;
SK_C_API void* SkImageFilters_Arithmetic(float k1, float k2, float k3, float k4, bool enforcePMColor, void* background, void* foreground, void* cropRect);
SK_C_API void* SkImageFilters_Blend(int32_t mode, void* background, void* foreground, void* cropRect);
SK_C_API void* SkImageFilters_Blur(float sigmaX, float sigmaY, int32_t tileMode, void* input, void* cropRect);
SK_C_API void* SkImageFilters_Blur_2(float sigmaX, float sigmaY, void* input, void* cropRect);
SK_C_API void* SkImageFilters_Compose(void* outer, void* inner);
SK_C_API void* SkImageFilters_Crop(void* rect, int32_t tileMode, void* input);
SK_C_API void* SkImageFilters_Crop_2(void* rect, void* input);
SK_C_API void* SkImageFilters_DisplacementMap(int32_t xChannelSelector, int32_t yChannelSelector, float scale, void* displacement, void* color, void* cropRect);
SK_C_API void* SkImageFilters_DropShadow(float dx, float dy, float sigmaX, float sigmaY, void* color, void* colorSpace, void* input, void* cropRect);
SK_C_API void* SkImageFilters_DropShadow_2(float dx, float dy, float sigmaX, float sigmaY, uint32_t color, void* input, void* cropRect);
SK_C_API void* SkImageFilters_DropShadowOnly(float dx, float dy, float sigmaX, float sigmaY, void* color, void* arg5, void* input, void* cropRect);
SK_C_API void* SkImageFilters_DropShadowOnly_2(float dx, float dy, float sigmaX, float sigmaY, uint32_t color, void* input, void* cropRect);
SK_C_API void* SkImageFilters_Empty();
SK_C_API void* SkImageFilters_MatrixConvolution(void* kernelSize, void* kernel, float gain, float bias, void* kernelOffset, int32_t tileMode, bool convolveAlpha, void* input, void* cropRect);
SK_C_API void* SkImageFilters_Merge(void* first, void* second, void* cropRect);
SK_C_API void* SkImageFilters_Offset(float dx, float dy, void* input, void* cropRect);
SK_C_API void* SkImageFilters_Picture(void* pic, void* targetRect);
SK_C_API void* SkImageFilters_Picture_2(void* pic);
SK_C_API void* SkImageFilters_Shader(void* shader, void* cropRect);
SK_C_API void* SkImageFilters_Shader_2(void* shader, int32_t dither, void* cropRect);
SK_C_API void* SkImageFilters_Tile(void* src, void* dst, void* input);
SK_C_API void* SkImageFilters_Dilate(float radiusX, float radiusY, void* input, void* cropRect);
SK_C_API void* SkImageFilters_Erode(float radiusX, float radiusY, void* input, void* cropRect);

#ifdef __cplusplus
}
#endif
#endif // SKIMAGEFILTERS_H