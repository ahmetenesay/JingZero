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
#include "include/gpu/graphite/TextureInfo.h"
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

extern "C" SK_C_API bool skgpu_graphite_TextureInfo_isValid(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::TextureInfo*>(self);
    return static_cast<bool>(_self->isValid());
}

extern "C" SK_C_API int32_t skgpu_graphite_TextureInfo_backend(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::TextureInfo*>(self);
    return static_cast<int32_t>(_self->backend());
}

extern "C" SK_C_API int32_t skgpu_graphite_TextureInfo_isProtected(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::TextureInfo*>(self);
    return static_cast<int32_t>(_self->isProtected());
}

extern "C" SK_C_API int32_t skgpu_graphite_TextureInfo_sampleCount(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::TextureInfo*>(self);
    return static_cast<int32_t>(_self->sampleCount());
}

extern "C" SK_C_API int32_t skgpu_graphite_TextureInfo_mipmapped(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::TextureInfo*>(self);
    return static_cast<int32_t>(_self->mipmapped());
}

extern "C" SK_C_API bool skgpu_graphite_TextureInfo_canBeFulfilledBy(void* self, void* that) {
    auto* _self = reinterpret_cast<skgpu::graphite::TextureInfo*>(self);
    return static_cast<bool>(_self->canBeFulfilledBy(*reinterpret_cast<const skgpu::graphite::TextureInfo*>(that)));
}

extern "C" SK_C_API void* skgpu_graphite_TextureInfo_toString(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::TextureInfo*>(self);
    return (void*)(new SkString(_self->toString()));
}
