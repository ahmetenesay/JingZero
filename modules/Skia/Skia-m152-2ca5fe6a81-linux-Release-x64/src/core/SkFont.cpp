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
#include "include/core/SkFont.h"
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

extern "C" SK_C_API bool SkFont_isForceAutoHinting(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<bool>(_self->isForceAutoHinting());
}

extern "C" SK_C_API bool SkFont_isEmbeddedBitmaps(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<bool>(_self->isEmbeddedBitmaps());
}

extern "C" SK_C_API bool SkFont_isSubpixel(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<bool>(_self->isSubpixel());
}

extern "C" SK_C_API bool SkFont_isLinearMetrics(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<bool>(_self->isLinearMetrics());
}

extern "C" SK_C_API bool SkFont_isEmbolden(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<bool>(_self->isEmbolden());
}

extern "C" SK_C_API bool SkFont_isBaselineSnap(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<bool>(_self->isBaselineSnap());
}

extern "C" SK_C_API void SkFont_setForceAutoHinting(void* self, bool forceAutoHinting) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setForceAutoHinting(forceAutoHinting);
}

extern "C" SK_C_API void SkFont_setEmbeddedBitmaps(void* self, bool embeddedBitmaps) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setEmbeddedBitmaps(embeddedBitmaps);
}

extern "C" SK_C_API void SkFont_setSubpixel(void* self, bool subpixel) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setSubpixel(subpixel);
}

extern "C" SK_C_API void SkFont_setLinearMetrics(void* self, bool linearMetrics) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setLinearMetrics(linearMetrics);
}

extern "C" SK_C_API void SkFont_setEmbolden(void* self, bool embolden) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setEmbolden(embolden);
}

extern "C" SK_C_API void SkFont_setBaselineSnap(void* self, bool baselineSnap) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setBaselineSnap(baselineSnap);
}

extern "C" SK_C_API int32_t SkFont_getEdging(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<int32_t>(_self->getEdging());
}

extern "C" SK_C_API void SkFont_setEdging(void* self, int32_t edging) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setEdging(static_cast<SkFont::Edging>(edging));
}

extern "C" SK_C_API void SkFont_setHinting(void* self, int32_t hintingLevel) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setHinting(static_cast<SkFontHinting>(hintingLevel));
}

extern "C" SK_C_API int32_t SkFont_getHinting(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<int32_t>(_self->getHinting());
}

extern "C" SK_C_API void* SkFont_makeWithSize(void* self, float size) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return (void*)(new SkFont(_self->makeWithSize(size)));
}

extern "C" SK_C_API void* SkFont_getTypeface(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return (void*)(_self->getTypeface());
}

extern "C" SK_C_API float SkFont_getSize(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->getSize());
}

extern "C" SK_C_API float SkFont_getScaleX(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->getScaleX());
}

extern "C" SK_C_API float SkFont_getSkewX(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->getSkewX());
}

extern "C" SK_C_API void* SkFont_refTypeface(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return (void*)(_self->refTypeface().release());
}

extern "C" SK_C_API void SkFont_setTypeface(void* self, void* tf) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setTypeface(sk_ref_sp(reinterpret_cast<SkTypeface*>(tf)));
}

extern "C" SK_C_API void SkFont_setSize(void* self, float textSize) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setSize(textSize);
}

extern "C" SK_C_API void SkFont_setScaleX(void* self, float scaleX) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setScaleX(scaleX);
}

extern "C" SK_C_API void SkFont_setSkewX(void* self, float skewX) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    _self->setSkewX(skewX);
}

extern "C" SK_C_API uint16_t SkFont_unicharToGlyph(void* self, int32_t uni) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<uint16_t>(_self->unicharToGlyph(uni));
}

extern "C" SK_C_API uint64_t SkFont_countText(void* self, void* text, uint64_t byteLength, int32_t encoding) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<uint64_t>(_self->countText((const void *)text, byteLength, static_cast<SkTextEncoding>(encoding)));
}

extern "C" SK_C_API float SkFont_measureText(void* self, void* text, uint64_t byteLength, int32_t encoding, void* bounds) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->measureText((const void *)text, byteLength, static_cast<SkTextEncoding>(encoding), (SkRect *)bounds));
}

extern "C" SK_C_API float SkFont_measureText_2(void* self, void* text, uint64_t byteLength, int32_t encoding, void* bounds, void* paint) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->measureText((const void *)text, byteLength, static_cast<SkTextEncoding>(encoding), (SkRect *)bounds, (const SkPaint *)paint));
}

extern "C" SK_C_API float SkFont_getWidth(void* self, uint16_t glyph) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->getWidth(glyph));
}

extern "C" SK_C_API void* SkFont_getBounds(void* self, uint16_t glyph, void* paint) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return (void*)(new SkRect(_self->getBounds(glyph, (const SkPaint *)paint)));
}

extern "C" SK_C_API float SkFont_getMetrics(void* self, void* metrics) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->getMetrics((SkFontMetrics *)metrics));
}

extern "C" SK_C_API float SkFont_getSpacing(void* self) {
    auto* _self = reinterpret_cast<SkFont*>(self);
    return static_cast<float>(_self->getSpacing());
}
