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
#include "include/core/SkPoint.h"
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

extern "C" SK_C_API void* SkIPoint_Make(int32_t x, int32_t y) {
    return (void*)(new SkIPoint(SkIPoint::Make(x, y)));
}

extern "C" SK_C_API int32_t SkIPoint_x(void* self) {
    auto* _self = reinterpret_cast<SkIPoint*>(self);
    return static_cast<int32_t>(_self->x());
}

extern "C" SK_C_API int32_t SkIPoint_y(void* self) {
    auto* _self = reinterpret_cast<SkIPoint*>(self);
    return static_cast<int32_t>(_self->y());
}

extern "C" SK_C_API bool SkIPoint_isZero(void* self) {
    auto* _self = reinterpret_cast<SkIPoint*>(self);
    return static_cast<bool>(_self->isZero());
}

extern "C" SK_C_API void SkIPoint_set(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkIPoint*>(self);
    _self->set(x, y);
}

extern "C" SK_C_API bool SkIPoint_equals(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkIPoint*>(self);
    return static_cast<bool>(_self->equals(x, y));
}

extern "C" SK_C_API void* SkPoint_Make(float x, float y) {
    return (void*)(new SkPoint(SkPoint::Make(x, y)));
}

extern "C" SK_C_API float SkPoint_x(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<float>(_self->x());
}

extern "C" SK_C_API float SkPoint_y(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<float>(_self->y());
}

extern "C" SK_C_API bool SkPoint_isZero(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<bool>(_self->isZero());
}

extern "C" SK_C_API void SkPoint_set(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->set(x, y);
}

extern "C" SK_C_API void SkPoint_iset(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->iset(x, y);
}

extern "C" SK_C_API void SkPoint_iset_2(void* self, void* p) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->iset(*reinterpret_cast<const SkIPoint*>(p));
}

extern "C" SK_C_API void SkPoint_setAbs(void* self, void* pt) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->setAbs(*reinterpret_cast<const SkPoint*>(pt));
}

extern "C" SK_C_API void SkPoint_Offset(void* points, int32_t count, void* offset) {
    SkPoint::Offset(reinterpret_cast<SkPoint*>(points), count, *reinterpret_cast<const SkPoint*>(offset));
}

extern "C" SK_C_API void SkPoint_Offset_2(void* points, int32_t count, float dx, float dy) {
    SkPoint::Offset(reinterpret_cast<SkPoint*>(points), count, dx, dy);
}

extern "C" SK_C_API void SkPoint_offset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->offset(dx, dy);
}

extern "C" SK_C_API float SkPoint_length(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<float>(_self->length());
}

extern "C" SK_C_API float SkPoint_distanceToOrigin(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<float>(_self->distanceToOrigin());
}

extern "C" SK_C_API bool SkPoint_normalize(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<bool>(_self->normalize());
}

extern "C" SK_C_API bool SkPoint_setNormalize(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<bool>(_self->setNormalize(x, y));
}

extern "C" SK_C_API bool SkPoint_setLength(void* self, float length) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<bool>(_self->setLength(length));
}

extern "C" SK_C_API bool SkPoint_setLength_2(void* self, float x, float y, float length) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<bool>(_self->setLength(x, y, length));
}

extern "C" SK_C_API void SkPoint_scale(void* self, float scale, void* dst) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->scale(scale, (SkPoint *)dst);
}

extern "C" SK_C_API void SkPoint_scale_2(void* self, float value) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->scale(value);
}

extern "C" SK_C_API void SkPoint_negate(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    _self->negate();
}

extern "C" SK_C_API bool SkPoint_isFinite(void* self) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<bool>(_self->isFinite());
}

extern "C" SK_C_API bool SkPoint_equals(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<bool>(_self->equals(x, y));
}

extern "C" SK_C_API float SkPoint_Length(float x, float y) {
    return static_cast<float>(SkPoint::Length(x, y));
}

extern "C" SK_C_API float SkPoint_Normalize(void* vec) {
    return static_cast<float>(SkPoint::Normalize((SkPoint *)vec));
}

extern "C" SK_C_API float SkPoint_Distance(void* a, void* b) {
    return static_cast<float>(SkPoint::Distance(*reinterpret_cast<const SkPoint*>(a), *reinterpret_cast<const SkPoint*>(b)));
}

extern "C" SK_C_API float SkPoint_DotProduct(void* a, void* b) {
    return static_cast<float>(SkPoint::DotProduct(*reinterpret_cast<const SkPoint*>(a), *reinterpret_cast<const SkPoint*>(b)));
}

extern "C" SK_C_API float SkPoint_CrossProduct(void* a, void* b) {
    return static_cast<float>(SkPoint::CrossProduct(*reinterpret_cast<const SkPoint*>(a), *reinterpret_cast<const SkPoint*>(b)));
}

extern "C" SK_C_API float SkPoint_cross(void* self, void* vec) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<float>(_self->cross(*reinterpret_cast<const SkPoint*>(vec)));
}

extern "C" SK_C_API float SkPoint_dot(void* self, void* vec) {
    auto* _self = reinterpret_cast<SkPoint*>(self);
    return static_cast<float>(_self->dot(*reinterpret_cast<const SkPoint*>(vec)));
}
