#ifndef SKCOLOR_H
#define SKCOLOR_H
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

SK_C_API uint32_t sk_SkColorSetARGB(uint32_t a, uint32_t r, uint32_t g, uint32_t b);
SK_C_API uint32_t sk_SkColorSetA(uint32_t c, uint32_t a);
SK_C_API void sk_SkRGBToHSV(uint32_t red, uint32_t green, uint32_t blue, void* hsv);
SK_C_API void sk_SkColorToHSV(uint32_t color, void* hsv);
SK_C_API uint32_t sk_SkHSVToColor(uint32_t alpha, void* hsv);
SK_C_API uint32_t sk_SkHSVToColor_2(void* hsv);
SK_C_API uint32_t sk_SkPreMultiplyARGB(uint32_t a, uint32_t r, uint32_t g, uint32_t b);
SK_C_API uint32_t sk_SkPreMultiplyColor(uint32_t c);
#ifndef __cplusplus
typedef enum SkColorChannel {
    kR = 0,
    kG = 1,
    kB = 2,
    kA = 3,
    kLastEnum = 3
} SkColorChannel;
#endif

#ifndef __cplusplus
typedef enum SkColorChannelFlag {
    kRed_SkColorChannelFlag = 1,
    kGreen_SkColorChannelFlag = 2,
    kBlue_SkColorChannelFlag = 4,
    kAlpha_SkColorChannelFlag = 8,
    kGray_SkColorChannelFlag = 16,
    kGrayAlpha_SkColorChannelFlags = 24,
    kRG_SkColorChannelFlags = 3,
    kRGB_SkColorChannelFlags = 7,
    kRGBA_SkColorChannelFlags = 15
} SkColorChannelFlag;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKCOLOR_H