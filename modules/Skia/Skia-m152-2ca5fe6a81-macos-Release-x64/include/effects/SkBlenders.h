#ifndef SKBLENDERS_H
#define SKBLENDERS_H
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

typedef void* SkBlenders_handle;
SK_C_API void* SkBlenders_Arithmetic(float k1, float k2, float k3, float k4, bool enforcePremul);

#ifdef __cplusplus
}
#endif
#endif // SKBLENDERS_H