#ifndef SK2DPATHEFFECT_H
#define SK2DPATHEFFECT_H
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

typedef void* SkLine2DPathEffect_handle;
SK_C_API void SkLine2DPathEffect_RegisterFlattenables();
typedef void* SkPath2DPathEffect_handle;
SK_C_API void SkPath2DPathEffect_RegisterFlattenables();

#ifdef __cplusplus
}
#endif
#endif // SK2DPATHEFFECT_H