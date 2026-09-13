#ifndef SKSHADER_H
#define SKSHADER_H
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

typedef void* SkShader_handle;
SK_C_API bool SkShader_isOpaque(void* self);
SK_C_API void* SkShader_isAImage(void* self, void* localMatrix, void* xy);
SK_C_API bool SkShader_isAImage_2(void* self);
SK_C_API void* SkShader_makeWithWorkingColorSpace(void* self, void* inputCS, void* outputCS);
SK_C_API void* SkShaders_Empty();
SK_C_API void* SkShaders_Color(uint32_t arg0);
SK_C_API void* SkShaders_Color_2(void* arg0, void* arg1);
SK_C_API void* SkShaders_Blend(int32_t mode, void* dst, void* src);

#ifdef __cplusplus
}
#endif
#endif // SKSHADER_H