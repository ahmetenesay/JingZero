#ifndef SKCUBICMAP_H
#define SKCUBICMAP_H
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

typedef void* SkCubicMap_handle;
SK_C_API bool SkCubicMap_IsLinear(void* p1, void* p2);
SK_C_API float SkCubicMap_computeYFromX(void* self, float x);
SK_C_API void* SkCubicMap_computeFromT(void* self, float t);

#ifdef __cplusplus
}
#endif
#endif // SKCUBICMAP_H