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
#include "include/core/SkImageGenerator.h"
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

extern "C" SK_C_API uint32_t SkImageGenerator_uniqueID(void* self) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<uint32_t>(_self->uniqueID());
}

extern "C" SK_C_API void* SkImageGenerator_refEncodedData(void* self) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return (void*)(_self->refEncodedData().release());
}

extern "C" SK_C_API void* SkImageGenerator_getInfo(void* self) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return (void*)&(_self->getInfo());
}

extern "C" SK_C_API bool SkImageGenerator_isValid(void* self, void* recorder) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<bool>(_self->isValid((SkRecorder *)recorder));
}

extern "C" SK_C_API bool SkImageGenerator_isProtected(void* self) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<bool>(_self->isProtected());
}

extern "C" SK_C_API bool SkImageGenerator_getPixels(void* self, void* info, void* pixels, uint64_t rowBytes) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<bool>(_self->getPixels(*reinterpret_cast<const SkImageInfo*>(info), (void *)pixels, rowBytes));
}

extern "C" SK_C_API bool SkImageGenerator_getPixels_2(void* self, void* pm) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<bool>(_self->getPixels(*reinterpret_cast<const SkPixmap*>(pm)));
}

extern "C" SK_C_API bool SkImageGenerator_queryYUVAInfo(void* self, void* supportedDataTypes, void* yuvaPixmapInfo) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<bool>(_self->queryYUVAInfo(*reinterpret_cast<const SkYUVAPixmapInfo::SupportedDataTypes*>(supportedDataTypes), (SkYUVAPixmapInfo *)yuvaPixmapInfo));
}

extern "C" SK_C_API bool SkImageGenerator_getYUVAPlanes(void* self, void* yuvaPixmaps) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<bool>(_self->getYUVAPlanes(*reinterpret_cast<const SkYUVAPixmaps*>(yuvaPixmaps)));
}

extern "C" SK_C_API bool SkImageGenerator_isTextureGenerator(void* self) {
    auto* _self = reinterpret_cast<SkImageGenerator*>(self);
    return static_cast<bool>(_self->isTextureGenerator());
}
