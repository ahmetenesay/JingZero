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
#include "include/core/SkYUVAInfo.h"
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

extern "C" SK_C_API int32_t SkYUVAInfo_PlaneDimensions(void* imageDimensions, int32_t arg1, int32_t arg2, int32_t arg3, void* planeDimensions) {
    return static_cast<int32_t>(SkYUVAInfo::PlaneDimensions(*reinterpret_cast<SkISize*>(imageDimensions), static_cast<SkYUVAInfo::PlaneConfig>(arg1), static_cast<SkYUVAInfo::Subsampling>(arg2), static_cast<SkEncodedOrigin>(arg3), reinterpret_cast<SkISize*>(planeDimensions)));
}

extern "C" SK_C_API int32_t SkYUVAInfo_NumPlanes(int32_t arg0) {
    return static_cast<int32_t>(SkYUVAInfo::NumPlanes(static_cast<SkYUVAInfo::PlaneConfig>(arg0)));
}

extern "C" SK_C_API int32_t SkYUVAInfo_NumChannelsInPlane(int32_t arg0, int32_t i) {
    return static_cast<int32_t>(SkYUVAInfo::NumChannelsInPlane(static_cast<SkYUVAInfo::PlaneConfig>(arg0), i));
}

extern "C" SK_C_API bool SkYUVAInfo_HasAlpha(int32_t arg0) {
    return static_cast<bool>(SkYUVAInfo::HasAlpha(static_cast<SkYUVAInfo::PlaneConfig>(arg0)));
}

extern "C" SK_C_API int32_t SkYUVAInfo_planeConfig(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->planeConfig());
}

extern "C" SK_C_API int32_t SkYUVAInfo_subsampling(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->subsampling());
}

extern "C" SK_C_API void* SkYUVAInfo_dimensions(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return (void*)(new SkISize(_self->dimensions()));
}

extern "C" SK_C_API int32_t SkYUVAInfo_width(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->width());
}

extern "C" SK_C_API int32_t SkYUVAInfo_height(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->height());
}

extern "C" SK_C_API int32_t SkYUVAInfo_yuvColorSpace(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->yuvColorSpace());
}

extern "C" SK_C_API int32_t SkYUVAInfo_sitingX(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->sitingX());
}

extern "C" SK_C_API int32_t SkYUVAInfo_sitingY(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->sitingY());
}

extern "C" SK_C_API int32_t SkYUVAInfo_origin(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->origin());
}

extern "C" SK_C_API void* SkYUVAInfo_originMatrix(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return (void*)(new SkMatrix(_self->originMatrix()));
}

extern "C" SK_C_API void* SkYUVAInfo_inverseOriginMatrix(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return (void*)(new SkMatrix(_self->inverseOriginMatrix()));
}

extern "C" SK_C_API bool SkYUVAInfo_hasAlpha(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<bool>(_self->hasAlpha());
}

extern "C" SK_C_API int32_t SkYUVAInfo_planeDimensions(void* self, void* planeDimensions) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->planeDimensions(reinterpret_cast<SkISize*>(planeDimensions)));
}

extern "C" SK_C_API uint64_t SkYUVAInfo_computeTotalBytes(void* self, void* rowBytes, void* planeSizes) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<uint64_t>(_self->computeTotalBytes(reinterpret_cast<size_t*>(rowBytes), reinterpret_cast<size_t*>(planeSizes)));
}

extern "C" SK_C_API int32_t SkYUVAInfo_numPlanes(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->numPlanes());
}

extern "C" SK_C_API int32_t SkYUVAInfo_numChannelsInPlane(void* self, int32_t i) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<int32_t>(_self->numChannelsInPlane(i));
}

extern "C" SK_C_API void* SkYUVAInfo_makeSubsampling(void* self, int32_t arg0) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return (void*)(new SkYUVAInfo(_self->makeSubsampling(static_cast<SkYUVAInfo::Subsampling>(arg0))));
}

extern "C" SK_C_API void* SkYUVAInfo_makeDimensions(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return (void*)(new SkYUVAInfo(_self->makeDimensions(*reinterpret_cast<SkISize*>(arg0))));
}

extern "C" SK_C_API bool SkYUVAInfo_isValid(void* self) {
    auto* _self = reinterpret_cast<SkYUVAInfo*>(self);
    return static_cast<bool>(_self->isValid());
}
