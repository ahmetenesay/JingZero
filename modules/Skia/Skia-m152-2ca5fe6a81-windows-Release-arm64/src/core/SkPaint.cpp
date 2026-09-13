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
#include "include/core/SkPaint.h"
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

extern "C" SK_C_API void SkPaint_reset(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->reset();
}

extern "C" SK_C_API bool SkPaint_isAntiAlias(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<bool>(_self->isAntiAlias());
}

extern "C" SK_C_API void SkPaint_setAntiAlias(void* self, bool aa) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setAntiAlias(aa);
}

extern "C" SK_C_API bool SkPaint_isDither(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<bool>(_self->isDither());
}

extern "C" SK_C_API void SkPaint_setDither(void* self, bool dither) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setDither(dither);
}

extern "C" SK_C_API int32_t SkPaint_getStyle(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<int32_t>(_self->getStyle());
}

extern "C" SK_C_API void SkPaint_setStyle(void* self, int32_t style) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setStyle(static_cast<SkPaint::Style>(style));
}

extern "C" SK_C_API void SkPaint_setStroke(void* self, bool arg0) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setStroke(arg0);
}

extern "C" SK_C_API uint32_t SkPaint_getColor(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<uint32_t>(_self->getColor());
}

extern "C" SK_C_API void* SkPaint_getColor4f(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return (void*)(new SkRGBA4f<kUnpremul_SkAlphaType>(_self->getColor4f()));
}

extern "C" SK_C_API void SkPaint_setColor(void* self, uint32_t color) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setColor(color);
}

extern "C" SK_C_API void SkPaint_setColor_2(void* self, void* color, void* colorSpace) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setColor(*reinterpret_cast<const SkRGBA4f<kUnpremul_SkAlphaType>*>(color), (SkColorSpace *)colorSpace);
}

extern "C" SK_C_API void SkPaint_setColor4f(void* self, void* color, void* colorSpace) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setColor4f(*reinterpret_cast<const SkRGBA4f<kUnpremul_SkAlphaType>*>(color), (SkColorSpace *)colorSpace);
}

extern "C" SK_C_API float SkPaint_getAlphaf(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<float>(_self->getAlphaf());
}

extern "C" SK_C_API uint8_t SkPaint_getAlpha(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<uint8_t>(_self->getAlpha());
}

extern "C" SK_C_API void SkPaint_setAlphaf(void* self, float a) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setAlphaf(a);
}

extern "C" SK_C_API void SkPaint_setAlpha(void* self, uint32_t a) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setAlpha(a);
}

extern "C" SK_C_API void SkPaint_setARGB(void* self, uint32_t a, uint32_t r, uint32_t g, uint32_t b) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setARGB(a, r, g, b);
}

extern "C" SK_C_API float SkPaint_getStrokeWidth(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<float>(_self->getStrokeWidth());
}

extern "C" SK_C_API void SkPaint_setStrokeWidth(void* self, float width) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setStrokeWidth(width);
}

extern "C" SK_C_API float SkPaint_getStrokeMiter(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<float>(_self->getStrokeMiter());
}

extern "C" SK_C_API void SkPaint_setStrokeMiter(void* self, float miterLimit) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setStrokeMiter(miterLimit);
}

extern "C" SK_C_API int32_t SkPaint_getStrokeCap(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<int32_t>(_self->getStrokeCap());
}

extern "C" SK_C_API void SkPaint_setStrokeCap(void* self, int32_t cap) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setStrokeCap(static_cast<SkPaint::Cap>(cap));
}

extern "C" SK_C_API int32_t SkPaint_getStrokeJoin(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<int32_t>(_self->getStrokeJoin());
}

extern "C" SK_C_API void SkPaint_setStrokeJoin(void* self, int32_t join) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setStrokeJoin(static_cast<SkPaint::Join>(join));
}

extern "C" SK_C_API void* SkPaint_getShader(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return (void*)(_self->getShader());
}

extern "C" SK_C_API void* SkPaint_getColorFilter(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return (void*)(_self->getColorFilter());
}

extern "C" SK_C_API int32_t SkPaint_getBlendMode_or(void* self, int32_t defaultMode) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<int32_t>(_self->getBlendMode_or(static_cast<SkBlendMode>(defaultMode)));
}

extern "C" SK_C_API bool SkPaint_isSrcOver(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<bool>(_self->isSrcOver());
}

extern "C" SK_C_API void SkPaint_setBlendMode(void* self, int32_t mode) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    _self->setBlendMode(static_cast<SkBlendMode>(mode));
}

extern "C" SK_C_API void* SkPaint_getBlender(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return (void*)(_self->getBlender());
}

extern "C" SK_C_API void* SkPaint_getPathEffect(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return (void*)(_self->getPathEffect());
}

extern "C" SK_C_API void* SkPaint_getMaskFilter(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return (void*)(_self->getMaskFilter());
}

extern "C" SK_C_API void* SkPaint_getImageFilter(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return (void*)(_self->getImageFilter());
}

extern "C" SK_C_API bool SkPaint_nothingToDraw(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<bool>(_self->nothingToDraw());
}

extern "C" SK_C_API bool SkPaint_canComputeFastBounds(void* self) {
    auto* _self = reinterpret_cast<SkPaint*>(self);
    return static_cast<bool>(_self->canComputeFastBounds());
}
