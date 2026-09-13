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
#include "include/core/SkPath.h"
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

extern "C" SK_C_API void* SkPath_Rect(void* arg0, int32_t arg1, int32_t arg2, uint32_t startIndex) {
    return (void*)(new SkPath(SkPath::Rect(*reinterpret_cast<const SkRect*>(arg0), static_cast<SkPathFillType>(arg1), static_cast<SkPathDirection>(arg2), startIndex)));
}

extern "C" SK_C_API void* SkPath_Rect_2(void* r, int32_t direction, uint32_t startIndex) {
    return (void*)(new SkPath(SkPath::Rect(*reinterpret_cast<const SkRect*>(r), static_cast<SkPathDirection>(direction), startIndex)));
}

extern "C" SK_C_API void* SkPath_Oval(void* arg0, int32_t arg1) {
    return (void*)(new SkPath(SkPath::Oval(*reinterpret_cast<const SkRect*>(arg0), static_cast<SkPathDirection>(arg1))));
}

extern "C" SK_C_API void* SkPath_Oval_2(void* arg0, int32_t arg1, uint32_t startIndex) {
    return (void*)(new SkPath(SkPath::Oval(*reinterpret_cast<const SkRect*>(arg0), static_cast<SkPathDirection>(arg1), startIndex)));
}

extern "C" SK_C_API void* SkPath_Circle(float center_x, float center_y, float radius, int32_t dir) {
    return (void*)(new SkPath(SkPath::Circle(center_x, center_y, radius, static_cast<SkPathDirection>(dir))));
}

extern "C" SK_C_API void* SkPath_RRect(void* bounds, float rx, float ry, int32_t dir) {
    return (void*)(new SkPath(SkPath::RRect(*reinterpret_cast<const SkRect*>(bounds), rx, ry, static_cast<SkPathDirection>(dir))));
}

extern "C" SK_C_API void* SkPath_Line(void* a, void* b) {
    return (void*)(new SkPath(SkPath::Line(*reinterpret_cast<SkPoint*>(a), *reinterpret_cast<SkPoint*>(b))));
}

extern "C" SK_C_API void* SkPath_snapshot(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->snapshot()));
}

extern "C" SK_C_API bool SkPath_isInterpolatable(void* self, void* compare) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isInterpolatable(*reinterpret_cast<const SkPath*>(compare)));
}

extern "C" SK_C_API void* SkPath_makeInterpolate(void* self, void* ending, float weight) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->makeInterpolate(*reinterpret_cast<const SkPath*>(ending), weight)));
}

extern "C" SK_C_API bool SkPath_interpolate(void* self, void* ending, float weight, void* out) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->interpolate(*reinterpret_cast<const SkPath*>(ending), weight, (SkPath *)out));
}

extern "C" SK_C_API int32_t SkPath_getFillType(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<int32_t>(_self->getFillType());
}

extern "C" SK_C_API void* SkPath_makeFillType(void* self, int32_t newFillType) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->makeFillType(static_cast<SkPathFillType>(newFillType))));
}

extern "C" SK_C_API bool SkPath_isInverseFillType(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isInverseFillType());
}

extern "C" SK_C_API void* SkPath_makeToggleInverseFillType(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->makeToggleInverseFillType()));
}

extern "C" SK_C_API bool SkPath_isConvex(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isConvex());
}

extern "C" SK_C_API bool SkPath_isOval(void* self, void* bounds) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isOval((SkRect *)bounds));
}

extern "C" SK_C_API bool SkPath_isRRect(void* self, void* rrect) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isRRect((SkRRect *)rrect));
}

extern "C" SK_C_API bool SkPath_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API bool SkPath_isLastContourClosed(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isLastContourClosed());
}

extern "C" SK_C_API bool SkPath_isFinite(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isFinite());
}

extern "C" SK_C_API bool SkPath_isVolatile(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isVolatile());
}

extern "C" SK_C_API void* SkPath_makeIsVolatile(void* self, bool isVolatile) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->makeIsVolatile(isVolatile)));
}

extern "C" SK_C_API bool SkPath_IsLineDegenerate(void* p1, void* p2, bool exact) {
    return static_cast<bool>(SkPath::IsLineDegenerate(*reinterpret_cast<const SkPoint*>(p1), *reinterpret_cast<const SkPoint*>(p2), exact));
}

extern "C" SK_C_API bool SkPath_IsQuadDegenerate(void* p1, void* p2, void* p3, bool exact) {
    return static_cast<bool>(SkPath::IsQuadDegenerate(*reinterpret_cast<const SkPoint*>(p1), *reinterpret_cast<const SkPoint*>(p2), *reinterpret_cast<const SkPoint*>(p3), exact));
}

extern "C" SK_C_API bool SkPath_IsCubicDegenerate(void* p1, void* p2, void* p3, void* p4, bool exact) {
    return static_cast<bool>(SkPath::IsCubicDegenerate(*reinterpret_cast<const SkPoint*>(p1), *reinterpret_cast<const SkPoint*>(p2), *reinterpret_cast<const SkPoint*>(p3), *reinterpret_cast<const SkPoint*>(p4), exact));
}

extern "C" SK_C_API bool SkPath_isLine(void* self, void* line) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isLine(reinterpret_cast<SkPoint*>(line)));
}

extern "C" SK_C_API int32_t SkPath_countPoints(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<int32_t>(_self->countPoints());
}

extern "C" SK_C_API int32_t SkPath_countVerbs(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<int32_t>(_self->countVerbs());
}

extern "C" SK_C_API void* SkPath_getPoint(void* self, int32_t index) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPoint(_self->getPoint(index)));
}

extern "C" SK_C_API bool SkPath_getLastPt(void* self, void* lastPt) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->getLastPt((SkPoint *)lastPt));
}

extern "C" SK_C_API uint64_t SkPath_approximateBytesUsed(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<uint64_t>(_self->approximateBytesUsed());
}

extern "C" SK_C_API void* SkPath_getBounds(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)&(_self->getBounds());
}

extern "C" SK_C_API void* SkPath_computeTightBounds(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkRect(_self->computeTightBounds()));
}

extern "C" SK_C_API bool SkPath_conservativelyContainsRect(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->conservativelyContainsRect(*reinterpret_cast<const SkRect*>(rect)));
}

extern "C" SK_C_API int32_t SkPath_ConvertConicToQuads(void* p0, void* p1, void* p2, float w, void* pts, int32_t pow2) {
    return static_cast<int32_t>(SkPath::ConvertConicToQuads(*reinterpret_cast<const SkPoint*>(p0), *reinterpret_cast<const SkPoint*>(p1), *reinterpret_cast<const SkPoint*>(p2), w, reinterpret_cast<SkPoint*>(pts), pow2));
}

extern "C" SK_C_API bool SkPath_isRect(void* self, void* rect, void* isClosed, void* direction) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isRect((SkRect *)rect, (bool *)isClosed, (SkPathDirection *)direction));
}

extern "C" SK_C_API void* SkPath_makeTransform(void* self, void* matrix) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->makeTransform(*reinterpret_cast<const SkMatrix*>(matrix))));
}

extern "C" SK_C_API void* SkPath_makeOffset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->makeOffset(dx, dy)));
}

extern "C" SK_C_API void* SkPath_makeScale(void* self, float sx, float sy) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPath(_self->makeScale(sx, sy)));
}

extern "C" SK_C_API uint32_t SkPath_getSegmentMasks(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<uint32_t>(_self->getSegmentMasks());
}

extern "C" SK_C_API void* SkPath_setIsVolatile(void* self, bool isVolatile) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)&(_self->setIsVolatile(isVolatile));
}

extern "C" SK_C_API void SkPath_swap(void* self, void* other) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    _self->swap(*reinterpret_cast<SkPath*>(other));
}

extern "C" SK_C_API void SkPath_setFillType(void* self, int32_t ft) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    _self->setFillType(static_cast<SkPathFillType>(ft));
}

extern "C" SK_C_API void SkPath_toggleInverseFillType(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    _self->toggleInverseFillType();
}

extern "C" SK_C_API void* SkPath_reset(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)&(_self->reset());
}

extern "C" SK_C_API void* SkPath_iter(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return (void*)(new SkPathIter(_self->iter()));
}

extern "C" SK_C_API bool SkPath_contains(void* self, void* point) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<SkPoint*>(point)));
}

extern "C" SK_C_API bool SkPath_contains_2(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->contains(x, y));
}

extern "C" SK_C_API void SkPath_dumpHex(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    _self->dumpHex();
}

extern "C" SK_C_API uint64_t SkPath_writeToMemory(void* self, void* buffer) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<uint64_t>(_self->writeToMemory((void *)buffer));
}

extern "C" SK_C_API uint32_t SkPath_getGenerationID(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<uint32_t>(_self->getGenerationID());
}

extern "C" SK_C_API bool SkPath_isValid(void* self) {
    auto* _self = reinterpret_cast<SkPath*>(self);
    return static_cast<bool>(_self->isValid());
}
