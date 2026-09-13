#ifndef SKSCALAR_H
#define SKSCALAR_H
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

SK_C_API float sk_SkScalarFraction(float x);
SK_C_API float sk_SkScalarSquare(float x);
SK_C_API bool sk_SkScalarIsInt(float x);
SK_C_API int32_t sk_SkScalarSignAsInt(float x);
SK_C_API float sk_SkScalarSignAsScalar(float x);
SK_C_API bool sk_SkScalarNearlyZero(float x, float tolerance);
SK_C_API bool sk_SkScalarNearlyEqual(float x, float y, float tolerance);
SK_C_API float sk_SkScalarSinSnapToZero(float radians);
SK_C_API float sk_SkScalarCosSnapToZero(float radians);
SK_C_API float sk_SkScalarInterp(float A, float B, float t);
SK_C_API bool sk_SkScalarsEqual(void* a, void* b, int32_t n);

#ifdef __cplusplus
}
#endif
#endif // SKSCALAR_H