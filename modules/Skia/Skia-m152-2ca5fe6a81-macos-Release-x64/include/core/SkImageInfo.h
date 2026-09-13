#ifndef SKIMAGEINFO_H
#define SKIMAGEINFO_H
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

SK_C_API int32_t sk_SkColorTypeBytesPerPixel(int32_t ct);
SK_C_API bool sk_SkColorTypeIsAlwaysOpaque(int32_t ct);
SK_C_API bool sk_SkColorTypeValidateAlphaType(int32_t colorType, int32_t alphaType, void* canonical);
#ifndef __cplusplus
typedef enum SkYUVColorSpace {
    kJPEG_Full_SkYUVColorSpace = 0,
    kRec601_Limited_SkYUVColorSpace = 1,
    kRec709_Full_SkYUVColorSpace = 2,
    kRec709_Limited_SkYUVColorSpace = 3,
    kBT2020_8bit_Full_SkYUVColorSpace = 4,
    kBT2020_8bit_Limited_SkYUVColorSpace = 5,
    kBT2020_10bit_Full_SkYUVColorSpace = 6,
    kBT2020_10bit_Limited_SkYUVColorSpace = 7,
    kBT2020_12bit_Full_SkYUVColorSpace = 8,
    kBT2020_12bit_Limited_SkYUVColorSpace = 9,
    kBT2020_16bit_Full_SkYUVColorSpace = 10,
    kBT2020_16bit_Limited_SkYUVColorSpace = 11,
    kFCC_Full_SkYUVColorSpace = 12,
    kFCC_Limited_SkYUVColorSpace = 13,
    kSMPTE240_Full_SkYUVColorSpace = 14,
    kSMPTE240_Limited_SkYUVColorSpace = 15,
    kYDZDX_Full_SkYUVColorSpace = 16,
    kYDZDX_Limited_SkYUVColorSpace = 17,
    kGBR_Full_SkYUVColorSpace = 18,
    kGBR_Limited_SkYUVColorSpace = 19,
    kYCgCo_8bit_Full_SkYUVColorSpace = 20,
    kYCgCo_8bit_Limited_SkYUVColorSpace = 21,
    kYCgCo_10bit_Full_SkYUVColorSpace = 22,
    kYCgCo_10bit_Limited_SkYUVColorSpace = 23,
    kYCgCo_12bit_Full_SkYUVColorSpace = 24,
    kYCgCo_12bit_Limited_SkYUVColorSpace = 25,
    kYCgCo_16bit_Full_SkYUVColorSpace = 26,
    kYCgCo_16bit_Limited_SkYUVColorSpace = 27,
    kIdentity_SkYUVColorSpace = 28,
    kLastEnum_SkYUVColorSpace = 28,
    kJPEG_SkYUVColorSpace = 0,
    kRec601_SkYUVColorSpace = 1,
    kRec709_SkYUVColorSpace = 3,
    kBT2020_SkYUVColorSpace = 5
} SkYUVColorSpace;
#endif

SK_C_API bool sk_SkYUVColorSpaceIsLimitedRange(int32_t cs);
typedef void* SkColorInfo_handle;
SK_C_API void* SkColorInfo_colorSpace(void* self);
SK_C_API int32_t SkColorInfo_colorType(void* self);
SK_C_API int32_t SkColorInfo_alphaType(void* self);
SK_C_API bool SkColorInfo_isOpaque(void* self);
SK_C_API bool SkColorInfo_gammaCloseToSRGB(void* self);
SK_C_API void* SkColorInfo_makeAlphaType(void* self, int32_t newAlphaType);
SK_C_API void* SkColorInfo_makeColorType(void* self, int32_t newColorType);
SK_C_API int32_t SkColorInfo_bytesPerPixel(void* self);
SK_C_API int32_t SkColorInfo_shiftPerPixel(void* self);
typedef void* SkImageInfo_handle;
SK_C_API void* SkImageInfo_Make(int32_t width, int32_t height, int32_t ct, int32_t at);
SK_C_API void* SkImageInfo_Make_2(void* dimensions, int32_t ct, int32_t at);
SK_C_API void* SkImageInfo_Make_3(void* dimensions, void* colorInfo);
SK_C_API void* SkImageInfo_Make_4(void* dimensions, void* colorInfo);
SK_C_API void* SkImageInfo_MakeN32(int32_t width, int32_t height, int32_t at);
SK_C_API void* SkImageInfo_MakeS32(int32_t width, int32_t height, int32_t at);
SK_C_API void* SkImageInfo_MakeN32Premul(int32_t width, int32_t height);
SK_C_API void* SkImageInfo_MakeN32Premul_2(void* dimensions);
SK_C_API void* SkImageInfo_MakeA8(int32_t width, int32_t height);
SK_C_API void* SkImageInfo_MakeA8_2(void* dimensions);
SK_C_API void* SkImageInfo_MakeUnknown(int32_t width, int32_t height);
SK_C_API void* SkImageInfo_MakeUnknown_2();
SK_C_API int32_t SkImageInfo_width(void* self);
SK_C_API int32_t SkImageInfo_height(void* self);
SK_C_API int32_t SkImageInfo_colorType(void* self);
SK_C_API int32_t SkImageInfo_alphaType(void* self);
SK_C_API void* SkImageInfo_colorSpace(void* self);
SK_C_API bool SkImageInfo_isEmpty(void* self);
SK_C_API void* SkImageInfo_colorInfo(void* self);
SK_C_API bool SkImageInfo_isOpaque(void* self);
SK_C_API void* SkImageInfo_dimensions(void* self);
SK_C_API void* SkImageInfo_bounds(void* self);
SK_C_API bool SkImageInfo_gammaCloseToSRGB(void* self);
SK_C_API void* SkImageInfo_makeWH(void* self, int32_t newWidth, int32_t newHeight);
SK_C_API void* SkImageInfo_makeDimensions(void* self, void* newSize);
SK_C_API void* SkImageInfo_makeAlphaType(void* self, int32_t newAlphaType);
SK_C_API void* SkImageInfo_makeColorType(void* self, int32_t newColorType);
SK_C_API int32_t SkImageInfo_bytesPerPixel(void* self);
SK_C_API int32_t SkImageInfo_shiftPerPixel(void* self);
SK_C_API uint64_t SkImageInfo_minRowBytes64(void* self);
SK_C_API uint64_t SkImageInfo_minRowBytes(void* self);
SK_C_API uint64_t SkImageInfo_computeOffset(void* self, int32_t x, int32_t y, uint64_t rowBytes);
SK_C_API uint64_t SkImageInfo_computeByteSize(void* self, uint64_t rowBytes);
SK_C_API uint64_t SkImageInfo_computeMinByteSize(void* self);
SK_C_API bool SkImageInfo_ByteSizeOverflowed(uint64_t byteSize);
SK_C_API bool SkImageInfo_validRowBytes(void* self, uint64_t rowBytes);
SK_C_API void SkImageInfo_reset(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKIMAGEINFO_H