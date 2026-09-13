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
#include "include/core/SkPixmap.h"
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

extern "C" SK_C_API void SkPixmap_reset(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    _self->reset();
}

extern "C" SK_C_API void SkPixmap_reset_2(void* self, void* info, void* addr, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    _self->reset(*reinterpret_cast<const SkImageInfo*>(info), (const void *)addr, rowBytes);
}

extern "C" SK_C_API bool SkPixmap_extractSubset(void* self, void* subset, void* area) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->extractSubset((SkPixmap *)subset, *reinterpret_cast<const SkIRect*>(area)));
}

extern "C" SK_C_API void* SkPixmap_info(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)&(_self->info());
}

extern "C" SK_C_API uint64_t SkPixmap_rowBytes(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<uint64_t>(_self->rowBytes());
}

extern "C" SK_C_API void* SkPixmap_addr(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr());
}

extern "C" SK_C_API int32_t SkPixmap_width(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkPixmap_height(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API bool SkPixmap_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API void* SkPixmap_dimensions(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(new SkISize(_self->dimensions()));
}

extern "C" SK_C_API int32_t SkPixmap_colorType(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<int32_t>(_self->colorType());
}

extern "C" SK_C_API int32_t SkPixmap_alphaType(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<int32_t>(_self->alphaType());
}

extern "C" SK_C_API void* SkPixmap_colorSpace(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->colorSpace());
}

extern "C" SK_C_API bool SkPixmap_isOpaque(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->isOpaque());
}

extern "C" SK_C_API void* SkPixmap_bounds(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(new SkIRect(_self->bounds()));
}

extern "C" SK_C_API int32_t SkPixmap_rowBytesAsPixels(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<int32_t>(_self->rowBytesAsPixels());
}

extern "C" SK_C_API int32_t SkPixmap_shiftPerPixel(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<int32_t>(_self->shiftPerPixel());
}

extern "C" SK_C_API uint64_t SkPixmap_computeByteSize(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<uint64_t>(_self->computeByteSize());
}

extern "C" SK_C_API bool SkPixmap_computeIsOpaque(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->computeIsOpaque());
}

extern "C" SK_C_API uint32_t SkPixmap_getColor(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<uint32_t>(_self->getColor(x, y));
}

extern "C" SK_C_API void* SkPixmap_getColor4f(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(new SkRGBA4f<kUnpremul_SkAlphaType>(_self->getColor4f(x, y)));
}

extern "C" SK_C_API float SkPixmap_getAlphaf(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<float>(_self->getAlphaf(x, y));
}

extern "C" SK_C_API void* SkPixmap_addr_2(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr(x, y));
}

extern "C" SK_C_API void* SkPixmap_addr8(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr8());
}

extern "C" SK_C_API void* SkPixmap_addr16(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr16());
}

extern "C" SK_C_API void* SkPixmap_addr32(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr32());
}

extern "C" SK_C_API void* SkPixmap_addr64(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr64());
}

extern "C" SK_C_API void* SkPixmap_addrF16(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addrF16());
}

extern "C" SK_C_API void* SkPixmap_addr8_2(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr8(x, y));
}

extern "C" SK_C_API void* SkPixmap_addr16_2(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr16(x, y));
}

extern "C" SK_C_API void* SkPixmap_addr32_2(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr32(x, y));
}

extern "C" SK_C_API void* SkPixmap_addr64_2(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addr64(x, y));
}

extern "C" SK_C_API void* SkPixmap_addrF16_2(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->addrF16(x, y));
}

extern "C" SK_C_API void* SkPixmap_writable_addr(void* self) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->writable_addr());
}

extern "C" SK_C_API void* SkPixmap_writable_addr_2(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->writable_addr(x, y));
}

extern "C" SK_C_API void* SkPixmap_writable_addr8(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->writable_addr8(x, y));
}

extern "C" SK_C_API void* SkPixmap_writable_addr16(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->writable_addr16(x, y));
}

extern "C" SK_C_API void* SkPixmap_writable_addr32(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->writable_addr32(x, y));
}

extern "C" SK_C_API void* SkPixmap_writable_addr64(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->writable_addr64(x, y));
}

extern "C" SK_C_API void* SkPixmap_writable_addrF16(void* self, int32_t x, int32_t y) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return (void*)(_self->writable_addrF16(x, y));
}

extern "C" SK_C_API bool SkPixmap_readPixels(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dstPixels, dstRowBytes));
}

extern "C" SK_C_API bool SkPixmap_readPixels_2(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dstPixels, dstRowBytes, srcX, srcY));
}

extern "C" SK_C_API bool SkPixmap_readPixels_3(void* self, void* dst, int32_t srcX, int32_t srcY) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkPixmap*>(dst), srcX, srcY));
}

extern "C" SK_C_API bool SkPixmap_readPixels_4(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkPixmap*>(dst)));
}

extern "C" SK_C_API bool SkPixmap_scalePixels(void* self, void* dst, void* arg1) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->scalePixels(*reinterpret_cast<const SkPixmap*>(dst), *reinterpret_cast<const SkSamplingOptions*>(arg1)));
}

extern "C" SK_C_API bool SkPixmap_erase(void* self, uint32_t color, void* subset) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->erase(color, *reinterpret_cast<const SkIRect*>(subset)));
}

extern "C" SK_C_API bool SkPixmap_erase_2(void* self, uint32_t color) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->erase(color));
}

extern "C" SK_C_API bool SkPixmap_erase_3(void* self, void* color, void* subset) {
    auto* _self = reinterpret_cast<SkPixmap*>(self);
    return static_cast<bool>(_self->erase(*reinterpret_cast<const SkRGBA4f<kUnpremul_SkAlphaType>*>(color), (const SkIRect *)subset));
}
