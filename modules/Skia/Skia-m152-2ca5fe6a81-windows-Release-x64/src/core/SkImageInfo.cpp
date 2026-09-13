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
#include "include/core/SkImageInfo.h"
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

extern "C" SK_C_API int32_t sk_SkColorTypeBytesPerPixel(int32_t ct) {
    return static_cast<int32_t>(SkColorTypeBytesPerPixel(static_cast<SkColorType>(ct)));
}

extern "C" SK_C_API bool sk_SkColorTypeIsAlwaysOpaque(int32_t ct) {
    return static_cast<bool>(SkColorTypeIsAlwaysOpaque(static_cast<SkColorType>(ct)));
}

extern "C" SK_C_API bool sk_SkColorTypeValidateAlphaType(int32_t colorType, int32_t alphaType, void* canonical) {
    return static_cast<bool>(SkColorTypeValidateAlphaType(static_cast<SkColorType>(colorType), static_cast<SkAlphaType>(alphaType), (SkAlphaType *)canonical));
}

extern "C" SK_C_API bool sk_SkYUVColorSpaceIsLimitedRange(int32_t cs) {
    return static_cast<bool>(SkYUVColorSpaceIsLimitedRange(static_cast<SkYUVColorSpace>(cs)));
}

extern "C" SK_C_API void* SkColorInfo_colorSpace(void* self) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return (void*)(_self->colorSpace());
}

extern "C" SK_C_API int32_t SkColorInfo_colorType(void* self) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return static_cast<int32_t>(_self->colorType());
}

extern "C" SK_C_API int32_t SkColorInfo_alphaType(void* self) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return static_cast<int32_t>(_self->alphaType());
}

extern "C" SK_C_API bool SkColorInfo_isOpaque(void* self) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return static_cast<bool>(_self->isOpaque());
}

extern "C" SK_C_API bool SkColorInfo_gammaCloseToSRGB(void* self) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return static_cast<bool>(_self->gammaCloseToSRGB());
}

extern "C" SK_C_API void* SkColorInfo_makeAlphaType(void* self, int32_t newAlphaType) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return (void*)(new SkColorInfo(_self->makeAlphaType(static_cast<SkAlphaType>(newAlphaType))));
}

extern "C" SK_C_API void* SkColorInfo_makeColorType(void* self, int32_t newColorType) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return (void*)(new SkColorInfo(_self->makeColorType(static_cast<SkColorType>(newColorType))));
}

extern "C" SK_C_API int32_t SkColorInfo_bytesPerPixel(void* self) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return static_cast<int32_t>(_self->bytesPerPixel());
}

extern "C" SK_C_API int32_t SkColorInfo_shiftPerPixel(void* self) {
    auto* _self = reinterpret_cast<SkColorInfo*>(self);
    return static_cast<int32_t>(_self->shiftPerPixel());
}

extern "C" SK_C_API void* SkImageInfo_Make(int32_t width, int32_t height, int32_t ct, int32_t at) {
    return (void*)(new SkImageInfo(SkImageInfo::Make(width, height, static_cast<SkColorType>(ct), static_cast<SkAlphaType>(at))));
}

extern "C" SK_C_API void* SkImageInfo_Make_2(void* dimensions, int32_t ct, int32_t at) {
    return (void*)(new SkImageInfo(SkImageInfo::Make(*reinterpret_cast<SkISize*>(dimensions), static_cast<SkColorType>(ct), static_cast<SkAlphaType>(at))));
}

extern "C" SK_C_API void* SkImageInfo_Make_3(void* dimensions, void* colorInfo) {
    return (void*)(new SkImageInfo(SkImageInfo::Make(*reinterpret_cast<SkISize*>(dimensions), *reinterpret_cast<const SkColorInfo*>(colorInfo))));
}

extern "C" SK_C_API void* SkImageInfo_Make_4(void* dimensions, void* colorInfo) {
    return (void*)(new SkImageInfo(SkImageInfo::Make(*reinterpret_cast<SkISize*>(dimensions), *reinterpret_cast<SkColorInfo*>(colorInfo))));
}

extern "C" SK_C_API void* SkImageInfo_MakeN32(int32_t width, int32_t height, int32_t at) {
    return (void*)(new SkImageInfo(SkImageInfo::MakeN32(width, height, static_cast<SkAlphaType>(at))));
}

extern "C" SK_C_API void* SkImageInfo_MakeS32(int32_t width, int32_t height, int32_t at) {
    return (void*)(new SkImageInfo(SkImageInfo::MakeS32(width, height, static_cast<SkAlphaType>(at))));
}

extern "C" SK_C_API void* SkImageInfo_MakeN32Premul(int32_t width, int32_t height) {
    return (void*)(new SkImageInfo(SkImageInfo::MakeN32Premul(width, height)));
}

extern "C" SK_C_API void* SkImageInfo_MakeN32Premul_2(void* dimensions) {
    return (void*)(new SkImageInfo(SkImageInfo::MakeN32Premul(*reinterpret_cast<SkISize*>(dimensions))));
}

extern "C" SK_C_API void* SkImageInfo_MakeA8(int32_t width, int32_t height) {
    return (void*)(new SkImageInfo(SkImageInfo::MakeA8(width, height)));
}

extern "C" SK_C_API void* SkImageInfo_MakeA8_2(void* dimensions) {
    return (void*)(new SkImageInfo(SkImageInfo::MakeA8(*reinterpret_cast<SkISize*>(dimensions))));
}

extern "C" SK_C_API void* SkImageInfo_MakeUnknown(int32_t width, int32_t height) {
    return (void*)(new SkImageInfo(SkImageInfo::MakeUnknown(width, height)));
}

extern "C" SK_C_API void* SkImageInfo_MakeUnknown_2() {
    return (void*)(new SkImageInfo(SkImageInfo::MakeUnknown()));
}

extern "C" SK_C_API int32_t SkImageInfo_width(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkImageInfo_height(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API int32_t SkImageInfo_colorType(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<int32_t>(_self->colorType());
}

extern "C" SK_C_API int32_t SkImageInfo_alphaType(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<int32_t>(_self->alphaType());
}

extern "C" SK_C_API void* SkImageInfo_colorSpace(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)(_self->colorSpace());
}

extern "C" SK_C_API bool SkImageInfo_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API void* SkImageInfo_colorInfo(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)&(_self->colorInfo());
}

extern "C" SK_C_API bool SkImageInfo_isOpaque(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<bool>(_self->isOpaque());
}

extern "C" SK_C_API void* SkImageInfo_dimensions(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)(new SkISize(_self->dimensions()));
}

extern "C" SK_C_API void* SkImageInfo_bounds(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)(new SkIRect(_self->bounds()));
}

extern "C" SK_C_API bool SkImageInfo_gammaCloseToSRGB(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<bool>(_self->gammaCloseToSRGB());
}

extern "C" SK_C_API void* SkImageInfo_makeWH(void* self, int32_t newWidth, int32_t newHeight) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)(new SkImageInfo(_self->makeWH(newWidth, newHeight)));
}

extern "C" SK_C_API void* SkImageInfo_makeDimensions(void* self, void* newSize) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)(new SkImageInfo(_self->makeDimensions(*reinterpret_cast<SkISize*>(newSize))));
}

extern "C" SK_C_API void* SkImageInfo_makeAlphaType(void* self, int32_t newAlphaType) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)(new SkImageInfo(_self->makeAlphaType(static_cast<SkAlphaType>(newAlphaType))));
}

extern "C" SK_C_API void* SkImageInfo_makeColorType(void* self, int32_t newColorType) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return (void*)(new SkImageInfo(_self->makeColorType(static_cast<SkColorType>(newColorType))));
}

extern "C" SK_C_API int32_t SkImageInfo_bytesPerPixel(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<int32_t>(_self->bytesPerPixel());
}

extern "C" SK_C_API int32_t SkImageInfo_shiftPerPixel(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<int32_t>(_self->shiftPerPixel());
}

extern "C" SK_C_API uint64_t SkImageInfo_minRowBytes64(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<uint64_t>(_self->minRowBytes64());
}

extern "C" SK_C_API uint64_t SkImageInfo_minRowBytes(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<uint64_t>(_self->minRowBytes());
}

extern "C" SK_C_API uint64_t SkImageInfo_computeOffset(void* self, int32_t x, int32_t y, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<uint64_t>(_self->computeOffset(x, y, rowBytes));
}

extern "C" SK_C_API uint64_t SkImageInfo_computeByteSize(void* self, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<uint64_t>(_self->computeByteSize(rowBytes));
}

extern "C" SK_C_API uint64_t SkImageInfo_computeMinByteSize(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<uint64_t>(_self->computeMinByteSize());
}

extern "C" SK_C_API bool SkImageInfo_ByteSizeOverflowed(uint64_t byteSize) {
    return static_cast<bool>(SkImageInfo::ByteSizeOverflowed(byteSize));
}

extern "C" SK_C_API bool SkImageInfo_validRowBytes(void* self, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    return static_cast<bool>(_self->validRowBytes(rowBytes));
}

extern "C" SK_C_API void SkImageInfo_reset(void* self) {
    auto* _self = reinterpret_cast<SkImageInfo*>(self);
    _self->reset();
}
