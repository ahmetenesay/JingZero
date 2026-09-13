#ifndef SKM44_H
#define SKM44_H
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

typedef void* SkV2_handle;
SK_C_API float SkV2_Dot(void* a, void* b);
SK_C_API float SkV2_Cross(void* a, void* b);
SK_C_API void* SkV2_Normalize(void* v);
SK_C_API float SkV2_lengthSquared(void* self);
SK_C_API float SkV2_length(void* self);
SK_C_API float SkV2_dot(void* self, void* v);
SK_C_API float SkV2_cross(void* self, void* v);
SK_C_API void* SkV2_normalize(void* self);
SK_C_API void* SkV2_ptr(void* self);
SK_C_API void* SkV2_ptr_2(void* self);
typedef void* SkV3_handle;
SK_C_API float SkV3_Dot(void* a, void* b);
SK_C_API void* SkV3_Cross(void* a, void* b);
SK_C_API void* SkV3_Normalize(void* v);
SK_C_API float SkV3_lengthSquared(void* self);
SK_C_API float SkV3_length(void* self);
SK_C_API float SkV3_dot(void* self, void* v);
SK_C_API void* SkV3_cross(void* self, void* v);
SK_C_API void* SkV3_normalize(void* self);
SK_C_API void* SkV3_ptr(void* self);
SK_C_API void* SkV3_ptr_2(void* self);
typedef void* SkV4_handle;
SK_C_API float SkV4_Dot(void* a, void* b);
SK_C_API void* SkV4_Normalize(void* v);
SK_C_API float SkV4_lengthSquared(void* self);
SK_C_API float SkV4_length(void* self);
SK_C_API float SkV4_dot(void* self, void* v);
SK_C_API void* SkV4_normalize(void* self);
SK_C_API void* SkV4_ptr(void* self);
SK_C_API void* SkV4_ptr_2(void* self);
typedef void* SkM44_handle;
SK_C_API void* SkM44_Rows(void* r0, void* r1, void* r2, void* r3);
SK_C_API void* SkM44_Cols(void* c0, void* c1, void* c2, void* c3);
SK_C_API void* SkM44_RowMajor(void* r);
SK_C_API void* SkM44_ColMajor(void* c);
SK_C_API void* SkM44_Translate(float x, float y, float z);
SK_C_API void* SkM44_Scale(float x, float y, float z);
SK_C_API void* SkM44_Rotate(void* axis, float radians);
SK_C_API void* SkM44_RectToRect(void* src, void* dst);
SK_C_API void* SkM44_LookAt(void* eye, void* center, void* up);
SK_C_API void* SkM44_Perspective(float _near, float _far, float angle);
SK_C_API void SkM44_getColMajor(void* self, void* v);
SK_C_API void SkM44_getRowMajor(void* self, void* v);
SK_C_API float SkM44_rc(void* self, int32_t r, int32_t c);
SK_C_API void SkM44_setRC(void* self, int32_t r, int32_t c, float value);
SK_C_API void* SkM44_row(void* self, int32_t i);
SK_C_API void* SkM44_col(void* self, int32_t i);
SK_C_API void SkM44_setRow(void* self, int32_t i, void* v);
SK_C_API void SkM44_setCol(void* self, int32_t i, void* v);
SK_C_API void* SkM44_setIdentity(void* self);
SK_C_API void* SkM44_setTranslate(void* self, float x, float y, float z);
SK_C_API void* SkM44_setScale(void* self, float x, float y, float z);
SK_C_API void* SkM44_setRotateUnitSinCos(void* self, void* axis, float sinAngle, float cosAngle);
SK_C_API void* SkM44_setRotateUnit(void* self, void* axis, float radians);
SK_C_API void* SkM44_setRotate(void* self, void* axis, float radians);
SK_C_API void* SkM44_setConcat(void* self, void* a, void* b);
SK_C_API void* SkM44_preConcat(void* self, void* m);
SK_C_API void* SkM44_postConcat(void* self, void* m);
SK_C_API void SkM44_normalizePerspective(void* self);
SK_C_API bool SkM44_isFinite(void* self);
SK_C_API bool SkM44_invert(void* self, void* inverse);
SK_C_API void* SkM44_transpose(void* self);
SK_C_API void* SkM44_map(void* self, float x, float y, float z, float w);
SK_C_API void* SkM44_asM33(void* self);
SK_C_API void* SkM44_preTranslate(void* self, float x, float y, float z);
SK_C_API void* SkM44_postTranslate(void* self, float x, float y, float z);
SK_C_API void* SkM44_preScale(void* self, float x, float y);
SK_C_API void* SkM44_preScale_2(void* self, float x, float y, float z);
SK_C_API void* SkM44_preConcat_2(void* self, void* arg0);

#ifdef __cplusplus
}
#endif
#endif // SKM44_H