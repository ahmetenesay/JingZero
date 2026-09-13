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
#include "include/core/SkStrokeRec.h"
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

extern "C" SK_C_API int32_t SkStrokeRec_getStyle(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<int32_t>(_self->getStyle());
}

extern "C" SK_C_API float SkStrokeRec_getWidth(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<float>(_self->getWidth());
}

extern "C" SK_C_API float SkStrokeRec_getMiter(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<float>(_self->getMiter());
}

extern "C" SK_C_API int32_t SkStrokeRec_getCap(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<int32_t>(_self->getCap());
}

extern "C" SK_C_API int32_t SkStrokeRec_getJoin(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<int32_t>(_self->getJoin());
}

extern "C" SK_C_API bool SkStrokeRec_isHairlineStyle(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<bool>(_self->isHairlineStyle());
}

extern "C" SK_C_API bool SkStrokeRec_isFillStyle(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<bool>(_self->isFillStyle());
}

extern "C" SK_C_API void SkStrokeRec_setFillStyle(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    _self->setFillStyle();
}

extern "C" SK_C_API void SkStrokeRec_setHairlineStyle(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    _self->setHairlineStyle();
}

extern "C" SK_C_API void SkStrokeRec_setStrokeStyle(void* self, float width, bool strokeAndFill) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    _self->setStrokeStyle(width, strokeAndFill);
}

extern "C" SK_C_API void SkStrokeRec_setStrokeParams(void* self, int32_t cap, int32_t join, float miterLimit) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    _self->setStrokeParams(static_cast<SkPaint::Cap>(cap), static_cast<SkPaint::Join>(join), miterLimit);
}

extern "C" SK_C_API float SkStrokeRec_getResScale(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<float>(_self->getResScale());
}

extern "C" SK_C_API void SkStrokeRec_setResScale(void* self, float rs) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    _self->setResScale(rs);
}

extern "C" SK_C_API bool SkStrokeRec_needToApply(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<bool>(_self->needToApply());
}

extern "C" SK_C_API void SkStrokeRec_applyToPaint(void* self, void* paint) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    _self->applyToPaint((SkPaint *)paint);
}

extern "C" SK_C_API float SkStrokeRec_getInflationRadius(void* self) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<float>(_self->getInflationRadius());
}

extern "C" SK_C_API float SkStrokeRec_GetInflationRadius(void* arg0, int32_t arg1) {
    return static_cast<float>(SkStrokeRec::GetInflationRadius(*reinterpret_cast<const SkPaint*>(arg0), static_cast<SkPaint::Style>(arg1)));
}

extern "C" SK_C_API float SkStrokeRec_GetInflationRadius_2(int32_t arg0, float miterLimit, int32_t arg2, float strokeWidth) {
    return static_cast<float>(SkStrokeRec::GetInflationRadius(static_cast<SkPaint::Join>(arg0), miterLimit, static_cast<SkPaint::Cap>(arg2), strokeWidth));
}

extern "C" SK_C_API bool SkStrokeRec_hasEqualEffect(void* self, void* other) {
    auto* _self = reinterpret_cast<SkStrokeRec*>(self);
    return static_cast<bool>(_self->hasEqualEffect(*reinterpret_cast<const SkStrokeRec*>(other)));
}
