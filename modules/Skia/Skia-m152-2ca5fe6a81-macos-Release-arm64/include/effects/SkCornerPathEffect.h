#ifndef SKCORNERPATHEFFECT_H
#define SKCORNERPATHEFFECT_H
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

typedef void* SkCornerPathEffect_handle;
SK_C_API void SkCornerPathEffect_RegisterFlattenables();

#ifdef __cplusplus
}
#endif
#endif // SKCORNERPATHEFFECT_H