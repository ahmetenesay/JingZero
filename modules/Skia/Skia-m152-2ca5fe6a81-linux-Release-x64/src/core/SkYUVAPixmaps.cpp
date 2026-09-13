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
#include "include/core/SkYUVAPixmaps.h"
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

extern "C" SK_C_API int32_t SkYUVAPixmapInfo_DefaultColorTypeForDataType(int32_t dataType, int32_t numChannels) {
    return static_cast<int32_t>(SkYUVAPixmapInfo::DefaultColorTypeForDataType(static_cast<SkYUVAPixmapInfo::DataType>(dataType), numChannels));
}

extern "C" SK_C_API void* SkYUVAPixmapInfo_yuvaInfo(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return (void*)&(_self->yuvaInfo());
}

extern "C" SK_C_API int32_t SkYUVAPixmapInfo_yuvColorSpace(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<int32_t>(_self->yuvColorSpace());
}

extern "C" SK_C_API int32_t SkYUVAPixmapInfo_numPlanes(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<int32_t>(_self->numPlanes());
}

extern "C" SK_C_API int32_t SkYUVAPixmapInfo_dataType(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<int32_t>(_self->dataType());
}

extern "C" SK_C_API uint64_t SkYUVAPixmapInfo_rowBytes(void* self, int32_t i) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<uint64_t>(_self->rowBytes(i));
}

extern "C" SK_C_API void* SkYUVAPixmapInfo_planeInfo(void* self, int32_t i) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return (void*)&(_self->planeInfo(i));
}

extern "C" SK_C_API uint64_t SkYUVAPixmapInfo_computeTotalBytes(void* self, void* planeSizes) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<uint64_t>(_self->computeTotalBytes(reinterpret_cast<size_t*>(planeSizes)));
}

extern "C" SK_C_API bool SkYUVAPixmapInfo_initPixmapsFromSingleAllocation(void* self, void* memory, void* pixmaps) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<bool>(_self->initPixmapsFromSingleAllocation((void *)memory, reinterpret_cast<SkPixmap*>(pixmaps)));
}

extern "C" SK_C_API bool SkYUVAPixmapInfo_isValid(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<bool>(_self->isValid());
}

extern "C" SK_C_API bool SkYUVAPixmapInfo_isSupported(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkYUVAPixmapInfo*>(self);
    return static_cast<bool>(_self->isSupported(*reinterpret_cast<const SkYUVAPixmapInfo::SupportedDataTypes*>(arg0)));
}

extern "C" SK_C_API int32_t SkYUVAPixmaps_RecommendedRGBAColorType(int32_t arg0) {
    return static_cast<int32_t>(SkYUVAPixmaps::RecommendedRGBAColorType(static_cast<SkYUVAPixmapInfo::DataType>(arg0)));
}

extern "C" SK_C_API void* SkYUVAPixmaps_Allocate(void* yuvaPixmapInfo) {
    return (void*)(new SkYUVAPixmaps(SkYUVAPixmaps::Allocate(*reinterpret_cast<const SkYUVAPixmapInfo*>(yuvaPixmapInfo))));
}

extern "C" SK_C_API void* SkYUVAPixmaps_FromData(void* arg0, void* arg1) {
    return (void*)(new SkYUVAPixmaps(SkYUVAPixmaps::FromData(*reinterpret_cast<const SkYUVAPixmapInfo*>(arg0), sk_ref_sp(reinterpret_cast<SkData*>(arg1)))));
}

extern "C" SK_C_API void* SkYUVAPixmaps_MakeCopy(void* src) {
    return (void*)(new SkYUVAPixmaps(SkYUVAPixmaps::MakeCopy(*reinterpret_cast<const SkYUVAPixmaps*>(src))));
}

extern "C" SK_C_API void* SkYUVAPixmaps_FromExternalMemory(void* arg0, void* memory) {
    return (void*)(new SkYUVAPixmaps(SkYUVAPixmaps::FromExternalMemory(*reinterpret_cast<const SkYUVAPixmapInfo*>(arg0), (void *)memory)));
}

extern "C" SK_C_API void* SkYUVAPixmaps_FromExternalPixmaps(void* arg0, void* arg1) {
    return (void*)(new SkYUVAPixmaps(SkYUVAPixmaps::FromExternalPixmaps(*reinterpret_cast<const SkYUVAInfo*>(arg0), reinterpret_cast<SkPixmap*>(arg1))));
}

extern "C" SK_C_API bool SkYUVAPixmaps_isValid(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmaps*>(self);
    return static_cast<bool>(_self->isValid());
}

extern "C" SK_C_API void* SkYUVAPixmaps_yuvaInfo(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmaps*>(self);
    return (void*)&(_self->yuvaInfo());
}

extern "C" SK_C_API int32_t SkYUVAPixmaps_dataType(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmaps*>(self);
    return static_cast<int32_t>(_self->dataType());
}

extern "C" SK_C_API void* SkYUVAPixmaps_pixmapsInfo(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmaps*>(self);
    return (void*)(new SkYUVAPixmapInfo(_self->pixmapsInfo()));
}

extern "C" SK_C_API int32_t SkYUVAPixmaps_numPlanes(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmaps*>(self);
    return static_cast<int32_t>(_self->numPlanes());
}

extern "C" SK_C_API void* SkYUVAPixmaps_plane(void* self, int32_t i) {
    auto* _self = reinterpret_cast<SkYUVAPixmaps*>(self);
    return (void*)&(_self->plane(i));
}

extern "C" SK_C_API bool SkYUVAPixmaps_ownsStorage(void* self) {
    auto* _self = reinterpret_cast<SkYUVAPixmaps*>(self);
    return static_cast<bool>(_self->ownsStorage());
}
