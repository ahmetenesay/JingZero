#ifndef MUTABLETEXTURESTATE_H
#define MUTABLETEXTURESTATE_H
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

typedef void* skgpu_MutableTextureState_handle;
SK_C_API void skgpu_MutableTextureState_set(void* self, void* that);
SK_C_API int32_t skgpu_MutableTextureState_backend(void* self);
SK_C_API bool skgpu_MutableTextureState_isValid(void* self);

#ifdef __cplusplus
}
#endif
#endif // MUTABLETEXTURESTATE_H