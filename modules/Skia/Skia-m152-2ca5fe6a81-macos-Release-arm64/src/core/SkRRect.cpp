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
#include "include/core/SkRRect.h"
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

extern "C" SK_C_API int32_t SkRRect_getType(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<int32_t>(_self->getType());
}

extern "C" SK_C_API int32_t SkRRect_type(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<int32_t>(_self->type());
}

extern "C" SK_C_API bool SkRRect_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API bool SkRRect_isRect(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->isRect());
}

extern "C" SK_C_API bool SkRRect_isOval(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->isOval());
}

extern "C" SK_C_API bool SkRRect_isSimple(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->isSimple());
}

extern "C" SK_C_API bool SkRRect_isNinePatch(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->isNinePatch());
}

extern "C" SK_C_API bool SkRRect_isComplex(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->isComplex());
}

extern "C" SK_C_API float SkRRect_width(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<float>(_self->width());
}

extern "C" SK_C_API float SkRRect_height(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<float>(_self->height());
}

extern "C" SK_C_API void* SkRRect_getSimpleRadii(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return (void*)(new SkPoint(_self->getSimpleRadii()));
}

extern "C" SK_C_API void SkRRect_setEmpty(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->setEmpty();
}

extern "C" SK_C_API void SkRRect_setRect(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->setRect(*reinterpret_cast<const SkRect*>(rect));
}

extern "C" SK_C_API void* SkRRect_MakeEmpty() {
    return (void*)(new SkRRect(SkRRect::MakeEmpty()));
}

extern "C" SK_C_API void* SkRRect_MakeRect(void* r) {
    return (void*)(new SkRRect(SkRRect::MakeRect(*reinterpret_cast<const SkRect*>(r))));
}

extern "C" SK_C_API void* SkRRect_MakeOval(void* oval) {
    return (void*)(new SkRRect(SkRRect::MakeOval(*reinterpret_cast<const SkRect*>(oval))));
}

extern "C" SK_C_API void* SkRRect_MakeRectXY(void* rect, float xRad, float yRad) {
    return (void*)(new SkRRect(SkRRect::MakeRectXY(*reinterpret_cast<const SkRect*>(rect), xRad, yRad)));
}

extern "C" SK_C_API void* SkRRect_MakeRectRadii(void* rect, void* radii) {
    return (void*)(new SkRRect(SkRRect::MakeRectRadii(*reinterpret_cast<const SkRect*>(rect), reinterpret_cast<SkPoint*>(radii))));
}

extern "C" SK_C_API void SkRRect_setOval(void* self, void* oval) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->setOval(*reinterpret_cast<const SkRect*>(oval));
}

extern "C" SK_C_API void SkRRect_setRectXY(void* self, void* rect, float xRad, float yRad) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->setRectXY(*reinterpret_cast<const SkRect*>(rect), xRad, yRad);
}

extern "C" SK_C_API void SkRRect_setNinePatch(void* self, void* rect, float leftRad, float topRad, float rightRad, float bottomRad) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->setNinePatch(*reinterpret_cast<const SkRect*>(rect), leftRad, topRad, rightRad, bottomRad);
}

extern "C" SK_C_API void SkRRect_setRectRadii(void* self, void* rect, void* radii) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->setRectRadii(*reinterpret_cast<const SkRect*>(rect), reinterpret_cast<SkPoint*>(radii));
}

extern "C" SK_C_API void* SkRRect_rect(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return (void*)&(_self->rect());
}

extern "C" SK_C_API void* SkRRect_radii(void* self, int32_t corner) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return (void*)(new SkPoint(_self->radii(static_cast<SkRRect::Corner>(corner))));
}

extern "C" SK_C_API void* SkRRect_getBounds(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return (void*)&(_self->getBounds());
}

extern "C" SK_C_API void SkRRect_inset(void* self, float dx, float dy, void* dst) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->inset(dx, dy, (SkRRect *)dst);
}

extern "C" SK_C_API void SkRRect_inset_2(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->inset(dx, dy);
}

extern "C" SK_C_API void SkRRect_outset(void* self, float dx, float dy, void* dst) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->outset(dx, dy, (SkRRect *)dst);
}

extern "C" SK_C_API void SkRRect_outset_2(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->outset(dx, dy);
}

extern "C" SK_C_API void SkRRect_offset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->offset(dx, dy);
}

extern "C" SK_C_API void* SkRRect_makeOffset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return (void*)(new SkRRect(_self->makeOffset(dx, dy)));
}

extern "C" SK_C_API bool SkRRect_contains(void* self, void* point) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkPoint*>(point)));
}

extern "C" SK_C_API bool SkRRect_contains_2(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkRect*>(rect)));
}

extern "C" SK_C_API bool SkRRect_isValid(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<bool>(_self->isValid());
}

extern "C" SK_C_API uint64_t SkRRect_writeToMemory(void* self, void* buffer) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<uint64_t>(_self->writeToMemory((void *)buffer));
}

extern "C" SK_C_API uint64_t SkRRect_readFromMemory(void* self, void* buffer, uint64_t length) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    return static_cast<uint64_t>(_self->readFromMemory((const void *)buffer, length));
}

extern "C" SK_C_API void SkRRect_dumpHex(void* self) {
    auto* _self = reinterpret_cast<SkRRect*>(self);
    _self->dumpHex();
}
