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
#include "include/core/SkSize.h"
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

extern "C" SK_C_API void* SkISize_Make(int32_t w, int32_t h) {
    return (void*)(new SkISize(SkISize::Make(w, h)));
}

extern "C" SK_C_API void* SkISize_MakeEmpty() {
    return (void*)(new SkISize(SkISize::MakeEmpty()));
}

extern "C" SK_C_API void SkISize_set(void* self, int32_t w, int32_t h) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    _self->set(w, h);
}

extern "C" SK_C_API bool SkISize_isZero(void* self) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    return static_cast<bool>(_self->isZero());
}

extern "C" SK_C_API bool SkISize_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API void SkISize_setEmpty(void* self) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    _self->setEmpty();
}

extern "C" SK_C_API int32_t SkISize_width(void* self) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkISize_height(void* self) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API int64_t SkISize_area(void* self) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    return static_cast<int64_t>(_self->area());
}

extern "C" SK_C_API bool SkISize_equals(void* self, int32_t w, int32_t h) {
    auto* _self = reinterpret_cast<SkISize*>(self);
    return static_cast<bool>(_self->equals(w, h));
}

extern "C" SK_C_API void* SkSize_Make(float w, float h) {
    return (void*)(new SkSize(SkSize::Make(w, h)));
}

extern "C" SK_C_API void* SkSize_Make_2(void* src) {
    return (void*)(new SkSize(SkSize::Make(*reinterpret_cast<const SkISize*>(src))));
}

extern "C" SK_C_API void* SkSize_MakeEmpty() {
    return (void*)(new SkSize(SkSize::MakeEmpty()));
}

extern "C" SK_C_API void SkSize_set(void* self, float w, float h) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    _self->set(w, h);
}

extern "C" SK_C_API bool SkSize_isZero(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return static_cast<bool>(_self->isZero());
}

extern "C" SK_C_API bool SkSize_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API void SkSize_setEmpty(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    _self->setEmpty();
}

extern "C" SK_C_API float SkSize_width(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return static_cast<float>(_self->width());
}

extern "C" SK_C_API float SkSize_height(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return static_cast<float>(_self->height());
}

extern "C" SK_C_API bool SkSize_equals(void* self, float w, float h) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return static_cast<bool>(_self->equals(w, h));
}

extern "C" SK_C_API void* SkSize_toRound(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return (void*)(new SkISize(_self->toRound()));
}

extern "C" SK_C_API void* SkSize_toCeil(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return (void*)(new SkISize(_self->toCeil()));
}

extern "C" SK_C_API void* SkSize_toFloor(void* self) {
    auto* _self = reinterpret_cast<SkSize*>(self);
    return (void*)(new SkISize(_self->toFloor()));
}
