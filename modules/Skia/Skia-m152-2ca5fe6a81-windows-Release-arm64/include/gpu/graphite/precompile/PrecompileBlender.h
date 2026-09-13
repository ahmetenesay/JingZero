#ifndef PRECOMPILEBLENDER_H
#define PRECOMPILEBLENDER_H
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

typedef void* skgpu_graphite_PrecompileBlender_handle;
SK_C_API void* skgpu_graphite_PrecompileBlenders_Arithmetic();
SK_C_API void* skgpu_graphite_PrecompileBlenders_Mode(int32_t arg0);

#ifdef __cplusplus
}
#endif
#endif // PRECOMPILEBLENDER_H