#ifndef SKMATRIX_H
#define SKMATRIX_H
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

typedef void* SkMatrix_handle;
SK_C_API void* SkMatrix_Scale(float sx, float sy);
SK_C_API void* SkMatrix_Translate(float dx, float dy);
SK_C_API void* SkMatrix_Translate_2(void* t);
SK_C_API void* SkMatrix_Translate_3(void* t);
SK_C_API void* SkMatrix_ScaleTranslate(float sx, float sy, float tx, float ty);
SK_C_API void* SkMatrix_RotateDeg(float deg);
SK_C_API void* SkMatrix_RotateDeg_2(float deg, void* pt);
SK_C_API void* SkMatrix_RotateRad(float rad);
SK_C_API void* SkMatrix_Skew(float kx, float ky);
SK_C_API void* SkMatrix_MakeAll(float scaleX, float skewX, float transX, float skewY, float scaleY, float transY, float pers0, float pers1, float pers2);
SK_C_API int32_t SkMatrix_getType(void* self);
SK_C_API bool SkMatrix_isIdentity(void* self);
SK_C_API bool SkMatrix_isScaleTranslate(void* self);
SK_C_API bool SkMatrix_isTranslate(void* self);
SK_C_API bool SkMatrix_rectStaysRect(void* self);
SK_C_API bool SkMatrix_preservesAxisAlignment(void* self);
SK_C_API bool SkMatrix_hasPerspective(void* self);
SK_C_API bool SkMatrix_isSimilarity(void* self, float tol);
SK_C_API bool SkMatrix_preservesRightAngles(void* self, float tol);
SK_C_API float SkMatrix_get(void* self, int32_t index);
SK_C_API float SkMatrix_rc(void* self, int32_t r, int32_t c);
SK_C_API float SkMatrix_getScaleX(void* self);
SK_C_API float SkMatrix_getScaleY(void* self);
SK_C_API float SkMatrix_getSkewY(void* self);
SK_C_API float SkMatrix_getSkewX(void* self);
SK_C_API float SkMatrix_getTranslateX(void* self);
SK_C_API float SkMatrix_getTranslateY(void* self);
SK_C_API float SkMatrix_getPerspX(void* self);
SK_C_API float SkMatrix_getPerspY(void* self);
SK_C_API void* SkMatrix_set(void* self, int32_t index, float value);
SK_C_API void* SkMatrix_setScaleX(void* self, float v);
SK_C_API void* SkMatrix_setScaleY(void* self, float v);
SK_C_API void* SkMatrix_setSkewY(void* self, float v);
SK_C_API void* SkMatrix_setSkewX(void* self, float v);
SK_C_API void* SkMatrix_setTranslateX(void* self, float v);
SK_C_API void* SkMatrix_setTranslateY(void* self, float v);
SK_C_API void* SkMatrix_setPerspX(void* self, float v);
SK_C_API void* SkMatrix_setPerspY(void* self, float v);
SK_C_API void* SkMatrix_setAll(void* self, float scaleX, float skewX, float transX, float skewY, float scaleY, float transY, float persp0, float persp1, float persp2);
SK_C_API void SkMatrix_get9(void* self, void* buffer);
SK_C_API void* SkMatrix_set9(void* self, void* buffer);
SK_C_API void* SkMatrix_reset(void* self);
SK_C_API void* SkMatrix_setIdentity(void* self);
SK_C_API void* SkMatrix_setTranslate(void* self, float dx, float dy);
SK_C_API void* SkMatrix_setTranslate_2(void* self, void* v);
SK_C_API void* SkMatrix_setScale(void* self, float sx, float sy, float px, float py);
SK_C_API void* SkMatrix_setScale_2(void* self, float sx, float sy);
SK_C_API void* SkMatrix_setRotate(void* self, float degrees, float px, float py);
SK_C_API void* SkMatrix_setRotate_2(void* self, float degrees);
SK_C_API void* SkMatrix_setSinCos(void* self, float sinValue, float cosValue, float px, float py);
SK_C_API void* SkMatrix_setSinCos_2(void* self, float sinValue, float cosValue);
SK_C_API void* SkMatrix_setSkew(void* self, float kx, float ky, float px, float py);
SK_C_API void* SkMatrix_setSkew_2(void* self, float kx, float ky);
SK_C_API void* SkMatrix_setConcat(void* self, void* a, void* b);
SK_C_API void* SkMatrix_preTranslate(void* self, float dx, float dy);
SK_C_API void* SkMatrix_preScale(void* self, float sx, float sy, float px, float py);
SK_C_API void* SkMatrix_preScale_2(void* self, float sx, float sy);
SK_C_API void* SkMatrix_preRotate(void* self, float degrees, float px, float py);
SK_C_API void* SkMatrix_preRotate_2(void* self, float degrees);
SK_C_API void* SkMatrix_preSkew(void* self, float kx, float ky, float px, float py);
SK_C_API void* SkMatrix_preSkew_2(void* self, float kx, float ky);
SK_C_API void* SkMatrix_preConcat(void* self, void* other);
SK_C_API void* SkMatrix_postTranslate(void* self, float dx, float dy);
SK_C_API void* SkMatrix_postScale(void* self, float sx, float sy, float px, float py);
SK_C_API void* SkMatrix_postScale_2(void* self, float sx, float sy);
SK_C_API void* SkMatrix_postRotate(void* self, float degrees, float px, float py);
SK_C_API void* SkMatrix_postRotate_2(void* self, float degrees);
SK_C_API void* SkMatrix_postSkew(void* self, float kx, float ky, float px, float py);
SK_C_API void* SkMatrix_postSkew_2(void* self, float kx, float ky);
SK_C_API void* SkMatrix_postConcat(void* self, void* other);
SK_C_API void* SkMatrix_RectToRectOrIdentity(void* src, void* dst, int32_t stf);
SK_C_API bool SkMatrix_setRectToRect(void* self, void* src, void* dst, int32_t stf);
SK_C_API void* SkMatrix_MakeRectToRect(void* src, void* dst, int32_t stf);
SK_C_API void* SkMatrix_RectToRect(void* src, void* dst, int32_t mode);
SK_C_API bool SkMatrix_invert(void* self, void* inverse);
SK_C_API void SkMatrix_SetAffineIdentity(void* affine);
SK_C_API bool SkMatrix_asAffine(void* self, void* affine);
SK_C_API void* SkMatrix_setAffine(void* self, void* affine);
SK_C_API void SkMatrix_normalizePerspective(void* self);
SK_C_API void* SkMatrix_mapHomogeneousPoint(void* self, void* src);
SK_C_API void* SkMatrix_mapPointToHomogeneous(void* self, void* src);
SK_C_API void* SkMatrix_mapPoint(void* self, void* p);
SK_C_API void* SkMatrix_mapPointAffine(void* self, void* p);
SK_C_API void* SkMatrix_mapOrigin(void* self);
SK_C_API void* SkMatrix_mapVector(void* self, void* vec);
SK_C_API void* SkMatrix_mapVector_2(void* self, float dx, float dy);
SK_C_API bool SkMatrix_mapRect(void* self, void* dst, void* src);
SK_C_API bool SkMatrix_mapRect_2(void* self, void* rect);
SK_C_API void* SkMatrix_mapRect_3(void* self, void* src);
SK_C_API void SkMatrix_mapRectToQuad(void* self, void* dst, void* rect);
SK_C_API void SkMatrix_mapRectScaleTranslate(void* self, void* dst, void* src);
SK_C_API float SkMatrix_mapRadius(void* self, float radius);
SK_C_API float SkMatrix_getMinScale(void* self);
SK_C_API float SkMatrix_getMaxScale(void* self);
SK_C_API bool SkMatrix_getMinMaxScales(void* self, void* scaleFactors);
SK_C_API bool SkMatrix_decomposeScale(void* self, void* scale, void* remaining);
SK_C_API void* SkMatrix_I();
SK_C_API void* SkMatrix_InvalidMatrix();
SK_C_API void* SkMatrix_Concat(void* a, void* b);
SK_C_API void SkMatrix_dirtyMatrixTypeCache(void* self);
SK_C_API void SkMatrix_setScaleTranslate(void* self, float sx, float sy, float tx, float ty);
SK_C_API bool SkMatrix_isFinite(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKMATRIX_H