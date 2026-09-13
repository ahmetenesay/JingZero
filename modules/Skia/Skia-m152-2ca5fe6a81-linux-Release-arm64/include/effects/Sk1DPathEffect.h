#ifndef SK1DPATHEFFECT_H
#define SK1DPATHEFFECT_H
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

typedef void* SkPath1DPathEffect_handle;
SK_C_API void SkPath1DPathEffect_RegisterFlattenables();

#ifdef __cplusplus
}
#endif
#endif // SK1DPATHEFFECT_H