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
#include "include/core/SkRect.h"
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

extern "C" SK_C_API void* SkIRect_MakeEmpty() {
    return (void*)(new SkIRect(SkIRect::MakeEmpty()));
}

extern "C" SK_C_API void* SkIRect_MakeWH(int32_t w, int32_t h) {
    return (void*)(new SkIRect(SkIRect::MakeWH(w, h)));
}

extern "C" SK_C_API void* SkIRect_MakeSize(void* size) {
    return (void*)(new SkIRect(SkIRect::MakeSize(*reinterpret_cast<const SkISize*>(size))));
}

extern "C" SK_C_API void* SkIRect_MakePtSize(void* pt, void* size) {
    return (void*)(new SkIRect(SkIRect::MakePtSize(*reinterpret_cast<SkIPoint*>(pt), *reinterpret_cast<SkISize*>(size))));
}

extern "C" SK_C_API void* SkIRect_MakeLTRB(int32_t l, int32_t t, int32_t r, int32_t b) {
    return (void*)(new SkIRect(SkIRect::MakeLTRB(l, t, r, b)));
}

extern "C" SK_C_API void* SkIRect_MakeXYWH(int32_t x, int32_t y, int32_t w, int32_t h) {
    return (void*)(new SkIRect(SkIRect::MakeXYWH(x, y, w, h)));
}

extern "C" SK_C_API int32_t SkIRect_left(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->left());
}

extern "C" SK_C_API int32_t SkIRect_top(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->top());
}

extern "C" SK_C_API int32_t SkIRect_right(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->right());
}

extern "C" SK_C_API int32_t SkIRect_bottom(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->bottom());
}

extern "C" SK_C_API int32_t SkIRect_x(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->x());
}

extern "C" SK_C_API int32_t SkIRect_y(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->y());
}

extern "C" SK_C_API void* SkIRect_topLeft(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(new SkIPoint(_self->topLeft()));
}

extern "C" SK_C_API int32_t SkIRect_width(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkIRect_height(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API void* SkIRect_size(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(new SkISize(_self->size()));
}

extern "C" SK_C_API int64_t SkIRect_width64(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int64_t>(_self->width64());
}

extern "C" SK_C_API int64_t SkIRect_height64(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<int64_t>(_self->height64());
}

extern "C" SK_C_API bool SkIRect_isEmpty64(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->isEmpty64());
}

extern "C" SK_C_API bool SkIRect_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API void SkIRect_setEmpty(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->setEmpty();
}

extern "C" SK_C_API void SkIRect_setLTRB(void* self, int32_t left, int32_t top, int32_t right, int32_t bottom) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->setLTRB(left, top, right, bottom);
}

extern "C" SK_C_API void SkIRect_setXYWH(void* self, int32_t x, int32_t y, int32_t width, int32_t height) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->setXYWH(x, y, width, height);
}

extern "C" SK_C_API void SkIRect_setWH(void* self, int32_t width, int32_t height) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->setWH(width, height);
}

extern "C" SK_C_API void SkIRect_setSize(void* self, void* size) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->setSize(*reinterpret_cast<SkISize*>(size));
}

extern "C" SK_C_API void* SkIRect_makeOffset(void* self, int32_t dx, int32_t dy) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(new SkIRect(_self->makeOffset(dx, dy)));
}

extern "C" SK_C_API void* SkIRect_makeOffset_2(void* self, void* offset) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(new SkIRect(_self->makeOffset(*reinterpret_cast<SkIPoint*>(offset))));
}

extern "C" SK_C_API void* SkIRect_makeInset(void* self, int32_t dx, int32_t dy) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(new SkIRect(_self->makeInset(dx, dy)));
}

extern "C" SK_C_API void* SkIRect_makeOutset(void* self, int32_t dx, int32_t dy) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(new SkIRect(_self->makeOutset(dx, dy)));
}

extern "C" SK_C_API void SkIRect_offset(void* self, int32_t dx, int32_t dy) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->offset(dx, dy);
}

extern "C" SK_C_API void SkIRect_offset_2(void* self, void* delta) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->offset(*reinterpret_cast<const SkIPoint*>(delta));
}

extern "C" SK_C_API void SkIRect_offsetTo(void* self, int32_t newX, int32_t newY) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->offsetTo(newX, newY);
}

extern "C" SK_C_API void SkIRect_inset(void* self, int32_t dx, int32_t dy) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->inset(dx, dy);
}

extern "C" SK_C_API void SkIRect_outset(void* self, int32_t dx, int32_t dy) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->outset(dx, dy);
}

extern "C" SK_C_API void SkIRect_adjust(void* self, int32_t dL, int32_t dT, int32_t dR, int32_t dB) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->adjust(dL, dT, dR, dB);
}

extern "C" SK_C_API bool SkIRect_contains(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->contains(x, y));
}

extern "C" SK_C_API bool SkIRect_contains_2(void* self, void* r) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkIRect*>(r)));
}

extern "C" SK_C_API bool SkIRect_contains_3(void* self, void* r) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkRect*>(r)));
}

extern "C" SK_C_API bool SkIRect_containsNoEmptyCheck(void* self, void* r) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->containsNoEmptyCheck(*reinterpret_cast<const SkIRect*>(r)));
}

extern "C" SK_C_API bool SkIRect_intersect(void* self, void* r) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->intersect(*reinterpret_cast<const SkIRect*>(r)));
}

extern "C" SK_C_API bool SkIRect_intersect_2(void* self, void* a, void* b) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return static_cast<bool>(_self->intersect(*reinterpret_cast<const SkIRect*>(a), *reinterpret_cast<const SkIRect*>(b)));
}

extern "C" SK_C_API bool SkIRect_Intersects(void* a, void* b) {
    return static_cast<bool>(SkIRect::Intersects(*reinterpret_cast<const SkIRect*>(a), *reinterpret_cast<const SkIRect*>(b)));
}

extern "C" SK_C_API void SkIRect_join(void* self, void* r) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->join(*reinterpret_cast<const SkIRect*>(r));
}

extern "C" SK_C_API void SkIRect_sort(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    _self->sort();
}

extern "C" SK_C_API void* SkIRect_makeSorted(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(new SkIRect(_self->makeSorted()));
}

extern "C" SK_C_API void* SkIRect_asInt32s(void* self) {
    auto* _self = reinterpret_cast<SkIRect*>(self);
    return (void*)(_self->asInt32s());
}

extern "C" SK_C_API void* SkRect_MakeEmpty() {
    return (void*)(new SkRect(SkRect::MakeEmpty()));
}

extern "C" SK_C_API void* SkRect_MakeWH(float w, float h) {
    return (void*)(new SkRect(SkRect::MakeWH(w, h)));
}

extern "C" SK_C_API void* SkRect_MakeIWH(int32_t w, int32_t h) {
    return (void*)(new SkRect(SkRect::MakeIWH(w, h)));
}

extern "C" SK_C_API void* SkRect_MakeSize(void* size) {
    return (void*)(new SkRect(SkRect::MakeSize(*reinterpret_cast<const SkSize*>(size))));
}

extern "C" SK_C_API void* SkRect_MakeLTRB(float l, float t, float r, float b) {
    return (void*)(new SkRect(SkRect::MakeLTRB(l, t, r, b)));
}

extern "C" SK_C_API void* SkRect_MakeXYWH(float x, float y, float w, float h) {
    return (void*)(new SkRect(SkRect::MakeXYWH(x, y, w, h)));
}

extern "C" SK_C_API void* SkRect_Make(void* size) {
    return (void*)(new SkRect(SkRect::Make(*reinterpret_cast<const SkISize*>(size))));
}

extern "C" SK_C_API void* SkRect_Make_2(void* irect) {
    return (void*)(new SkRect(SkRect::Make(*reinterpret_cast<const SkIRect*>(irect))));
}

extern "C" SK_C_API bool SkRect_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API bool SkRect_isSorted(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->isSorted());
}

extern "C" SK_C_API bool SkRect_isFinite(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->isFinite());
}

extern "C" SK_C_API float SkRect_x(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->x());
}

extern "C" SK_C_API float SkRect_y(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->y());
}

extern "C" SK_C_API float SkRect_left(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->left());
}

extern "C" SK_C_API float SkRect_top(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->top());
}

extern "C" SK_C_API float SkRect_right(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->right());
}

extern "C" SK_C_API float SkRect_bottom(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->bottom());
}

extern "C" SK_C_API float SkRect_width(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->width());
}

extern "C" SK_C_API float SkRect_height(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->height());
}

extern "C" SK_C_API float SkRect_centerX(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->centerX());
}

extern "C" SK_C_API float SkRect_centerY(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<float>(_self->centerY());
}

extern "C" SK_C_API void* SkRect_center(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkPoint(_self->center()));
}

extern "C" SK_C_API void* SkRect_TL(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkPoint(_self->TL()));
}

extern "C" SK_C_API void* SkRect_TR(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkPoint(_self->TR()));
}

extern "C" SK_C_API void* SkRect_BL(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkPoint(_self->BL()));
}

extern "C" SK_C_API void* SkRect_BR(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkPoint(_self->BR()));
}

extern "C" SK_C_API void SkRect_toQuad(void* self, void* quad) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->toQuad(reinterpret_cast<SkPoint*>(quad));
}

extern "C" SK_C_API void SkRect_setEmpty(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->setEmpty();
}

extern "C" SK_C_API void SkRect_set(void* self, void* src) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->set(*reinterpret_cast<const SkIRect*>(src));
}

extern "C" SK_C_API void SkRect_setLTRB(void* self, float left, float top, float right, float bottom) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->setLTRB(left, top, right, bottom);
}

extern "C" SK_C_API void SkRect_set_2(void* self, void* p0, void* p1) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->set(*reinterpret_cast<const SkPoint*>(p0), *reinterpret_cast<const SkPoint*>(p1));
}

extern "C" SK_C_API void SkRect_setXYWH(void* self, float x, float y, float width, float height) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->setXYWH(x, y, width, height);
}

extern "C" SK_C_API void SkRect_setWH(void* self, float width, float height) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->setWH(width, height);
}

extern "C" SK_C_API void SkRect_setIWH(void* self, int32_t width, int32_t height) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->setIWH(width, height);
}

extern "C" SK_C_API void* SkRect_makeOffset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkRect(_self->makeOffset(dx, dy)));
}

extern "C" SK_C_API void* SkRect_makeOffset_2(void* self, void* v) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkRect(_self->makeOffset(*reinterpret_cast<SkPoint*>(v))));
}

extern "C" SK_C_API void* SkRect_makeInset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkRect(_self->makeInset(dx, dy)));
}

extern "C" SK_C_API void* SkRect_makeOutset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkRect(_self->makeOutset(dx, dy)));
}

extern "C" SK_C_API void SkRect_offset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->offset(dx, dy);
}

extern "C" SK_C_API void SkRect_offset_2(void* self, void* delta) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->offset(*reinterpret_cast<const SkPoint*>(delta));
}

extern "C" SK_C_API void SkRect_offsetTo(void* self, float newX, float newY) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->offsetTo(newX, newY);
}

extern "C" SK_C_API void SkRect_inset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->inset(dx, dy);
}

extern "C" SK_C_API void SkRect_outset(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->outset(dx, dy);
}

extern "C" SK_C_API bool SkRect_intersect(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->intersect(*reinterpret_cast<const SkRect*>(r)));
}

extern "C" SK_C_API bool SkRect_intersect_2(void* self, void* a, void* b) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->intersect(*reinterpret_cast<const SkRect*>(a), *reinterpret_cast<const SkRect*>(b)));
}

extern "C" SK_C_API bool SkRect_intersects(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->intersects(*reinterpret_cast<const SkRect*>(r)));
}

extern "C" SK_C_API bool SkRect_Intersects(void* a, void* b) {
    return static_cast<bool>(SkRect::Intersects(*reinterpret_cast<const SkRect*>(a), *reinterpret_cast<const SkRect*>(b)));
}

extern "C" SK_C_API void SkRect_join(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->join(*reinterpret_cast<const SkRect*>(r));
}

extern "C" SK_C_API void SkRect_joinNonEmptyArg(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->joinNonEmptyArg(*reinterpret_cast<const SkRect*>(r));
}

extern "C" SK_C_API void SkRect_joinPossiblyEmptyRect(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->joinPossiblyEmptyRect(*reinterpret_cast<const SkRect*>(r));
}

extern "C" SK_C_API bool SkRect_contains(void* self, float x, float y) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->contains(x, y));
}

extern "C" SK_C_API bool SkRect_contains_2(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkRect*>(r)));
}

extern "C" SK_C_API bool SkRect_contains_3(void* self, void* r) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return static_cast<bool>(_self->contains(*reinterpret_cast<const SkIRect*>(r)));
}

extern "C" SK_C_API void SkRect_round(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->round((SkIRect *)dst);
}

extern "C" SK_C_API void SkRect_roundOut(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->roundOut((SkIRect *)dst);
}

extern "C" SK_C_API void SkRect_roundOut_2(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->roundOut((SkRect *)dst);
}

extern "C" SK_C_API void SkRect_roundIn(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->roundIn((SkIRect *)dst);
}

extern "C" SK_C_API void* SkRect_round_2(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkIRect(_self->round()));
}

extern "C" SK_C_API void* SkRect_roundOut_3(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkIRect(_self->roundOut()));
}

extern "C" SK_C_API void* SkRect_roundIn_2(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkIRect(_self->roundIn()));
}

extern "C" SK_C_API void SkRect_sort(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->sort();
}

extern "C" SK_C_API void* SkRect_makeSorted(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(new SkRect(_self->makeSorted()));
}

extern "C" SK_C_API void* SkRect_asScalars(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    return (void*)(_self->asScalars());
}

extern "C" SK_C_API void SkRect_dumpHex(void* self) {
    auto* _self = reinterpret_cast<SkRect*>(self);
    _self->dumpHex();
}
