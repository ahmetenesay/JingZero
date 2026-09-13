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
#include "include/codec/SkCodec.h"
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

extern "C" SK_C_API uint64_t SkCodec_MinBufferedBytesNeeded() {
    return static_cast<uint64_t>(SkCodec::MinBufferedBytesNeeded());
}

extern "C" SK_C_API void* SkCodec_ResultToString(int32_t arg0) {
    return (void*)(SkCodec::ResultToString(static_cast<SkCodec::Result>(arg0)));
}

extern "C" SK_C_API void* SkCodec_getInfo(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return (void*)(new SkImageInfo(_self->getInfo()));
}

extern "C" SK_C_API void* SkCodec_dimensions(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return (void*)(new SkISize(_self->dimensions()));
}

extern "C" SK_C_API void* SkCodec_bounds(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return (void*)(new SkIRect(_self->bounds()));
}

extern "C" SK_C_API void* SkCodec_getICCProfile(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return (void*)(_self->getICCProfile());
}

extern "C" SK_C_API void* SkCodec_getHdrMetadata(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return (void*)&(_self->getHdrMetadata());
}

extern "C" SK_C_API bool SkCodec_hasHighBitDepthEncodedData(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<bool>(_self->hasHighBitDepthEncodedData());
}

extern "C" SK_C_API int32_t SkCodec_getOrigin(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getOrigin());
}

extern "C" SK_C_API void* SkCodec_getScaledDimensions(void* self, float desiredScale) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return (void*)(new SkISize(_self->getScaledDimensions(desiredScale)));
}

extern "C" SK_C_API bool SkCodec_getValidSubset(void* self, void* desiredSubset) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<bool>(_self->getValidSubset((SkIRect *)desiredSubset));
}

extern "C" SK_C_API int32_t SkCodec_getEncodedFormat(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getEncodedFormat());
}

extern "C" SK_C_API int32_t SkCodec_getPixels(void* self, void* info, void* pixels, uint64_t rowBytes, void* arg3) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getPixels(*reinterpret_cast<const SkImageInfo*>(info), (void *)pixels, rowBytes, (const SkCodec::Options *)arg3));
}

extern "C" SK_C_API int32_t SkCodec_getPixels_2(void* self, void* info, void* pixels, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getPixels(*reinterpret_cast<const SkImageInfo*>(info), (void *)pixels, rowBytes));
}

extern "C" SK_C_API int32_t SkCodec_getPixels_3(void* self, void* pm, void* opts) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getPixels(*reinterpret_cast<const SkPixmap*>(pm), (const SkCodec::Options *)opts));
}

extern "C" SK_C_API bool SkCodec_queryYUVAInfo(void* self, void* supportedDataTypes, void* yuvaPixmapInfo) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<bool>(_self->queryYUVAInfo(*reinterpret_cast<const SkYUVAPixmapInfo::SupportedDataTypes*>(supportedDataTypes), (SkYUVAPixmapInfo *)yuvaPixmapInfo));
}

extern "C" SK_C_API int32_t SkCodec_getYUVAPlanes(void* self, void* yuvaPixmaps) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getYUVAPlanes(*reinterpret_cast<const SkYUVAPixmaps*>(yuvaPixmaps)));
}

extern "C" SK_C_API int32_t SkCodec_startIncrementalDecode(void* self, void* dstInfo, void* dst, uint64_t rowBytes, void* arg3) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->startIncrementalDecode(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dst, rowBytes, (const SkCodec::Options *)arg3));
}

extern "C" SK_C_API int32_t SkCodec_startIncrementalDecode_2(void* self, void* dstInfo, void* dst, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->startIncrementalDecode(*reinterpret_cast<const SkImageInfo*>(dstInfo), (void *)dst, rowBytes));
}

extern "C" SK_C_API int32_t SkCodec_incrementalDecode(void* self, void* rowsDecoded) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->incrementalDecode((int *)rowsDecoded));
}

extern "C" SK_C_API int32_t SkCodec_startScanlineDecode(void* self, void* dstInfo, void* options) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->startScanlineDecode(*reinterpret_cast<const SkImageInfo*>(dstInfo), (const SkCodec::Options *)options));
}

extern "C" SK_C_API int32_t SkCodec_startScanlineDecode_2(void* self, void* dstInfo) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->startScanlineDecode(*reinterpret_cast<const SkImageInfo*>(dstInfo)));
}

extern "C" SK_C_API int32_t SkCodec_getScanlines(void* self, void* dst, int32_t countLines, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getScanlines((void *)dst, countLines, rowBytes));
}

extern "C" SK_C_API bool SkCodec_skipScanlines(void* self, int32_t countLines) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<bool>(_self->skipScanlines(countLines));
}

extern "C" SK_C_API int32_t SkCodec_getScanlineOrder(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getScanlineOrder());
}

extern "C" SK_C_API int32_t SkCodec_nextScanline(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->nextScanline());
}

extern "C" SK_C_API int32_t SkCodec_outputScanline(void* self, int32_t inputScanline) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->outputScanline(inputScanline));
}

extern "C" SK_C_API int32_t SkCodec_getFrameCount(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getFrameCount());
}

extern "C" SK_C_API bool SkCodec_getFrameInfo(void* self, int32_t index, void* info) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<bool>(_self->getFrameInfo(index, (SkCodec::FrameInfo *)info));
}

extern "C" SK_C_API int32_t SkCodec_getRepetitionCount(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->getRepetitionCount());
}

extern "C" SK_C_API int32_t SkCodec_isAnimated(void* self) {
    auto* _self = reinterpret_cast<SkCodec*>(self);
    return static_cast<int32_t>(_self->isAnimated());
}

extern "C" SK_C_API void SkCodecs_Register(void* d) {
    SkCodecs::Register(*reinterpret_cast<SkCodecs::Decoder*>(d));
}
