#ifndef SKBLENDER_H
#define SKBLENDER_H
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

typedef void* SkBlender_handle;
SK_C_API void* SkBlender_Mode(int32_t mode);

#ifdef __cplusplus
}
#endif
#endif // SKBLENDER_H