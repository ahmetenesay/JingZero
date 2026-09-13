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
#include "include/core/SkBitmap.h"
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

extern "C" SK_C_API void SkBitmap_swap(void* self, void* other) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->swap(*reinterpret_cast<SkBitmap*>(other));
}

extern "C" SK_C_API void* SkBitmap_pixmap(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)&(_self->pixmap());
}

extern "C" SK_C_API void* SkBitmap_info(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)&(_self->info());
}

extern "C" SK_C_API int32_t SkBitmap_width(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkBitmap_height(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API int32_t SkBitmap_colorType(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<int32_t>(_self->colorType());
}

extern "C" SK_C_API int32_t SkBitmap_alphaType(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<int32_t>(_self->alphaType());
}

extern "C" SK_C_API void* SkBitmap_colorSpace(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(_self->colorSpace());
}

extern "C" SK_C_API int32_t SkBitmap_bytesPerPixel(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<int32_t>(_self->bytesPerPixel());
}

extern "C" SK_C_API int32_t SkBitmap_rowBytesAsPixels(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<int32_t>(_self->rowBytesAsPixels());
}

extern "C" SK_C_API int32_t SkBitmap_shiftPerPixel(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<int32_t>(_self->shiftPerPixel());
}

extern "C" SK_C_API bool SkBitmap_empty(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->empty());
}

extern "C" SK_C_API bool SkBitmap_isNull(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->isNull());
}

extern "C" SK_C_API bool SkBitmap_drawsNothing(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->drawsNothing());
}

extern "C" SK_C_API uint64_t SkBitmap_rowBytes(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<uint64_t>(_self->rowBytes());
}

extern "C" SK_C_API bool SkBitmap_setAlphaType(void* self, int32_t alphaType) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->setAlphaType(static_cast<SkAlphaType>(alphaType)));
}

extern "C" SK_C_API void* SkBitmap_getPixels(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(_self->getPixels());
}

extern "C" SK_C_API uint64_t SkBitmap_computeByteSize(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<uint64_t>(_self->computeByteSize());
}

extern "C" SK_C_API bool SkBitmap_isImmutable(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->isImmutable());
}

extern "C" SK_C_API void SkBitmap_setImmutable(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->setImmutable();
}

extern "C" SK_C_API bool SkBitmap_isOpaque(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->isOpaque());
}

extern "C" SK_C_API void SkBitmap_reset(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->reset();
}

extern "C" SK_C_API bool SkBitmap_ComputeIsOpaque(void* bm) {
    return static_cast<bool>(SkBitmap::ComputeIsOpaque(*reinterpret_cast<const SkBitmap*>(bm)));
}

extern "C" SK_C_API void SkBitmap_getBounds(void* self, void* bounds) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->getBounds((SkRect *)bounds);
}

extern "C" SK_C_API void SkBitmap_getBounds_2(void* self, void* bounds) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->getBounds((SkIRect *)bounds);
}

extern "C" SK_C_API void* SkBitmap_bounds(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(new SkIRect(_self->bounds()));
}

extern "C" SK_C_API void* SkBitmap_dimensions(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(new SkISize(_self->dimensions()));
}

extern "C" SK_C_API void* SkBitmap_getSubset(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(new SkIRect(_self->getSubset()));
}

extern "C" SK_C_API bool SkBitmap_setInfo(void* self, void* imageInfo, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->setInfo(*reinterpret_cast<const SkImageInfo*>(imageInfo), rowBytes));
}

extern "C" SK_C_API bool SkBitmap_tryAllocPixelsFlags(void* self, void* info, uint32_t flags) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->tryAllocPixelsFlags(*reinterpret_cast<const SkImageInfo*>(info), flags));
}

extern "C" SK_C_API void SkBitmap_allocPixelsFlags(void* self, void* info, uint32_t flags) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->allocPixelsFlags(*reinterpret_cast<const SkImageInfo*>(info), flags);
}

extern "C" SK_C_API bool SkBitmap_tryAllocPixels(void* self, void* info, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->tryAllocPixels(*reinterpret_cast<const SkImageInfo*>(info), rowBytes));
}

extern "C" SK_C_API void SkBitmap_allocPixels(void* self, void* info, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->allocPixels(*reinterpret_cast<const SkImageInfo*>(info), rowBytes);
}

extern "C" SK_C_API bool SkBitmap_tryAllocPixels_2(void* self, void* info) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->tryAllocPixels(*reinterpret_cast<const SkImageInfo*>(info)));
}

extern "C" SK_C_API void SkBitmap_allocPixels_2(void* self, void* info) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->allocPixels(*reinterpret_cast<const SkImageInfo*>(info));
}

extern "C" SK_C_API bool SkBitmap_tryAllocN32Pixels(void* self, int32_t width, int32_t height, bool isOpaque) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->tryAllocN32Pixels(width, height, isOpaque));
}

extern "C" SK_C_API void SkBitmap_allocN32Pixels(void* self, int32_t width, int32_t height, bool isOpaque) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->allocN32Pixels(width, height, isOpaque);
}

extern "C" SK_C_API bool SkBitmap_installPixels(void* self, void* info, void* pixels, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->installPixels(*reinterpret_cast<const SkImageInfo*>(info), (void *)pixels, rowBytes));
}

extern "C" SK_C_API bool SkBitmap_installPixels_2(void* self, void* pixmap) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->installPixels(*reinterpret_cast<const SkPixmap*>(pixmap)));
}

extern "C" SK_C_API void SkBitmap_setPixels(void* self, void* pixels) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->setPixels((void *)pixels);
}

extern "C" SK_C_API bool SkBitmap_tryAllocPixels_3(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->tryAllocPixels());
}

extern "C" SK_C_API void SkBitmap_allocPixels_3(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->allocPixels();
}

extern "C" SK_C_API bool SkBitmap_tryAllocPixels_4(void* self, void* allocator) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->tryAllocPixels((SkBitmap::Allocator *)allocator));
}

extern "C" SK_C_API void SkBitmap_allocPixels_4(void* self, void* allocator) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->allocPixels((SkBitmap::Allocator *)allocator);
}

extern "C" SK_C_API void* SkBitmap_pixelRef(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(_self->pixelRef());
}

extern "C" SK_C_API void* SkBitmap_pixelRefOrigin(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(new SkIPoint(_self->pixelRefOrigin()));
}

extern "C" SK_C_API bool SkBitmap_readyToDraw(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->readyToDraw());
}

extern "C" SK_C_API uint32_t SkBitmap_getGenerationID(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<uint32_t>(_self->getGenerationID());
}

extern "C" SK_C_API void SkBitmap_notifyPixelsChanged(void* self) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->notifyPixelsChanged();
}

extern "C" SK_C_API void SkBitmap_eraseColor(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->eraseColor(*reinterpret_cast<SkRGBA4f<kUnpremul_SkAlphaType>*>(arg0));
}

extern "C" SK_C_API void SkBitmap_eraseColor_2(void* self, uint32_t c) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->eraseColor(c);
}

extern "C" SK_C_API void SkBitmap_eraseARGB(void* self, uint32_t a, uint32_t r, uint32_t g, uint32_t b) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->eraseARGB(a, r, g, b);
}

extern "C" SK_C_API void SkBitmap_erase(void* self, void* c, void* area) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->erase(*reinterpret_cast<SkRGBA4f<kUnpremul_SkAlphaType>*>(c), *reinterpret_cast<const SkIRect*>(area));
}

extern "C" SK_C_API void SkBitmap_erase_2(void* self, uint32_t c, void* area) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->erase(c, *reinterpret_cast<const SkIRect*>(area));
}

extern "C" SK_C_API void SkBitmap_eraseArea(void* self, void* area, uint32_t c) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    _self->eraseArea(*reinterpret_cast<const SkIRect*>(area), c);
}

extern "C" SK_C_API uint32_t SkBitmap_getColor(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<uint32_t>(_self->getColor(x, y));
}

extern "C" SK_C_API void* SkBitmap_getColor4f(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(new SkRGBA4f<kUnpremul_SkAlphaType>(_self->getColor4f(x, y)));
}

extern "C" SK_C_API float SkBitmap_getAlphaf(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<float>(_self->getAlphaf(x, y));
}

extern "C" SK_C_API void* SkBitmap_getAddr(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(_self->getAddr(x, y));
}

extern "C" SK_C_API void* SkBitmap_getAddr32(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(_self->getAddr32(x, y));
}

extern "C" SK_C_API void* SkBitmap_getAddr16(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(_self->getAddr16(x, y));
}

extern "C" SK_C_API void* SkBitmap_getAddr8(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return (void*)(_self->getAddr8(x, y));
}

extern "C" SK_C_API bool SkBitmap_extractSubset(void* self, void* dst, void* subset) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->extractSubset((SkBitmap *)dst, *reinterpret_cast<const SkIRect*>(subset)));
}

extern "C" SK_C_API bool SkBitmap_readPixels(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dstPixels, dstRowBytes, srcX, srcY));
}

extern "C" SK_C_API bool SkBitmap_readPixels_2(void* self, void* dst, int32_t srcX, int32_t srcY) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkPixmap*>(dst), srcX, srcY));
}

extern "C" SK_C_API bool SkBitmap_readPixels_3(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkPixmap*>(dst)));
}

extern "C" SK_C_API bool SkBitmap_writePixels(void* self, void* src, int32_t dstX, int32_t dstY) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->writePixels(*reinterpret_cast<const SkPixmap*>(src), dstX, dstY));
}

extern "C" SK_C_API bool SkBitmap_writePixels_2(void* self, void* src) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->writePixels(*reinterpret_cast<const SkPixmap*>(src)));
}

extern "C" SK_C_API bool SkBitmap_extractAlpha(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->extractAlpha((SkBitmap *)dst));
}

extern "C" SK_C_API bool SkBitmap_extractAlpha_2(void* self, void* dst, void* paint, void* offset) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->extractAlpha((SkBitmap *)dst, (const SkPaint *)paint, (SkIPoint *)offset));
}

extern "C" SK_C_API bool SkBitmap_extractAlpha_3(void* self, void* dst, void* paint, void* allocator, void* offset) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->extractAlpha((SkBitmap *)dst, (const SkPaint *)paint, (SkBitmap::Allocator *)allocator, (SkIPoint *)offset));
}

extern "C" SK_C_API bool SkBitmap_peekPixels(void* self, void* pixmap) {
    auto* _self = reinterpret_cast<SkBitmap*>(self);
    return static_cast<bool>(_self->peekPixels((SkPixmap *)pixmap));
}
