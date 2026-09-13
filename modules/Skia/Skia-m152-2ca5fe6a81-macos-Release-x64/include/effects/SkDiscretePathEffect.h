#ifndef SKDISCRETEPATHEFFECT_H
#define SKDISCRETEPATHEFFECT_H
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

typedef void* SkDiscretePathEffect_handle;
SK_C_API void* SkDiscretePathEffect_Make(float segLength, float dev, uint32_t seedAssist);
SK_C_API void SkDiscretePathEffect_RegisterFlattenables();

#ifdef __cplusplus
}
#endif
#endif // SKDISCRETEPATHEFFECT_H