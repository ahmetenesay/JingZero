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
#include "include/core/SkImage.h"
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

extern "C" SK_C_API void* SkImages_MakeWithFilter(void* src, void* filter, void* subset, void* clipBounds, void* outSubset, void* offset) {
    return (void*)(SkImages::MakeWithFilter(sk_ref_sp(reinterpret_cast<SkImage*>(src)), (const SkImageFilter *)filter, *reinterpret_cast<const SkIRect*>(subset), *reinterpret_cast<const SkIRect*>(clipBounds), (SkIRect *)outSubset, (SkIPoint *)offset).release());
}

extern "C" SK_C_API void* SkImage_imageInfo(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)&(_self->imageInfo());
}

extern "C" SK_C_API int32_t SkImage_width(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkImage_height(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API void* SkImage_dimensions(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(new SkISize(_self->dimensions()));
}

extern "C" SK_C_API void* SkImage_bounds(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(new SkIRect(_self->bounds()));
}

extern "C" SK_C_API uint32_t SkImage_uniqueID(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<uint32_t>(_self->uniqueID());
}

extern "C" SK_C_API int32_t SkImage_alphaType(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<int32_t>(_self->alphaType());
}

extern "C" SK_C_API int32_t SkImage_colorType(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<int32_t>(_self->colorType());
}

extern "C" SK_C_API void* SkImage_colorSpace(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(_self->colorSpace());
}

extern "C" SK_C_API bool SkImage_isAlphaOnly(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->isAlphaOnly());
}

extern "C" SK_C_API bool SkImage_isOpaque(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->isOpaque());
}

extern "C" SK_C_API bool SkImage_peekPixels(void* self, void* pixmap) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->peekPixels((SkPixmap *)pixmap));
}

extern "C" SK_C_API bool SkImage_isTextureBacked(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->isTextureBacked());
}

extern "C" SK_C_API uint64_t SkImage_textureSize(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<uint64_t>(_self->textureSize());
}

extern "C" SK_C_API bool SkImage_isValid(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->isValid((SkRecorder *)arg0));
}

extern "C" SK_C_API bool SkImage_readPixels(void* self, void* context, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY, int32_t cachingHint) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->readPixels((GrDirectContext *)context, *reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dstPixels, dstRowBytes, srcX, srcY, static_cast<SkImage::CachingHint>(cachingHint)));
}

extern "C" SK_C_API bool SkImage_readPixels_2(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY, int32_t cachingHint) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->readPixels(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dstPixels, dstRowBytes, srcX, srcY, static_cast<SkImage::CachingHint>(cachingHint)));
}

extern "C" SK_C_API void* SkImage_makeSubset(void* self, void* arg0, void* subset, void* arg2) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(_self->makeSubset((SkRecorder *)arg0, *reinterpret_cast<const SkIRect*>(subset), *reinterpret_cast<SkImage::RequiredProperties*>(arg2)).release());
}

extern "C" SK_C_API bool SkImage_hasMipmaps(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->hasMipmaps());
}

extern "C" SK_C_API bool SkImage_isProtected(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->isProtected());
}

extern "C" SK_C_API void* SkImage_withDefaultMipmaps(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(_self->withDefaultMipmaps().release());
}

extern "C" SK_C_API void* SkImage_makeNonTextureImage(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(_self->makeNonTextureImage((GrDirectContext *)arg0).release());
}

extern "C" SK_C_API void* SkImage_makeRasterImage(void* self, void* arg0, int32_t cachingHint) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(_self->makeRasterImage((GrDirectContext *)arg0, static_cast<SkImage::CachingHint>(cachingHint)).release());
}

extern "C" SK_C_API void* SkImage_makeRasterImage_2(void* self, int32_t cachingHint) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return (void*)(_self->makeRasterImage(static_cast<SkImage::CachingHint>(cachingHint)).release());
}

extern "C" SK_C_API bool SkImage_asLegacyBitmap(void* self, void* bitmap, int32_t legacyBitmapMode) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->asLegacyBitmap((SkBitmap *)bitmap, static_cast<SkImage::LegacyBitmapMode>(legacyBitmapMode)));
}

extern "C" SK_C_API bool SkImage_isLazyGenerated(void* self) {
    auto* _self = reinterpret_cast<SkImage*>(self);
    return static_cast<bool>(_self->isLazyGenerated());
}
