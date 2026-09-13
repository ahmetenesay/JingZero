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
#include "include/core/SkPathBuilder.h"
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

extern "C" SK_C_API int32_t SkPathBuilder_fillType(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return static_cast<int32_t>(_self->fillType());
}

extern "C" SK_C_API void* SkPathBuilder_computeBounds(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)(new SkRect(_self->computeBounds()));
}

extern "C" SK_C_API void* SkPathBuilder_snapshot(void* self, void* mx) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)(new SkPath(_self->snapshot((const SkMatrix *)mx)));
}

extern "C" SK_C_API void* SkPathBuilder_detach(void* self, void* mx) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)(new SkPath(_self->detach((const SkMatrix *)mx)));
}

extern "C" SK_C_API void* SkPathBuilder_setFillType(void* self, int32_t ft) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->setFillType(static_cast<SkPathFillType>(ft)));
}

extern "C" SK_C_API void* SkPathBuilder_setIsVolatile(void* self, bool isVolatile) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->setIsVolatile(isVolatile));
}

extern "C" SK_C_API void* SkPathBuilder_reset(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->reset());
}

extern "C" SK_C_API void* SkPathBuilder_moveTo(void* self, void* point) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->moveTo(*reinterpret_cast<SkPoint*>(point)));
}

extern "C" SK_C_API void* SkPathBuilder_moveTo_2(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->moveTo(x, y));
}

extern "C" SK_C_API void* SkPathBuilder_lineTo(void* self, void* pt) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->lineTo(*reinterpret_cast<SkPoint*>(pt)));
}

extern "C" SK_C_API void* SkPathBuilder_lineTo_2(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->lineTo(x, y));
}

extern "C" SK_C_API void* SkPathBuilder_quadTo(void* self, void* pt1, void* pt2) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->quadTo(*reinterpret_cast<SkPoint*>(pt1), *reinterpret_cast<SkPoint*>(pt2)));
}

extern "C" SK_C_API void* SkPathBuilder_quadTo_2(void* self, float x1, float y1, float x2, float y2) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->quadTo(x1, y1, x2, y2));
}

extern "C" SK_C_API void* SkPathBuilder_quadTo_3(void* self, void* pts) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->quadTo(reinterpret_cast<SkPoint*>(pts)));
}

extern "C" SK_C_API void* SkPathBuilder_conicTo(void* self, void* pt1, void* pt2, float w) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->conicTo(*reinterpret_cast<SkPoint*>(pt1), *reinterpret_cast<SkPoint*>(pt2), w));
}

extern "C" SK_C_API void* SkPathBuilder_conicTo_2(void* self, float x1, float y1, float x2, float y2, float w) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->conicTo(x1, y1, x2, y2, w));
}

extern "C" SK_C_API void* SkPathBuilder_conicTo_3(void* self, void* pts, float w) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->conicTo(reinterpret_cast<SkPoint*>(pts), w));
}

extern "C" SK_C_API void* SkPathBuilder_cubicTo(void* self, void* pt1, void* pt2, void* pt3) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->cubicTo(*reinterpret_cast<SkPoint*>(pt1), *reinterpret_cast<SkPoint*>(pt2), *reinterpret_cast<SkPoint*>(pt3)));
}

extern "C" SK_C_API void* SkPathBuilder_cubicTo_2(void* self, float x1, float y1, float x2, float y2, float x3, float y3) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->cubicTo(x1, y1, x2, y2, x3, y3));
}

extern "C" SK_C_API void* SkPathBuilder_cubicTo_3(void* self, void* pts) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->cubicTo(reinterpret_cast<SkPoint*>(pts)));
}

extern "C" SK_C_API void* SkPathBuilder_close(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->close());
}

extern "C" SK_C_API void* SkPathBuilder_rMoveTo(void* self, void* pt) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rMoveTo(*reinterpret_cast<SkPoint*>(pt)));
}

extern "C" SK_C_API void* SkPathBuilder_rMoveTo_2(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rMoveTo(dx, dy));
}

extern "C" SK_C_API void* SkPathBuilder_rLineTo(void* self, void* pt) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rLineTo(*reinterpret_cast<SkPoint*>(pt)));
}

extern "C" SK_C_API void* SkPathBuilder_rLineTo_2(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rLineTo(dx, dy));
}

extern "C" SK_C_API void* SkPathBuilder_rQuadTo(void* self, void* pt1, void* pt2) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rQuadTo(*reinterpret_cast<SkPoint*>(pt1), *reinterpret_cast<SkPoint*>(pt2)));
}

extern "C" SK_C_API void* SkPathBuilder_rQuadTo_2(void* self, float dx1, float dy1, float dx2, float dy2) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rQuadTo(dx1, dy1, dx2, dy2));
}

extern "C" SK_C_API void* SkPathBuilder_rConicTo(void* self, void* p1, void* p2, float w) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rConicTo(*reinterpret_cast<SkPoint*>(p1), *reinterpret_cast<SkPoint*>(p2), w));
}

extern "C" SK_C_API void* SkPathBuilder_rConicTo_2(void* self, float dx1, float dy1, float dx2, float dy2, float w) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rConicTo(dx1, dy1, dx2, dy2, w));
}

extern "C" SK_C_API void* SkPathBuilder_rCubicTo(void* self, void* pt1, void* pt2, void* pt3) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rCubicTo(*reinterpret_cast<SkPoint*>(pt1), *reinterpret_cast<SkPoint*>(pt2), *reinterpret_cast<SkPoint*>(pt3)));
}

extern "C" SK_C_API void* SkPathBuilder_rCubicTo_2(void* self, float dx1, float dy1, float dx2, float dy2, float dx3, float dy3) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rCubicTo(dx1, dy1, dx2, dy2, dx3, dy3));
}

extern "C" SK_C_API void* SkPathBuilder_rArcTo(void* self, void* r, float xAxisRotate, int32_t largeArc, int32_t sweep, void* dxdy) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->rArcTo(*reinterpret_cast<SkPoint*>(r), xAxisRotate, static_cast<SkPathBuilder::ArcSize>(largeArc), static_cast<SkPathDirection>(sweep), *reinterpret_cast<SkPoint*>(dxdy)));
}

extern "C" SK_C_API void* SkPathBuilder_arcTo(void* self, void* oval, float startAngleDeg, float sweepAngleDeg, bool forceMoveTo) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->arcTo(*reinterpret_cast<const SkRect*>(oval), startAngleDeg, sweepAngleDeg, forceMoveTo));
}

extern "C" SK_C_API void* SkPathBuilder_arcTo_2(void* self, void* p1, void* p2, float radius) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->arcTo(*reinterpret_cast<SkPoint*>(p1), *reinterpret_cast<SkPoint*>(p2), radius));
}

extern "C" SK_C_API void* SkPathBuilder_arcTo_3(void* self, void* r, float xAxisRotate, int32_t largeArc, int32_t sweep, void* xy) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->arcTo(*reinterpret_cast<SkPoint*>(r), xAxisRotate, static_cast<SkPathBuilder::ArcSize>(largeArc), static_cast<SkPathDirection>(sweep), *reinterpret_cast<SkPoint*>(xy)));
}

extern "C" SK_C_API void* SkPathBuilder_addArc(void* self, void* oval, float startAngleDeg, float sweepAngleDeg) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addArc(*reinterpret_cast<const SkRect*>(oval), startAngleDeg, sweepAngleDeg));
}

extern "C" SK_C_API void* SkPathBuilder_addLine(void* self, void* a, void* b) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addLine(*reinterpret_cast<SkPoint*>(a), *reinterpret_cast<SkPoint*>(b)));
}

extern "C" SK_C_API void* SkPathBuilder_addRect(void* self, void* arg0, int32_t arg1, uint32_t startIndex) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addRect(*reinterpret_cast<const SkRect*>(arg0), static_cast<SkPathDirection>(arg1), startIndex));
}

extern "C" SK_C_API void* SkPathBuilder_addRect_2(void* self, void* rect, int32_t dir) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addRect(*reinterpret_cast<const SkRect*>(rect), static_cast<SkPathDirection>(dir)));
}

extern "C" SK_C_API void* SkPathBuilder_addOval(void* self, void* arg0, int32_t arg1, uint32_t startIndex) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addOval(*reinterpret_cast<const SkRect*>(arg0), static_cast<SkPathDirection>(arg1), startIndex));
}

extern "C" SK_C_API void* SkPathBuilder_addRRect(void* self, void* rrect, int32_t arg1, uint32_t start) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addRRect(*reinterpret_cast<const SkRRect*>(rrect), static_cast<SkPathDirection>(arg1), start));
}

extern "C" SK_C_API void* SkPathBuilder_addRRect_2(void* self, void* rrect, int32_t dir) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addRRect(*reinterpret_cast<const SkRRect*>(rrect), static_cast<SkPathDirection>(dir)));
}

extern "C" SK_C_API void* SkPathBuilder_addOval_2(void* self, void* oval, int32_t dir) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addOval(*reinterpret_cast<const SkRect*>(oval), static_cast<SkPathDirection>(dir)));
}

extern "C" SK_C_API void* SkPathBuilder_addCircle(void* self, void* center, float radius, int32_t dir) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addCircle(*reinterpret_cast<SkPoint*>(center), radius, static_cast<SkPathDirection>(dir)));
}

extern "C" SK_C_API void* SkPathBuilder_addCircle_2(void* self, float x, float y, float radius, int32_t dir) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addCircle(x, y, radius, static_cast<SkPathDirection>(dir)));
}

extern "C" SK_C_API void* SkPathBuilder_addPath(void* self, void* src, float dx, float dy, int32_t mode) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addPath(*reinterpret_cast<const SkPath*>(src), dx, dy, static_cast<SkPath::AddPathMode>(mode)));
}

extern "C" SK_C_API void* SkPathBuilder_addPath_2(void* self, void* src, int32_t mode) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addPath(*reinterpret_cast<const SkPath*>(src), static_cast<SkPath::AddPathMode>(mode)));
}

extern "C" SK_C_API void* SkPathBuilder_addPath_3(void* self, void* src, void* matrix, int32_t mode) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->addPath(*reinterpret_cast<const SkPath*>(src), *reinterpret_cast<const SkMatrix*>(matrix), static_cast<SkPath::AddPathMode>(mode)));
}

extern "C" SK_C_API void SkPathBuilder_incReserve(void* self, int32_t extraPtCount, int32_t extraVerbCount, int32_t extraConicCount) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    _self->incReserve(extraPtCount, extraVerbCount, extraConicCount);
}

extern "C" SK_C_API void SkPathBuilder_incReserve_2(void* self, int32_t extraPtCount) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    _self->incReserve(extraPtCount);
}

extern "C" SK_C_API void* SkPathBuilder_offset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->offset(dx, dy));
}

extern "C" SK_C_API void* SkPathBuilder_transform(void* self, void* matrix) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->transform(*reinterpret_cast<const SkMatrix*>(matrix)));
}

extern "C" SK_C_API bool SkPathBuilder_isFinite(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return static_cast<bool>(_self->isFinite());
}

extern "C" SK_C_API void* SkPathBuilder_toggleInverseFillType(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)&(_self->toggleInverseFillType());
}

extern "C" SK_C_API bool SkPathBuilder_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API void SkPathBuilder_setPoint(void* self, uint64_t index, void* p) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    _self->setPoint(index, *reinterpret_cast<SkPoint*>(p));
}

extern "C" SK_C_API void SkPathBuilder_setLastPoint(void* self, void* p) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    _self->setLastPoint(*reinterpret_cast<SkPoint*>(p));
}

extern "C" SK_C_API void SkPathBuilder_setLastPt(void* self, void* pt) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    _self->setLastPt(*reinterpret_cast<SkPoint*>(pt));
}

extern "C" SK_C_API void SkPathBuilder_setLastPt_2(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    _self->setLastPt(x, y);
}

extern "C" SK_C_API int32_t SkPathBuilder_countPoints(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return static_cast<int32_t>(_self->countPoints());
}

extern "C" SK_C_API bool SkPathBuilder_isInverseFillType(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return static_cast<bool>(_self->isInverseFillType());
}

extern "C" SK_C_API void* SkPathBuilder_iter(void* self) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return (void*)(new SkPathIter(_self->iter()));
}

extern "C" SK_C_API bool SkPathBuilder_contains(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkPathBuilder*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<SkPoint*>(arg0)));
}
