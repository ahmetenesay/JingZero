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
#include "include/gpu/graphite/precompile/PrecompileColorFilter.h"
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

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilter_makeComposed(void* self, void* inner) {
    auto* _self = reinterpret_cast<skgpu::graphite::PrecompileColorFilter*>(self);
    return (void*)(_self->makeComposed(sk_ref_sp(reinterpret_cast<skgpu::graphite::PrecompileColorFilter*>(inner))).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_Blend() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::Blend().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_Matrix(bool clamp) {
    return (void*)(skgpu::graphite::PrecompileColorFilters::Matrix(clamp).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_HSLAMatrix() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::HSLAMatrix().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_LinearToSRGBGamma() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::LinearToSRGBGamma().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_SRGBToLinearGamma() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::SRGBToLinearGamma().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_Table() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::Table().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_Lighting() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::Lighting().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_HighContrast() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::HighContrast().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_Luma() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::Luma().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileColorFilters_Overdraw() {
    return (void*)(skgpu::graphite::PrecompileColorFilters::Overdraw().release());
}
