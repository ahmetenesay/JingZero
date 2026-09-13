#ifndef SKGRADIENT_H
#define SKGRADIENT_H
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

typedef void* SkGradient_handle;
SK_C_API void* SkGradient_colors(void* self);
SK_C_API void* SkGradient_interpolation(void* self);
SK_C_API void* SkShaders_LinearGradient(void* pts, void* arg1, void* lm);
SK_C_API void* SkShaders_RadialGradient(void* center, float radius, void* grad, void* lm);
SK_C_API void* SkShaders_TwoPointConicalGradient(void* start, float startRadius, void* end, float endRadius, void* grad, void* lm);
SK_C_API void* SkShaders_SweepGradient(void* center, float startAngle, float endAngle, void* arg3, void* lm);
SK_C_API void* SkShaders_SweepGradient_2(void* center, void* grad, void* lm);

#ifdef __cplusplus
}
#endif
#endif // SKGRADIENT_H