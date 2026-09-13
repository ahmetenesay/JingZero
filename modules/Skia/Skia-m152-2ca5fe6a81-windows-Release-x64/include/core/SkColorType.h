#ifndef SKCOLORTYPE_H
#define SKCOLORTYPE_H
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
typedef enum SkColorType {
    kUnknown_SkColorType = 0,
    kAlpha_8_SkColorType = 1,
    kRGB_565_SkColorType = 2,
    kARGB_4444_SkColorType = 3,
    kRGBA_8888_SkColorType = 4,
    kRGB_888x_SkColorType = 5,
    kBGRA_8888_SkColorType = 6,
    kRGBA_1010102_SkColorType = 7,
    kBGRA_1010102_SkColorType = 8,
    kRGB_101010x_SkColorType = 9,
    kBGR_101010x_SkColorType = 10,
    kBGR_101010x_XR_SkColorType = 11,
    kBGRA_10101010_XR_SkColorType = 12,
    kRGBA_10x6_SkColorType = 13,
    kGray_8_SkColorType = 14,
    kRGBA_F16Norm_SkColorType = 15,
    kRGBA_F16_SkColorType = 16,
    kRGB_F16F16F16x_SkColorType = 17,
    kRGBA_F32_SkColorType = 18,
    kR8G8_unorm_SkColorType = 19,
    kA16_float_SkColorType = 20,
    kR16_float_SkColorType = 21,
    kR16G16_float_SkColorType = 22,
    kA16_unorm_SkColorType = 23,
    kR16_unorm_SkColorType = 24,
    kR16G16_unorm_SkColorType = 25,
    kR16G16B16A16_unorm_SkColorType = 26,
    kSRGBA_8888_SkColorType = 27,
    kR8_unorm_SkColorType = 28,
    kLastEnum_SkColorType = 28,
    kN32_SkColorType = 6
} SkColorType;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKCOLORTYPE_H