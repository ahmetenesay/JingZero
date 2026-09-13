#ifndef SKCOLORMATRIX_H
#define SKCOLORMATRIX_H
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

typedef void* SkColorMatrix_handle;
SK_C_API void* SkColorMatrix_RGBtoYUV(int32_t arg0);
SK_C_API void* SkColorMatrix_YUVtoRGB(int32_t arg0);
SK_C_API void SkColorMatrix_setIdentity(void* self);
SK_C_API void SkColorMatrix_setScale(void* self, float rScale, float gScale, float bScale, float aScale);
SK_C_API void SkColorMatrix_postTranslate(void* self, float dr, float dg, float db, float da);
SK_C_API void SkColorMatrix_setConcat(void* self, void* a, void* b);
SK_C_API void SkColorMatrix_preConcat(void* self, void* mat);
SK_C_API void SkColorMatrix_postConcat(void* self, void* mat);
SK_C_API void SkColorMatrix_setSaturation(void* self, float sat);
SK_C_API void SkColorMatrix_setRowMajor(void* self, void* src);
SK_C_API void SkColorMatrix_getRowMajor(void* self, void* dst);

#ifdef __cplusplus
}
#endif
#endif // SKCOLORMATRIX_H