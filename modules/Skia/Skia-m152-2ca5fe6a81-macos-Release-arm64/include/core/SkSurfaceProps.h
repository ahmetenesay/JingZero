#ifndef SKSURFACEPROPS_H
#define SKSURFACEPROPS_H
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
typedef enum SkPixelGeometry {
    kUnknown_SkPixelGeometry = 0,
    kRGB_H_SkPixelGeometry = 1,
    kBGR_H_SkPixelGeometry = 2,
    kRGB_V_SkPixelGeometry = 3,
    kBGR_V_SkPixelGeometry = 4
} SkPixelGeometry;
#endif

SK_C_API bool sk_SkPixelGeometryIsRGB(int32_t geo);
SK_C_API bool sk_SkPixelGeometryIsBGR(int32_t geo);
SK_C_API bool sk_SkPixelGeometryIsH(int32_t geo);
SK_C_API bool sk_SkPixelGeometryIsV(int32_t geo);
typedef void* SkSurfaceProps_handle;
SK_C_API void* SkSurfaceProps_cloneWithPixelGeometry(void* self, int32_t newPixelGeometry);
SK_C_API uint32_t SkSurfaceProps_flags(void* self);
SK_C_API int32_t SkSurfaceProps_pixelGeometry(void* self);
SK_C_API float SkSurfaceProps_textContrast(void* self);
SK_C_API float SkSurfaceProps_textGamma(void* self);
SK_C_API bool SkSurfaceProps_isUseDeviceIndependentFonts(void* self);
SK_C_API bool SkSurfaceProps_isAlwaysDither(void* self);
SK_C_API bool SkSurfaceProps_preservesTransparentDraws(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKSURFACEPROPS_H