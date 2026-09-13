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
#include "include/core/SkSurface.h"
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

extern "C" SK_C_API void* SkSurfaces_Null(int32_t width, int32_t height) {
    return (void*)(SkSurfaces::Null(width, height).release());
}

extern "C" SK_C_API void* SkSurfaces_Raster(void* imageInfo, uint64_t rowBytes, void* surfaceProps) {
    return (void*)(SkSurfaces::Raster(*reinterpret_cast<const SkImageInfo*>(imageInfo), rowBytes, (const SkSurfaceProps *)surfaceProps).release());
}

extern "C" SK_C_API void* SkSurfaces_Raster_2(void* imageInfo, void* props) {
    return (void*)(SkSurfaces::Raster(*reinterpret_cast<const SkImageInfo*>(imageInfo), (const SkSurfaceProps *)props).release());
}

extern "C" SK_C_API void* SkSurfaces_WrapPixels(void* imageInfo, void* pixels, uint64_t rowBytes, void* surfaceProps) {
    return (void*)(SkSurfaces::WrapPixels(*reinterpret_cast<const SkImageInfo*>(imageInfo), (void *)pixels, rowBytes, (const SkSurfaceProps *)surfaceProps).release());
}

extern "C" SK_C_API void* SkSurfaces_WrapPixels_2(void* pm, void* props) {
    return (void*)(SkSurfaces::WrapPixels(*reinterpret_cast<const SkPixmap*>(pm), (const SkSurfaceProps *)props).release());
}

extern "C" SK_C_API int32_t SkSurface_width(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkSurface_height(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API void* SkSurface_imageInfo(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(new SkImageInfo(_self->imageInfo()));
}

extern "C" SK_C_API uint32_t SkSurface_generationID(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<uint32_t>(_self->generationID());
}

extern "C" SK_C_API void SkSurface_notifyContentWillChange(void* self, int32_t mode) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    _self->notifyContentWillChange(static_cast<SkSurface::ContentChangeMode>(mode));
}

extern "C" SK_C_API void* SkSurface_recordingContext(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->recordingContext());
}

extern "C" SK_C_API void* SkSurface_recorder(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->recorder());
}

extern "C" SK_C_API void* SkSurface_baseRecorder(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->baseRecorder());
}

extern "C" SK_C_API void* SkSurface_getCanvas(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->getCanvas());
}

extern "C" SK_C_API void* SkSurface_makeSurface(void* self, void* imageInfo) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->makeSurface(*reinterpret_cast<const SkImageInfo*>(imageInfo)).release());
}

extern "C" SK_C_API void* SkSurface_makeSurface_2(void* self, int32_t width, int32_t height) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->makeSurface(width, height).release());
}

extern "C" SK_C_API void* SkSurface_makeImageSnapshot(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->makeImageSnapshot().release());
}

extern "C" SK_C_API void* SkSurface_makeImageSnapshot_2(void* self, void* bounds) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->makeImageSnapshot(*reinterpret_cast<const SkIRect*>(bounds)).release());
}

extern "C" SK_C_API void* SkSurface_makeTemporaryImage(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)(_self->makeTemporaryImage().release());
}

extern "C" SK_C_API void SkSurface_draw(void* self, void* canvas, float x, float y, void* sampling, void* paint) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    _self->draw((SkCanvas *)canvas, x, y, *reinterpret_cast<const SkSamplingOptions*>(sampling), (const SkPaint *)paint);
}

extern "C" SK_C_API void SkSurface_draw_2(void* self, void* canvas, float x, float y, void* paint) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    _self->draw((SkCanvas *)canvas, x, y, (const SkPaint *)paint);
}

extern "C" SK_C_API bool SkSurface_peekPixels(void* self, void* pixmap) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<bool>(_self->peekPixels((SkPixmap *)pixmap));
}

extern "C" SK_C_API bool SkSurface_readPixels(void* self, void* dst, int32_t srcX, int32_t srcY) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkPixmap*>(dst), srcX, srcY));
}

extern "C" SK_C_API bool SkSurface_readPixels_2(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dstPixels, dstRowBytes, srcX, srcY));
}

extern "C" SK_C_API void SkSurface_writePixels(void* self, void* src, int32_t dstX, int32_t dstY) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    _self->writePixels(*reinterpret_cast<const SkPixmap*>(src), dstX, dstY);
}

extern "C" SK_C_API void* SkSurface_props(void* self) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return (void*)&(_self->props());
}

extern "C" SK_C_API bool SkSurface_wait(void* self, int32_t numSemaphores, void* waitSemaphores, bool deleteSemaphoresAfterWait) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<bool>(_self->wait(numSemaphores, (const GrBackendSemaphore *)waitSemaphores, deleteSemaphoresAfterWait));
}

extern "C" SK_C_API bool SkSurface_characterize(void* self, void* characterization) {
    auto* _self = reinterpret_cast<SkSurface*>(self);
    return static_cast<bool>(_self->characterize((GrSurfaceCharacterization *)characterization));
}
