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
#include "include/core/SkRegion.h"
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

extern "C" SK_C_API bool SkRegion_set(void* self, void* src) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->set(*reinterpret_cast<const SkRegion*>(src)));
}

extern "C" SK_C_API void SkRegion_swap(void* self, void* other) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    _self->swap(*reinterpret_cast<SkRegion*>(other));
}

extern "C" SK_C_API bool SkRegion_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API bool SkRegion_isRect(void* self) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->isRect());
}

extern "C" SK_C_API bool SkRegion_isComplex(void* self) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->isComplex());
}

extern "C" SK_C_API void* SkRegion_getBounds(void* self) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return (void*)&(_self->getBounds());
}

extern "C" SK_C_API int32_t SkRegion_computeRegionComplexity(void* self) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<int32_t>(_self->computeRegionComplexity());
}

extern "C" SK_C_API bool SkRegion_addBoundaryPath(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->addBoundaryPath((SkPathBuilder *)arg0));
}

extern "C" SK_C_API void* SkRegion_getBoundaryPath(void* self) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return (void*)(new SkPath(_self->getBoundaryPath()));
}

extern "C" SK_C_API bool SkRegion_setEmpty(void* self) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->setEmpty());
}

extern "C" SK_C_API bool SkRegion_setRect(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->setRect(*reinterpret_cast<const SkIRect*>(rect)));
}

extern "C" SK_C_API bool SkRegion_setRects(void* self, void* rects, int32_t count) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->setRects(reinterpret_cast<SkIRect*>(rects), count));
}

extern "C" SK_C_API bool SkRegion_setRegion(void* self, void* region) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->setRegion(*reinterpret_cast<const SkRegion*>(region)));
}

extern "C" SK_C_API bool SkRegion_setPath(void* self, void* path, void* clip) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->setPath(*reinterpret_cast<const SkPath*>(path), *reinterpret_cast<const SkRegion*>(clip)));
}

extern "C" SK_C_API bool SkRegion_intersects(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->intersects(*reinterpret_cast<const SkIRect*>(rect)));
}

extern "C" SK_C_API bool SkRegion_intersects_2(void* self, void* other) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->intersects(*reinterpret_cast<const SkRegion*>(other)));
}

extern "C" SK_C_API bool SkRegion_contains(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->contains(x, y));
}

extern "C" SK_C_API bool SkRegion_contains_2(void* self, void* other) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkIRect*>(other)));
}

extern "C" SK_C_API bool SkRegion_contains_3(void* self, void* other) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkRegion*>(other)));
}

extern "C" SK_C_API bool SkRegion_quickContains(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->quickContains(*reinterpret_cast<const SkIRect*>(r)));
}

extern "C" SK_C_API bool SkRegion_quickReject(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->quickReject(*reinterpret_cast<const SkIRect*>(rect)));
}

extern "C" SK_C_API bool SkRegion_quickReject_2(void* self, void* rgn) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->quickReject(*reinterpret_cast<const SkRegion*>(rgn)));
}

extern "C" SK_C_API void SkRegion_translate(void* self, int32_t dx, int32_t dy) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    _self->translate(dx, dy);
}

extern "C" SK_C_API void SkRegion_translate_2(void* self, int32_t dx, int32_t dy, void* dst) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    _self->translate(dx, dy, (SkRegion *)dst);
}

extern "C" SK_C_API bool SkRegion_op(void* self, void* rect, int32_t op) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->op(*reinterpret_cast<const SkIRect*>(rect), static_cast<SkRegion::Op>(op)));
}

extern "C" SK_C_API bool SkRegion_op_2(void* self, void* rgn, int32_t op) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->op(*reinterpret_cast<const SkRegion*>(rgn), static_cast<SkRegion::Op>(op)));
}

extern "C" SK_C_API bool SkRegion_op_3(void* self, void* rect, void* rgn, int32_t op) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->op(*reinterpret_cast<const SkIRect*>(rect), *reinterpret_cast<const SkRegion*>(rgn), static_cast<SkRegion::Op>(op)));
}

extern "C" SK_C_API bool SkRegion_op_4(void* self, void* rgn, void* rect, int32_t op) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->op(*reinterpret_cast<const SkRegion*>(rgn), *reinterpret_cast<const SkIRect*>(rect), static_cast<SkRegion::Op>(op)));
}

extern "C" SK_C_API bool SkRegion_op_5(void* self, void* rgna, void* rgnb, int32_t op) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<bool>(_self->op(*reinterpret_cast<const SkRegion*>(rgna), *reinterpret_cast<const SkRegion*>(rgnb), static_cast<SkRegion::Op>(op)));
}

extern "C" SK_C_API uint64_t SkRegion_writeToMemory(void* self, void* buffer) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<uint64_t>(_self->writeToMemory((void *)buffer));
}

extern "C" SK_C_API uint64_t SkRegion_readFromMemory(void* self, void* buffer, uint64_t length) {
    auto* _self = reinterpret_cast<SkRegion*>(self);
    return static_cast<uint64_t>(_self->readFromMemory((const void *)buffer, length));
}
