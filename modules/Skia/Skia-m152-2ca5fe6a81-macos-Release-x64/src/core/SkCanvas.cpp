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
#include "include/core/SkCanvas.h"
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

extern "C" SK_C_API void* SkCanvas_imageInfo(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkImageInfo(_self->imageInfo()));
}

extern "C" SK_C_API bool SkCanvas_getProps(void* self, void* props) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->getProps((SkSurfaceProps *)props));
}

extern "C" SK_C_API void* SkCanvas_getBaseProps(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkSurfaceProps(_self->getBaseProps()));
}

extern "C" SK_C_API void* SkCanvas_getTopProps(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkSurfaceProps(_self->getTopProps()));
}

extern "C" SK_C_API void* SkCanvas_getBaseLayerSize(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkISize(_self->getBaseLayerSize()));
}

extern "C" SK_C_API void* SkCanvas_recordingContext(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(_self->recordingContext());
}

extern "C" SK_C_API void* SkCanvas_recorder(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(_self->recorder());
}

extern "C" SK_C_API void* SkCanvas_baseRecorder(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(_self->baseRecorder());
}

extern "C" SK_C_API void* SkCanvas_getSurface(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(_self->getSurface());
}

extern "C" SK_C_API void* SkCanvas_accessTopLayerPixels(void* self, void* info, void* rowBytes, void* origin) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(_self->accessTopLayerPixels((SkImageInfo *)info, (size_t *)rowBytes, (SkIPoint *)origin));
}

extern "C" SK_C_API void* SkCanvas_accessTopRasterHandle(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(_self->accessTopRasterHandle());
}

extern "C" SK_C_API bool SkCanvas_peekPixels(void* self, void* pixmap) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->peekPixels((SkPixmap *)pixmap));
}

extern "C" SK_C_API bool SkCanvas_readPixels(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dstPixels, dstRowBytes, srcX, srcY));
}

extern "C" SK_C_API bool SkCanvas_writePixels(void* self, void* info, void* pixels, uint64_t rowBytes, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->writePixels(*reinterpret_cast<const SkImageInfo*>(info), (const void *)pixels, rowBytes, x, y));
}

extern "C" SK_C_API int32_t SkCanvas_save(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<int32_t>(_self->save());
}

extern "C" SK_C_API int32_t SkCanvas_saveLayer(void* self, void* bounds, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<int32_t>(_self->saveLayer((const SkRect *)bounds, (const SkPaint *)paint));
}

extern "C" SK_C_API int32_t SkCanvas_saveLayer_2(void* self, void* bounds, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<int32_t>(_self->saveLayer(*reinterpret_cast<const SkRect*>(bounds), (const SkPaint *)paint));
}

extern "C" SK_C_API int32_t SkCanvas_saveLayerAlphaf(void* self, void* bounds, float alpha) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<int32_t>(_self->saveLayerAlphaf((const SkRect *)bounds, alpha));
}

extern "C" SK_C_API int32_t SkCanvas_saveLayerAlpha(void* self, void* bounds, uint32_t alpha) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<int32_t>(_self->saveLayerAlpha((const SkRect *)bounds, alpha));
}

extern "C" SK_C_API int32_t SkCanvas_saveLayer_3(void* self, void* layerRec) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<int32_t>(_self->saveLayer(*reinterpret_cast<const SkCanvas::SaveLayerRec*>(layerRec)));
}

extern "C" SK_C_API void SkCanvas_restore(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->restore();
}

extern "C" SK_C_API int32_t SkCanvas_getSaveCount(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<int32_t>(_self->getSaveCount());
}

extern "C" SK_C_API void SkCanvas_restoreToCount(void* self, int32_t saveCount) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->restoreToCount(saveCount);
}

extern "C" SK_C_API void SkCanvas_translate(void* self, float dx, float dy) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->translate(dx, dy);
}

extern "C" SK_C_API void SkCanvas_scale(void* self, float sx, float sy) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->scale(sx, sy);
}

extern "C" SK_C_API void SkCanvas_rotate(void* self, float degrees) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->rotate(degrees);
}

extern "C" SK_C_API void SkCanvas_rotate_2(void* self, float degrees, float px, float py) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->rotate(degrees, px, py);
}

extern "C" SK_C_API void SkCanvas_skew(void* self, float sx, float sy) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->skew(sx, sy);
}

extern "C" SK_C_API void SkCanvas_concat(void* self, void* matrix) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->concat(*reinterpret_cast<const SkMatrix*>(matrix));
}

extern "C" SK_C_API void SkCanvas_concat_2(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->concat(*reinterpret_cast<const SkM44*>(arg0));
}

extern "C" SK_C_API void SkCanvas_setMatrix(void* self, void* matrix) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->setMatrix(*reinterpret_cast<const SkM44*>(matrix));
}

extern "C" SK_C_API void SkCanvas_setMatrix_2(void* self, void* matrix) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->setMatrix(*reinterpret_cast<const SkMatrix*>(matrix));
}

extern "C" SK_C_API void SkCanvas_resetMatrix(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->resetMatrix();
}

extern "C" SK_C_API void SkCanvas_clipRect(void* self, void* rect, int32_t op, bool doAntiAlias) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->clipRect(*reinterpret_cast<const SkRect*>(rect), static_cast<SkClipOp>(op), doAntiAlias);
}

extern "C" SK_C_API void SkCanvas_clipRect_2(void* self, void* rect, int32_t op) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->clipRect(*reinterpret_cast<const SkRect*>(rect), static_cast<SkClipOp>(op));
}

extern "C" SK_C_API void SkCanvas_clipRect_3(void* self, void* rect, bool doAntiAlias) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->clipRect(*reinterpret_cast<const SkRect*>(rect), doAntiAlias);
}

extern "C" SK_C_API void SkCanvas_clipIRect(void* self, void* irect, int32_t op) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->clipIRect(*reinterpret_cast<const SkIRect*>(irect), static_cast<SkClipOp>(op));
}

extern "C" SK_C_API void SkCanvas_androidFramework_setDeviceClipRestriction(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->androidFramework_setDeviceClipRestriction(*reinterpret_cast<const SkIRect*>(rect));
}

extern "C" SK_C_API bool SkCanvas_quickReject(void* self, void* rect) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->quickReject(*reinterpret_cast<const SkRect*>(rect)));
}

extern "C" SK_C_API void* SkCanvas_getLocalClipBounds(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkRect(_self->getLocalClipBounds()));
}

extern "C" SK_C_API bool SkCanvas_getLocalClipBounds_2(void* self, void* bounds) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->getLocalClipBounds((SkRect *)bounds));
}

extern "C" SK_C_API void* SkCanvas_getDeviceClipBounds(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkIRect(_self->getDeviceClipBounds()));
}

extern "C" SK_C_API bool SkCanvas_getDeviceClipBounds_2(void* self, void* bounds) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->getDeviceClipBounds((SkIRect *)bounds));
}

extern "C" SK_C_API void SkCanvas_drawColor(void* self, uint32_t color, int32_t mode) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawColor(color, static_cast<SkBlendMode>(mode));
}

extern "C" SK_C_API void SkCanvas_drawColor_2(void* self, void* color, int32_t mode) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawColor(*reinterpret_cast<const SkRGBA4f<kUnpremul_SkAlphaType>*>(color), static_cast<SkBlendMode>(mode));
}

extern "C" SK_C_API void SkCanvas_clear(void* self, uint32_t color) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->clear(color);
}

extern "C" SK_C_API void SkCanvas_clear_2(void* self, void* color) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->clear(*reinterpret_cast<const SkRGBA4f<kUnpremul_SkAlphaType>*>(color));
}

extern "C" SK_C_API void SkCanvas_discard(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->discard();
}

extern "C" SK_C_API void SkCanvas_drawPaint(void* self, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawPaint(*reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawPoint(void* self, float x, float y, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawPoint(x, y, *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawPoint_2(void* self, void* p, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawPoint(*reinterpret_cast<SkPoint*>(p), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawLine(void* self, float x0, float y0, float x1, float y1, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawLine(x0, y0, x1, y1, *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawLine_2(void* self, void* p0, void* p1, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawLine(*reinterpret_cast<SkPoint*>(p0), *reinterpret_cast<SkPoint*>(p1), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawRect(void* self, void* rect, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawRect(*reinterpret_cast<const SkRect*>(rect), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawIRect(void* self, void* rect, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawIRect(*reinterpret_cast<const SkIRect*>(rect), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawOval(void* self, void* oval, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawOval(*reinterpret_cast<const SkRect*>(oval), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawCircle(void* self, float cx, float cy, float radius, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawCircle(cx, cy, radius, *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawCircle_2(void* self, void* center, float radius, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawCircle(*reinterpret_cast<SkPoint*>(center), radius, *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawArc(void* self, void* oval, float startAngle, float sweepAngle, bool useCenter, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawArc(*reinterpret_cast<const SkRect*>(oval), startAngle, sweepAngle, useCenter, *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawArc_2(void* self, void* arc, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawArc(*reinterpret_cast<const SkArc*>(arc), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawRoundRect(void* self, void* rect, float rx, float ry, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawRoundRect(*reinterpret_cast<const SkRect*>(rect), rx, ry, *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawImage(void* self, void* image, float left, float top) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawImage((const SkImage *)image, left, top);
}

extern "C" SK_C_API void SkCanvas_drawImage_2(void* self, void* arg0, float x, float y, void* arg3, void* arg4) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawImage((const SkImage *)arg0, x, y, *reinterpret_cast<const SkSamplingOptions*>(arg3), (const SkPaint *)arg4);
}

extern "C" SK_C_API void SkCanvas_drawImageRect(void* self, void* arg0, void* src, void* dst, void* arg3, void* arg4, int32_t arg5) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawImageRect((const SkImage *)arg0, *reinterpret_cast<const SkRect*>(src), *reinterpret_cast<const SkRect*>(dst), *reinterpret_cast<const SkSamplingOptions*>(arg3), (const SkPaint *)arg4, static_cast<SkCanvas::SrcRectConstraint>(arg5));
}

extern "C" SK_C_API void SkCanvas_drawImageRect_2(void* self, void* arg0, void* dst, void* arg2, void* arg3) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawImageRect((const SkImage *)arg0, *reinterpret_cast<const SkRect*>(dst), *reinterpret_cast<const SkSamplingOptions*>(arg2), (const SkPaint *)arg3);
}

extern "C" SK_C_API void SkCanvas_drawImageNine(void* self, void* image, void* center, void* dst, int32_t filter, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawImageNine((const SkImage *)image, *reinterpret_cast<const SkIRect*>(center), *reinterpret_cast<const SkRect*>(dst), static_cast<SkFilterMode>(filter), (const SkPaint *)paint);
}

extern "C" SK_C_API void SkCanvas_drawImageLattice(void* self, void* image, void* lattice, void* dst, int32_t filter, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawImageLattice((const SkImage *)image, *reinterpret_cast<const SkCanvas::Lattice*>(lattice), *reinterpret_cast<const SkRect*>(dst), static_cast<SkFilterMode>(filter), (const SkPaint *)paint);
}

extern "C" SK_C_API void SkCanvas_drawImageLattice_2(void* self, void* image, void* lattice, void* dst) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawImageLattice((const SkImage *)image, *reinterpret_cast<const SkCanvas::Lattice*>(lattice), *reinterpret_cast<const SkRect*>(dst));
}

extern "C" SK_C_API void SkCanvas_experimental_DrawEdgeAAQuad(void* self, void* rect, void* clip, int32_t aaFlags, void* color, int32_t mode) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->experimental_DrawEdgeAAQuad(*reinterpret_cast<const SkRect*>(rect), reinterpret_cast<SkPoint*>(clip), static_cast<SkCanvas::QuadAAFlags>(aaFlags), *reinterpret_cast<const SkRGBA4f<kUnpremul_SkAlphaType>*>(color), static_cast<SkBlendMode>(mode));
}

extern "C" SK_C_API void SkCanvas_experimental_DrawEdgeAAQuad_2(void* self, void* rect, void* clip, int32_t aaFlags, uint32_t color, int32_t mode) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->experimental_DrawEdgeAAQuad(*reinterpret_cast<const SkRect*>(rect), reinterpret_cast<SkPoint*>(clip), static_cast<SkCanvas::QuadAAFlags>(aaFlags), color, static_cast<SkBlendMode>(mode));
}

extern "C" SK_C_API void SkCanvas_experimental_DrawEdgeAAImageSet(void* self, void* imageSet, int32_t cnt, void* dstClips, void* preViewMatrices, void* arg4, void* paint, int32_t constraint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->experimental_DrawEdgeAAImageSet(reinterpret_cast<SkCanvas::ImageSetEntry*>(imageSet), cnt, reinterpret_cast<SkPoint*>(dstClips), reinterpret_cast<SkMatrix*>(preViewMatrices), *reinterpret_cast<const SkSamplingOptions*>(arg4), (const SkPaint *)paint, static_cast<SkCanvas::SrcRectConstraint>(constraint));
}

extern "C" SK_C_API void SkCanvas_drawTextBlob(void* self, void* blob, float x, float y, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawTextBlob((const SkTextBlob *)blob, x, y, *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawPicture(void* self, void* picture) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawPicture((const SkPicture *)picture);
}

extern "C" SK_C_API void SkCanvas_drawPicture_2(void* self, void* picture, void* matrix, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawPicture((const SkPicture *)picture, (const SkMatrix *)matrix, (const SkPaint *)paint);
}

extern "C" SK_C_API void SkCanvas_drawVertices(void* self, void* vertices, int32_t mode, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawVertices((const SkVertices *)vertices, static_cast<SkBlendMode>(mode), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawPatch(void* self, void* cubics, void* colors, void* texCoords, int32_t mode, void* paint) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawPatch(reinterpret_cast<SkPoint*>(cubics), reinterpret_cast<unsigned int*>(colors), reinterpret_cast<SkPoint*>(texCoords), static_cast<SkBlendMode>(mode), *reinterpret_cast<const SkPaint*>(paint));
}

extern "C" SK_C_API void SkCanvas_drawDrawable(void* self, void* drawable, void* matrix) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawDrawable((SkDrawable *)drawable, (const SkMatrix *)matrix);
}

extern "C" SK_C_API void SkCanvas_drawDrawable_2(void* self, void* drawable, float x, float y) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawDrawable((SkDrawable *)drawable, x, y);
}

extern "C" SK_C_API void SkCanvas_drawAnnotation(void* self, void* rect, void* key, void* value) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->drawAnnotation(*reinterpret_cast<const SkRect*>(rect), reinterpret_cast<char*>(key), (SkData *)value);
}

extern "C" SK_C_API bool SkCanvas_isClipEmpty(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->isClipEmpty());
}

extern "C" SK_C_API bool SkCanvas_isClipRect(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return static_cast<bool>(_self->isClipRect());
}

extern "C" SK_C_API void* SkCanvas_getLocalToDevice(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkM44(_self->getLocalToDevice()));
}

extern "C" SK_C_API void* SkCanvas_getLocalToDeviceAs3x3(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkMatrix(_self->getLocalToDeviceAs3x3()));
}

extern "C" SK_C_API void* SkCanvas_getTotalMatrix(void* self) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    return (void*)(new SkMatrix(_self->getTotalMatrix()));
}

extern "C" SK_C_API void SkCanvas_temporary_internal_getRgnClip(void* self, void* region) {
    auto* _self = reinterpret_cast<SkCanvas*>(self);
    _self->temporary_internal_getRgnClip((SkRegion *)region);
}

extern "C" SK_C_API void SkAutoCanvasRestore_restore(void* self) {
    auto* _self = reinterpret_cast<SkAutoCanvasRestore*>(self);
    _self->restore();
}
