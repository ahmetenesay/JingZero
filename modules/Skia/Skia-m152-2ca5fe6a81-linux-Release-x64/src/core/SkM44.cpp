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
#include "include/core/SkM44.h"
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

extern "C" SK_C_API float SkV2_Dot(void* a, void* b) {
    return static_cast<float>(SkV2::Dot(*reinterpret_cast<SkV2*>(a), *reinterpret_cast<SkV2*>(b)));
}

extern "C" SK_C_API float SkV2_Cross(void* a, void* b) {
    return static_cast<float>(SkV2::Cross(*reinterpret_cast<SkV2*>(a), *reinterpret_cast<SkV2*>(b)));
}

extern "C" SK_C_API void* SkV2_Normalize(void* v) {
    return (void*)(new SkV2(SkV2::Normalize(*reinterpret_cast<SkV2*>(v))));
}

extern "C" SK_C_API float SkV2_lengthSquared(void* self) {
    auto* _self = reinterpret_cast<SkV2*>(self);
    return static_cast<float>(_self->lengthSquared());
}

extern "C" SK_C_API float SkV2_length(void* self) {
    auto* _self = reinterpret_cast<SkV2*>(self);
    return static_cast<float>(_self->length());
}

extern "C" SK_C_API float SkV2_dot(void* self, void* v) {
    auto* _self = reinterpret_cast<SkV2*>(self);
    return static_cast<float>(_self->dot(*reinterpret_cast<SkV2*>(v)));
}

extern "C" SK_C_API float SkV2_cross(void* self, void* v) {
    auto* _self = reinterpret_cast<SkV2*>(self);
    return static_cast<float>(_self->cross(*reinterpret_cast<SkV2*>(v)));
}

extern "C" SK_C_API void* SkV2_normalize(void* self) {
    auto* _self = reinterpret_cast<SkV2*>(self);
    return (void*)(new SkV2(_self->normalize()));
}

extern "C" SK_C_API void* SkV2_ptr(void* self) {
    auto* _self = reinterpret_cast<SkV2*>(self);
    return (void*)(_self->ptr());
}

extern "C" SK_C_API void* SkV2_ptr_2(void* self) {
    auto* _self = reinterpret_cast<SkV2*>(self);
    return (void*)(_self->ptr());
}

extern "C" SK_C_API float SkV3_Dot(void* a, void* b) {
    return static_cast<float>(SkV3::Dot(*reinterpret_cast<const SkV3*>(a), *reinterpret_cast<const SkV3*>(b)));
}

extern "C" SK_C_API void* SkV3_Cross(void* a, void* b) {
    return (void*)(new SkV3(SkV3::Cross(*reinterpret_cast<const SkV3*>(a), *reinterpret_cast<const SkV3*>(b))));
}

extern "C" SK_C_API void* SkV3_Normalize(void* v) {
    return (void*)(new SkV3(SkV3::Normalize(*reinterpret_cast<const SkV3*>(v))));
}

extern "C" SK_C_API float SkV3_lengthSquared(void* self) {
    auto* _self = reinterpret_cast<SkV3*>(self);
    return static_cast<float>(_self->lengthSquared());
}

extern "C" SK_C_API float SkV3_length(void* self) {
    auto* _self = reinterpret_cast<SkV3*>(self);
    return static_cast<float>(_self->length());
}

extern "C" SK_C_API float SkV3_dot(void* self, void* v) {
    auto* _self = reinterpret_cast<SkV3*>(self);
    return static_cast<float>(_self->dot(*reinterpret_cast<const SkV3*>(v)));
}

extern "C" SK_C_API void* SkV3_cross(void* self, void* v) {
    auto* _self = reinterpret_cast<SkV3*>(self);
    return (void*)(new SkV3(_self->cross(*reinterpret_cast<const SkV3*>(v))));
}

extern "C" SK_C_API void* SkV3_normalize(void* self) {
    auto* _self = reinterpret_cast<SkV3*>(self);
    return (void*)(new SkV3(_self->normalize()));
}

extern "C" SK_C_API void* SkV3_ptr(void* self) {
    auto* _self = reinterpret_cast<SkV3*>(self);
    return (void*)(_self->ptr());
}

extern "C" SK_C_API void* SkV3_ptr_2(void* self) {
    auto* _self = reinterpret_cast<SkV3*>(self);
    return (void*)(_self->ptr());
}

extern "C" SK_C_API float SkV4_Dot(void* a, void* b) {
    return static_cast<float>(SkV4::Dot(*reinterpret_cast<const SkV4*>(a), *reinterpret_cast<const SkV4*>(b)));
}

extern "C" SK_C_API void* SkV4_Normalize(void* v) {
    return (void*)(new SkV4(SkV4::Normalize(*reinterpret_cast<const SkV4*>(v))));
}

extern "C" SK_C_API float SkV4_lengthSquared(void* self) {
    auto* _self = reinterpret_cast<SkV4*>(self);
    return static_cast<float>(_self->lengthSquared());
}

extern "C" SK_C_API float SkV4_length(void* self) {
    auto* _self = reinterpret_cast<SkV4*>(self);
    return static_cast<float>(_self->length());
}

extern "C" SK_C_API float SkV4_dot(void* self, void* v) {
    auto* _self = reinterpret_cast<SkV4*>(self);
    return static_cast<float>(_self->dot(*reinterpret_cast<const SkV4*>(v)));
}

extern "C" SK_C_API void* SkV4_normalize(void* self) {
    auto* _self = reinterpret_cast<SkV4*>(self);
    return (void*)(new SkV4(_self->normalize()));
}

extern "C" SK_C_API void* SkV4_ptr(void* self) {
    auto* _self = reinterpret_cast<SkV4*>(self);
    return (void*)(_self->ptr());
}

extern "C" SK_C_API void* SkV4_ptr_2(void* self) {
    auto* _self = reinterpret_cast<SkV4*>(self);
    return (void*)(_self->ptr());
}

extern "C" SK_C_API void* SkM44_Rows(void* r0, void* r1, void* r2, void* r3) {
    return (void*)(new SkM44(SkM44::Rows(*reinterpret_cast<const SkV4*>(r0), *reinterpret_cast<const SkV4*>(r1), *reinterpret_cast<const SkV4*>(r2), *reinterpret_cast<const SkV4*>(r3))));
}

extern "C" SK_C_API void* SkM44_Cols(void* c0, void* c1, void* c2, void* c3) {
    return (void*)(new SkM44(SkM44::Cols(*reinterpret_cast<const SkV4*>(c0), *reinterpret_cast<const SkV4*>(c1), *reinterpret_cast<const SkV4*>(c2), *reinterpret_cast<const SkV4*>(c3))));
}

extern "C" SK_C_API void* SkM44_RowMajor(void* r) {
    return (void*)(new SkM44(SkM44::RowMajor(reinterpret_cast<float*>(r))));
}

extern "C" SK_C_API void* SkM44_ColMajor(void* c) {
    return (void*)(new SkM44(SkM44::ColMajor(reinterpret_cast<float*>(c))));
}

extern "C" SK_C_API void* SkM44_Translate(float x, float y, float z) {
    return (void*)(new SkM44(SkM44::Translate(x, y, z)));
}

extern "C" SK_C_API void* SkM44_Scale(float x, float y, float z) {
    return (void*)(new SkM44(SkM44::Scale(x, y, z)));
}

extern "C" SK_C_API void* SkM44_Rotate(void* axis, float radians) {
    return (void*)(new SkM44(SkM44::Rotate(*reinterpret_cast<SkV3*>(axis), radians)));
}

extern "C" SK_C_API void* SkM44_RectToRect(void* src, void* dst) {
    return (void*)(new SkM44(SkM44::RectToRect(*reinterpret_cast<const SkRect*>(src), *reinterpret_cast<const SkRect*>(dst))));
}

extern "C" SK_C_API void* SkM44_LookAt(void* eye, void* center, void* up) {
    return (void*)(new SkM44(SkM44::LookAt(*reinterpret_cast<const SkV3*>(eye), *reinterpret_cast<const SkV3*>(center), *reinterpret_cast<const SkV3*>(up))));
}

extern "C" SK_C_API void* SkM44_Perspective(float _near, float _far, float angle) {
    return (void*)(new SkM44(SkM44::Perspective(_near, _far, angle)));
}

extern "C" SK_C_API void SkM44_getColMajor(void* self, void* v) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    _self->getColMajor(reinterpret_cast<float*>(v));
}

extern "C" SK_C_API void SkM44_getRowMajor(void* self, void* v) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    _self->getRowMajor(reinterpret_cast<float*>(v));
}

extern "C" SK_C_API float SkM44_rc(void* self, int32_t r, int32_t c) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return static_cast<float>(_self->rc(r, c));
}

extern "C" SK_C_API void SkM44_setRC(void* self, int32_t r, int32_t c, float value) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    _self->setRC(r, c, value);
}

extern "C" SK_C_API void* SkM44_row(void* self, int32_t i) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)(new SkV4(_self->row(i)));
}

extern "C" SK_C_API void* SkM44_col(void* self, int32_t i) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)(new SkV4(_self->col(i)));
}

extern "C" SK_C_API void SkM44_setRow(void* self, int32_t i, void* v) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    _self->setRow(i, *reinterpret_cast<const SkV4*>(v));
}

extern "C" SK_C_API void SkM44_setCol(void* self, int32_t i, void* v) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    _self->setCol(i, *reinterpret_cast<const SkV4*>(v));
}

extern "C" SK_C_API void* SkM44_setIdentity(void* self) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->setIdentity());
}

extern "C" SK_C_API void* SkM44_setTranslate(void* self, float x, float y, float z) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->setTranslate(x, y, z));
}

extern "C" SK_C_API void* SkM44_setScale(void* self, float x, float y, float z) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->setScale(x, y, z));
}

extern "C" SK_C_API void* SkM44_setRotateUnitSinCos(void* self, void* axis, float sinAngle, float cosAngle) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->setRotateUnitSinCos(*reinterpret_cast<SkV3*>(axis), sinAngle, cosAngle));
}

extern "C" SK_C_API void* SkM44_setRotateUnit(void* self, void* axis, float radians) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->setRotateUnit(*reinterpret_cast<SkV3*>(axis), radians));
}

extern "C" SK_C_API void* SkM44_setRotate(void* self, void* axis, float radians) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->setRotate(*reinterpret_cast<SkV3*>(axis), radians));
}

extern "C" SK_C_API void* SkM44_setConcat(void* self, void* a, void* b) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->setConcat(*reinterpret_cast<const SkM44*>(a), *reinterpret_cast<const SkM44*>(b)));
}

extern "C" SK_C_API void* SkM44_preConcat(void* self, void* m) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->preConcat(*reinterpret_cast<const SkM44*>(m)));
}

extern "C" SK_C_API void* SkM44_postConcat(void* self, void* m) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->postConcat(*reinterpret_cast<const SkM44*>(m)));
}

extern "C" SK_C_API void SkM44_normalizePerspective(void* self) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    _self->normalizePerspective();
}

extern "C" SK_C_API bool SkM44_isFinite(void* self) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return static_cast<bool>(_self->isFinite());
}

extern "C" SK_C_API bool SkM44_invert(void* self, void* inverse) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return static_cast<bool>(_self->invert((SkM44 *)inverse));
}

extern "C" SK_C_API void* SkM44_transpose(void* self) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)(new SkM44(_self->transpose()));
}

extern "C" SK_C_API void* SkM44_map(void* self, float x, float y, float z, float w) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)(new SkV4(_self->map(x, y, z, w)));
}

extern "C" SK_C_API void* SkM44_asM33(void* self) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)(new SkMatrix(_self->asM33()));
}

extern "C" SK_C_API void* SkM44_preTranslate(void* self, float x, float y, float z) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->preTranslate(x, y, z));
}

extern "C" SK_C_API void* SkM44_postTranslate(void* self, float x, float y, float z) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->postTranslate(x, y, z));
}

extern "C" SK_C_API void* SkM44_preScale(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->preScale(x, y));
}

extern "C" SK_C_API void* SkM44_preScale_2(void* self, float x, float y, float z) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->preScale(x, y, z));
}

extern "C" SK_C_API void* SkM44_preConcat_2(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkM44*>(self);
    return (void*)&(_self->preConcat(*reinterpret_cast<const SkMatrix*>(arg0)));
}
