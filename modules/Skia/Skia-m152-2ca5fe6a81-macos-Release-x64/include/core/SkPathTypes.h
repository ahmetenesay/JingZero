#ifndef SKPATHTYPES_H
#define SKPATHTYPES_H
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
typedef enum SkPathFillType {
    kWinding = 0,
    kEvenOdd = 1,
    kInverseWinding = 2,
    kInverseEvenOdd = 3,
    kDefault = 0
} SkPathFillType;
#endif

SK_C_API bool sk_SkPathFillType_IsEvenOdd(int32_t ft);
SK_C_API bool sk_SkPathFillType_IsInverse(int32_t ft);
SK_C_API int32_t sk_SkPathFillType_ToggleInverse(int32_t ft);
SK_C_API int32_t sk_SkPathFillType_ConvertToNonInverse(int32_t ft);
#ifndef __cplusplus
typedef enum SkPathDirection {
    kCW = 0,
    kCCW = 1,
    kDefault = 0
} SkPathDirection;
#endif

#ifndef __cplusplus
typedef enum SkPathSegmentMask {
    kLine_SkPathSegmentMask = 1,
    kQuad_SkPathSegmentMask = 2,
    kConic_SkPathSegmentMask = 4,
    kCubic_SkPathSegmentMask = 8
} SkPathSegmentMask;
#endif

#ifndef __cplusplus
typedef enum SkPathVerb {
    kMove = 0,
    kLine = 1,
    kQuad = 2,
    kConic = 3,
    kCubic = 4,
    kClose = 5,
    kLast_Verb = 5
} SkPathVerb;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKPATHTYPES_H