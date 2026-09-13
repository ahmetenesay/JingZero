#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <memory>
#include <utility>
#include <cstdint>
#include <cstddef>
#include <cstdio>
#ifdef _WIN32
  #define SK_C_API __declspec(dllexport)
#else
  #define SK_C_API __attribute__((visibility("default")))
#endif
#include "include/core/SkMatrix.h"
#include "include/core/SkTypes.h"
#include "include/core/SkRefCnt.h"
#include "include/core/SkPoint.h"
#include "include/core/SkPoint3.h"
#include "include/core/SkSize.h"
#include "include/core/SkRect.h"
#include "include/core/SkRRect.h"
#include "include/core/SkMatrix.h"
#include "include/core/SkM44.h"
#include "include/core/SkColor.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkColorFilter.h"
#include "include/core/SkColorTable.h"
#include "include/core/SkPaint.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkImage.h"
#include "include/core/SkData.h"
#include "include/core/SkSurface.h"
#include "include/core/SkSurfaceProps.h"
#include "include/core/SkCapabilities.h"
#include "include/core/SkPicture.h"
#include "include/core/SkPath.h"
#include "include/core/SkPathBuilder.h"
#include "include/core/SkPathEffect.h"
#include "include/core/SkMaskFilter.h"
#include "include/core/SkShader.h"
#include "include/core/SkTypeface.h"
#include "include/core/SkFont.h"
#include "include/core/SkFontMetrics.h"
#include "include/core/SkFontMgr.h"
#include "include/core/SkFontArguments.h"
#include "include/core/SkBitmap.h"
#include "include/core/SkPixmap.h"
#include "include/core/SkPixelRef.h"
#include "include/core/SkVertices.h"
#include "include/core/SkTextBlob.h"
#include "include/core/SkBlender.h"
#include "include/core/SkStrikeRef.h"
#include "include/core/SkSpan.h"
#include "include/core/SkMesh.h"
#include "include/core/SkDrawable.h"
#include "include/core/SkFlattenable.h"
#include "include/core/SkSamplingOptions.h"
#include "include/core/SkString.h"
#include "include/core/SkStream.h"
#include "include/core/SkBBHFactory.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/GrBackendSurface.h"
#include "include/gpu/ganesh/GrContextThreadSafeProxy.h"
#ifdef _WIN32
#include "include/gpu/ganesh/d3d/GrD3DTypes.h"
#endif
#include "include/gpu/ganesh/gl/GrGLInterface.h"
#include "include/gpu/graphite/Context.h"
#include "include/gpu/graphite/BackendTexture.h"
#include "include/gpu/graphite/Recorder.h"
#include "include/gpu/graphite/precompile/PrecompileBlender.h"
#include "include/gpu/graphite/precompile/PrecompileColorFilter.h"
#include "include/gpu/graphite/precompile/PrecompileShader.h"
#include "include/gpu/graphite/precompile/PrecompileMaskFilter.h"
#include "include/codec/SkCodec.h"
#include "include/codec/SkCodecAnimation.h"
#include "include/codec/SkAndroidCodec.h"

extern "C" SK_C_API void* SkMatrix_Scale(float sx, float sy) {
    return (void*)(new SkMatrix(SkMatrix::Scale(sx, sy)));
}

extern "C" SK_C_API void* SkMatrix_Translate(float dx, float dy) {
    return (void*)(new SkMatrix(SkMatrix::Translate(dx, dy)));
}

extern "C" SK_C_API void* SkMatrix_Translate_2(void* t) {
    return (void*)(new SkMatrix(SkMatrix::Translate(*reinterpret_cast<SkPoint*>(t))));
}

extern "C" SK_C_API void* SkMatrix_Translate_3(void* t) {
    return (void*)(new SkMatrix(SkMatrix::Translate(*reinterpret_cast<SkIPoint*>(t))));
}

extern "C" SK_C_API void* SkMatrix_ScaleTranslate(float sx, float sy, float tx, float ty) {
    return (void*)(new SkMatrix(SkMatrix::ScaleTranslate(sx, sy, tx, ty)));
}

extern "C" SK_C_API void* SkMatrix_RotateDeg(float deg) {
    return (void*)(new SkMatrix(SkMatrix::RotateDeg(deg)));
}

extern "C" SK_C_API void* SkMatrix_RotateDeg_2(float deg, void* pt) {
    return (void*)(new SkMatrix(SkMatrix::RotateDeg(deg, *reinterpret_cast<SkPoint*>(pt))));
}

extern "C" SK_C_API void* SkMatrix_RotateRad(float rad) {
    return (void*)(new SkMatrix(SkMatrix::RotateRad(rad)));
}

extern "C" SK_C_API void* SkMatrix_Skew(float kx, float ky) {
    return (void*)(new SkMatrix(SkMatrix::Skew(kx, ky)));
}

extern "C" SK_C_API void* SkMatrix_MakeAll(float scaleX, float skewX, float transX, float skewY, float scaleY, float transY, float pers0, float pers1, float pers2) {
    return (void*)(new SkMatrix(SkMatrix::MakeAll(scaleX, skewX, transX, skewY, scaleY, transY, pers0, pers1, pers2)));
}

extern "C" SK_C_API int32_t SkMatrix_getType(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<int32_t>(_self->getType());
}

extern "C" SK_C_API bool SkMatrix_isIdentity(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->isIdentity());
}

extern "C" SK_C_API bool SkMatrix_isScaleTranslate(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->isScaleTranslate());
}

extern "C" SK_C_API bool SkMatrix_isTranslate(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->isTranslate());
}

extern "C" SK_C_API bool SkMatrix_rectStaysRect(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->rectStaysRect());
}

extern "C" SK_C_API bool SkMatrix_preservesAxisAlignment(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->preservesAxisAlignment());
}

extern "C" SK_C_API bool SkMatrix_hasPerspective(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->hasPerspective());
}

extern "C" SK_C_API bool SkMatrix_isSimilarity(void* self, float tol) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->isSimilarity(tol));
}

extern "C" SK_C_API bool SkMatrix_preservesRightAngles(void* self, float tol) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->preservesRightAngles(tol));
}

extern "C" SK_C_API float SkMatrix_get(void* self, int32_t index) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->get(index));
}

extern "C" SK_C_API float SkMatrix_rc(void* self, int32_t r, int32_t c) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->rc(r, c));
}

extern "C" SK_C_API float SkMatrix_getScaleX(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getScaleX());
}

extern "C" SK_C_API float SkMatrix_getScaleY(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getScaleY());
}

extern "C" SK_C_API float SkMatrix_getSkewY(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getSkewY());
}

extern "C" SK_C_API float SkMatrix_getSkewX(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getSkewX());
}

extern "C" SK_C_API float SkMatrix_getTranslateX(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getTranslateX());
}

extern "C" SK_C_API float SkMatrix_getTranslateY(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getTranslateY());
}

extern "C" SK_C_API float SkMatrix_getPerspX(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getPerspX());
}

extern "C" SK_C_API float SkMatrix_getPerspY(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getPerspY());
}

extern "C" SK_C_API void* SkMatrix_set(void* self, int32_t index, float value) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->set(index, value));
}

extern "C" SK_C_API void* SkMatrix_setScaleX(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setScaleX(v));
}

extern "C" SK_C_API void* SkMatrix_setScaleY(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setScaleY(v));
}

extern "C" SK_C_API void* SkMatrix_setSkewY(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setSkewY(v));
}

extern "C" SK_C_API void* SkMatrix_setSkewX(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setSkewX(v));
}

extern "C" SK_C_API void* SkMatrix_setTranslateX(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setTranslateX(v));
}

extern "C" SK_C_API void* SkMatrix_setTranslateY(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setTranslateY(v));
}

extern "C" SK_C_API void* SkMatrix_setPerspX(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setPerspX(v));
}

extern "C" SK_C_API void* SkMatrix_setPerspY(void* self, float v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setPerspY(v));
}

extern "C" SK_C_API void* SkMatrix_setAll(void* self, float scaleX, float skewX, float transX, float skewY, float scaleY, float transY, float persp0, float persp1, float persp2) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setAll(scaleX, skewX, transX, skewY, scaleY, transY, persp0, persp1, persp2));
}

extern "C" SK_C_API void SkMatrix_get9(void* self, void* buffer) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    _self->get9(reinterpret_cast<float*>(buffer));
}

extern "C" SK_C_API void* SkMatrix_set9(void* self, void* buffer) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->set9(reinterpret_cast<float*>(buffer)));
}

extern "C" SK_C_API void* SkMatrix_reset(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->reset());
}

extern "C" SK_C_API void* SkMatrix_setIdentity(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setIdentity());
}

extern "C" SK_C_API void* SkMatrix_setTranslate(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setTranslate(dx, dy));
}

extern "C" SK_C_API void* SkMatrix_setTranslate_2(void* self, void* v) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setTranslate(*reinterpret_cast<const SkPoint*>(v)));
}

extern "C" SK_C_API void* SkMatrix_setScale(void* self, float sx, float sy, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setScale(sx, sy, px, py));
}

extern "C" SK_C_API void* SkMatrix_setScale_2(void* self, float sx, float sy) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setScale(sx, sy));
}

extern "C" SK_C_API void* SkMatrix_setRotate(void* self, float degrees, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setRotate(degrees, px, py));
}

extern "C" SK_C_API void* SkMatrix_setRotate_2(void* self, float degrees) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setRotate(degrees));
}

extern "C" SK_C_API void* SkMatrix_setSinCos(void* self, float sinValue, float cosValue, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setSinCos(sinValue, cosValue, px, py));
}

extern "C" SK_C_API void* SkMatrix_setSinCos_2(void* self, float sinValue, float cosValue) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setSinCos(sinValue, cosValue));
}

extern "C" SK_C_API void* SkMatrix_setSkew(void* self, float kx, float ky, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setSkew(kx, ky, px, py));
}

extern "C" SK_C_API void* SkMatrix_setSkew_2(void* self, float kx, float ky) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setSkew(kx, ky));
}

extern "C" SK_C_API void* SkMatrix_setConcat(void* self, void* a, void* b) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setConcat(*reinterpret_cast<const SkMatrix*>(a), *reinterpret_cast<const SkMatrix*>(b)));
}

extern "C" SK_C_API void* SkMatrix_preTranslate(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preTranslate(dx, dy));
}

extern "C" SK_C_API void* SkMatrix_preScale(void* self, float sx, float sy, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preScale(sx, sy, px, py));
}

extern "C" SK_C_API void* SkMatrix_preScale_2(void* self, float sx, float sy) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preScale(sx, sy));
}

extern "C" SK_C_API void* SkMatrix_preRotate(void* self, float degrees, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preRotate(degrees, px, py));
}

extern "C" SK_C_API void* SkMatrix_preRotate_2(void* self, float degrees) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preRotate(degrees));
}

extern "C" SK_C_API void* SkMatrix_preSkew(void* self, float kx, float ky, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preSkew(kx, ky, px, py));
}

extern "C" SK_C_API void* SkMatrix_preSkew_2(void* self, float kx, float ky) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preSkew(kx, ky));
}

extern "C" SK_C_API void* SkMatrix_preConcat(void* self, void* other) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->preConcat(*reinterpret_cast<const SkMatrix*>(other)));
}

extern "C" SK_C_API void* SkMatrix_postTranslate(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postTranslate(dx, dy));
}

extern "C" SK_C_API void* SkMatrix_postScale(void* self, float sx, float sy, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postScale(sx, sy, px, py));
}

extern "C" SK_C_API void* SkMatrix_postScale_2(void* self, float sx, float sy) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postScale(sx, sy));
}

extern "C" SK_C_API void* SkMatrix_postRotate(void* self, float degrees, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postRotate(degrees, px, py));
}

extern "C" SK_C_API void* SkMatrix_postRotate_2(void* self, float degrees) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postRotate(degrees));
}

extern "C" SK_C_API void* SkMatrix_postSkew(void* self, float kx, float ky, float px, float py) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postSkew(kx, ky, px, py));
}

extern "C" SK_C_API void* SkMatrix_postSkew_2(void* self, float kx, float ky) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postSkew(kx, ky));
}

extern "C" SK_C_API void* SkMatrix_postConcat(void* self, void* other) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->postConcat(*reinterpret_cast<const SkMatrix*>(other)));
}

extern "C" SK_C_API void* SkMatrix_RectToRectOrIdentity(void* src, void* dst, int32_t stf) {
    return (void*)(new SkMatrix(SkMatrix::RectToRectOrIdentity(*reinterpret_cast<const SkRect*>(src), *reinterpret_cast<const SkRect*>(dst), static_cast<SkMatrix::ScaleToFit>(stf))));
}

extern "C" SK_C_API bool SkMatrix_setRectToRect(void* self, void* src, void* dst, int32_t stf) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->setRectToRect(*reinterpret_cast<const SkRect*>(src), *reinterpret_cast<const SkRect*>(dst), static_cast<SkMatrix::ScaleToFit>(stf)));
}

extern "C" SK_C_API void* SkMatrix_MakeRectToRect(void* src, void* dst, int32_t stf) {
    return (void*)(new SkMatrix(SkMatrix::MakeRectToRect(*reinterpret_cast<const SkRect*>(src), *reinterpret_cast<const SkRect*>(dst), static_cast<SkMatrix::ScaleToFit>(stf))));
}

extern "C" SK_C_API void* SkMatrix_RectToRect(void* src, void* dst, int32_t mode) {
    return (void*)(new SkMatrix(SkMatrix::RectToRect(*reinterpret_cast<const SkRect*>(src), *reinterpret_cast<const SkRect*>(dst), static_cast<SkMatrix::ScaleToFit>(mode))));
}

extern "C" SK_C_API bool SkMatrix_invert(void* self, void* inverse) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->invert((SkMatrix *)inverse));
}

extern "C" SK_C_API void SkMatrix_SetAffineIdentity(void* affine) {
    SkMatrix::SetAffineIdentity(reinterpret_cast<float*>(affine));
}

extern "C" SK_C_API bool SkMatrix_asAffine(void* self, void* affine) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->asAffine(reinterpret_cast<float*>(affine)));
}

extern "C" SK_C_API void* SkMatrix_setAffine(void* self, void* affine) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)&(_self->setAffine(reinterpret_cast<float*>(affine)));
}

extern "C" SK_C_API void SkMatrix_normalizePerspective(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    _self->normalizePerspective();
}

extern "C" SK_C_API void* SkMatrix_mapHomogeneousPoint(void* self, void* src) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkPoint3(_self->mapHomogeneousPoint(*reinterpret_cast<SkPoint3*>(src))));
}

extern "C" SK_C_API void* SkMatrix_mapPointToHomogeneous(void* self, void* src) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkPoint3(_self->mapPointToHomogeneous(*reinterpret_cast<SkPoint*>(src))));
}

extern "C" SK_C_API void* SkMatrix_mapPoint(void* self, void* p) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkPoint(_self->mapPoint(*reinterpret_cast<SkPoint*>(p))));
}

extern "C" SK_C_API void* SkMatrix_mapPointAffine(void* self, void* p) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkPoint(_self->mapPointAffine(*reinterpret_cast<SkPoint*>(p))));
}

extern "C" SK_C_API void* SkMatrix_mapOrigin(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkPoint(_self->mapOrigin()));
}

extern "C" SK_C_API void* SkMatrix_mapVector(void* self, void* vec) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkPoint(_self->mapVector(*reinterpret_cast<SkPoint*>(vec))));
}

extern "C" SK_C_API void* SkMatrix_mapVector_2(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkPoint(_self->mapVector(dx, dy)));
}

extern "C" SK_C_API bool SkMatrix_mapRect(void* self, void* dst, void* src) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->mapRect((SkRect *)dst, *reinterpret_cast<const SkRect*>(src)));
}

extern "C" SK_C_API bool SkMatrix_mapRect_2(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->mapRect((SkRect *)rect));
}

extern "C" SK_C_API void* SkMatrix_mapRect_3(void* self, void* src) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return (void*)(new SkRect(_self->mapRect(*reinterpret_cast<const SkRect*>(src))));
}

extern "C" SK_C_API void SkMatrix_mapRectToQuad(void* self, void* dst, void* rect) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    _self->mapRectToQuad(reinterpret_cast<SkPoint*>(dst), *reinterpret_cast<const SkRect*>(rect));
}

extern "C" SK_C_API void SkMatrix_mapRectScaleTranslate(void* self, void* dst, void* src) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    _self->mapRectScaleTranslate((SkRect *)dst, *reinterpret_cast<const SkRect*>(src));
}

extern "C" SK_C_API float SkMatrix_mapRadius(void* self, float radius) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->mapRadius(radius));
}

extern "C" SK_C_API float SkMatrix_getMinScale(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getMinScale());
}

extern "C" SK_C_API float SkMatrix_getMaxScale(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<float>(_self->getMaxScale());
}

extern "C" SK_C_API bool SkMatrix_getMinMaxScales(void* self, void* scaleFactors) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->getMinMaxScales(reinterpret_cast<float*>(scaleFactors)));
}

extern "C" SK_C_API bool SkMatrix_decomposeScale(void* self, void* scale, void* remaining) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->decomposeScale((SkSize *)scale, (SkMatrix *)remaining));
}

extern "C" SK_C_API void* SkMatrix_I() {
    return (void*)&(SkMatrix::I());
}

extern "C" SK_C_API void* SkMatrix_InvalidMatrix() {
    return (void*)&(SkMatrix::InvalidMatrix());
}

extern "C" SK_C_API void* SkMatrix_Concat(void* a, void* b) {
    return (void*)(new SkMatrix(SkMatrix::Concat(*reinterpret_cast<const SkMatrix*>(a), *reinterpret_cast<const SkMatrix*>(b))));
}

extern "C" SK_C_API void SkMatrix_dirtyMatrixTypeCache(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    _self->dirtyMatrixTypeCache();
}

extern "C" SK_C_API void SkMatrix_setScaleTranslate(void* self, float sx, float sy, float tx, float ty) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    _self->setScaleTranslate(sx, sy, tx, ty);
}

extern "C" SK_C_API bool SkMatrix_isFinite(void* self) {
    auto* _self = reinterpret_cast<SkMatrix*>(self);
    return static_cast<bool>(_self->isFinite());
}
