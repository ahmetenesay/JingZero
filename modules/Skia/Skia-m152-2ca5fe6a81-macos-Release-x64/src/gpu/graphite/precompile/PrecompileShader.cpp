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
#include "include/gpu/graphite/precompile/PrecompileShader.h"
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

extern "C" SK_C_API void* skgpu_graphite_PrecompileShader_makeWithLocalMatrix(void* self, bool isPerspective) {
    auto* _self = reinterpret_cast<skgpu::graphite::PrecompileShader*>(self);
    return (void*)(_self->makeWithLocalMatrix(isPerspective).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShader_makeWithWorkingColorSpace(void* self, void* inputCS, void* outputCS) {
    auto* _self = reinterpret_cast<skgpu::graphite::PrecompileShader*>(self);
    return (void*)(_self->makeWithWorkingColorSpace(sk_ref_sp(reinterpret_cast<SkColorSpace*>(inputCS)), sk_ref_sp(reinterpret_cast<SkColorSpace*>(outputCS))).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_Empty() {
    return (void*)(skgpu::graphite::PrecompileShaders::Empty().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_Color() {
    return (void*)(skgpu::graphite::PrecompileShaders::Color().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_Color_2(void* arg0) {
    return (void*)(skgpu::graphite::PrecompileShaders::Color(sk_ref_sp(reinterpret_cast<SkColorSpace*>(arg0))).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_MakeFractalNoise() {
    return (void*)(skgpu::graphite::PrecompileShaders::MakeFractalNoise().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_MakeTurbulence() {
    return (void*)(skgpu::graphite::PrecompileShaders::MakeTurbulence().release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_LinearGradient(int32_t arg0, void* arg1) {
    return (void*)(skgpu::graphite::PrecompileShaders::LinearGradient(static_cast<skgpu::graphite::PrecompileShaders::GradientShaderFlags>(arg0), *reinterpret_cast<SkGradient::Interpolation*>(arg1)).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_RadialGradient(int32_t arg0, void* arg1) {
    return (void*)(skgpu::graphite::PrecompileShaders::RadialGradient(static_cast<skgpu::graphite::PrecompileShaders::GradientShaderFlags>(arg0), *reinterpret_cast<SkGradient::Interpolation*>(arg1)).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_TwoPointConicalGradient(int32_t arg0, void* arg1) {
    return (void*)(skgpu::graphite::PrecompileShaders::TwoPointConicalGradient(static_cast<skgpu::graphite::PrecompileShaders::GradientShaderFlags>(arg0), *reinterpret_cast<SkGradient::Interpolation*>(arg1)).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_SweepGradient(int32_t arg0, void* arg1) {
    return (void*)(skgpu::graphite::PrecompileShaders::SweepGradient(static_cast<skgpu::graphite::PrecompileShaders::GradientShaderFlags>(arg0), *reinterpret_cast<SkGradient::Interpolation*>(arg1)).release());
}

extern "C" SK_C_API void* skgpu_graphite_PrecompileShaders_Picture() {
    return (void*)(skgpu::graphite::PrecompileShaders::Picture().release());
}
