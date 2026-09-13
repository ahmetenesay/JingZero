#ifndef SKBLENDMODE_H
#define SKBLENDMODE_H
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
typedef enum SkBlendMode {
    kClear = 0,
    kSrc = 1,
    kDst = 2,
    kSrcOver = 3,
    kDstOver = 4,
    kSrcIn = 5,
    kDstIn = 6,
    kSrcOut = 7,
    kDstOut = 8,
    kSrcATop = 9,
    kDstATop = 10,
    kXor = 11,
    kPlus = 12,
    kModulate = 13,
    kScreen = 14,
    kOverlay = 15,
    kDarken = 16,
    kLighten = 17,
    kColorDodge = 18,
    kColorBurn = 19,
    kHardLight = 20,
    kSoftLight = 21,
    kDifference = 22,
    kExclusion = 23,
    kMultiply = 24,
    kHue = 25,
    kSaturation = 26,
    kColor = 27,
    kLuminosity = 28,
    kLastCoeffMode = 14,
    kLastSeparableMode = 24,
    kLastMode = 28
} SkBlendMode;
#endif

#ifndef __cplusplus
typedef enum SkBlendModeCoeff {
    kZero = 0,
    kOne = 1,
    kSC = 2,
    kISC = 3,
    kDC = 4,
    kIDC = 5,
    kSA = 6,
    kISA = 7,
    kDA = 8,
    kIDA = 9,
    kCoeffCount = 10
} SkBlendModeCoeff;
#endif

SK_C_API bool sk_SkBlendMode_AsCoeff(int32_t mode, void* src, void* dst);
SK_C_API void* sk_SkBlendMode_Name(int32_t blendMode);

#ifdef __cplusplus
}
#endif
#endif // SKBLENDMODE_H