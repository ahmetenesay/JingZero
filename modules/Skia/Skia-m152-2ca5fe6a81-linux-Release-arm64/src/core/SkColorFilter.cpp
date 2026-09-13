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
#include "include/core/SkColorFilter.h"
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

extern "C" SK_C_API bool SkColorFilter_asAColorMode(void* self, void* color, void* mode) {
    auto* _self = reinterpret_cast<SkColorFilter*>(self);
    return static_cast<bool>(_self->asAColorMode((unsigned int *)color, (SkBlendMode *)mode));
}

extern "C" SK_C_API bool SkColorFilter_asAColorMatrix(void* self, void* matrix) {
    auto* _self = reinterpret_cast<SkColorFilter*>(self);
    return static_cast<bool>(_self->asAColorMatrix(reinterpret_cast<float*>(matrix)));
}

extern "C" SK_C_API bool SkColorFilter_isAlphaUnchanged(void* self) {
    auto* _self = reinterpret_cast<SkColorFilter*>(self);
    return static_cast<bool>(_self->isAlphaUnchanged());
}

extern "C" SK_C_API void* SkColorFilter_filterColor4f(void* self, void* srcColor, void* srcCS, void* dstCS) {
    auto* _self = reinterpret_cast<SkColorFilter*>(self);
    return (void*)(new SkRGBA4f<kUnpremul_SkAlphaType>(_self->filterColor4f(*reinterpret_cast<const SkRGBA4f<kUnpremul_SkAlphaType>*>(srcColor), (SkColorSpace *)srcCS, (SkColorSpace *)dstCS)));
}

extern "C" SK_C_API void* SkColorFilter_makeComposed(void* self, void* inner) {
    auto* _self = reinterpret_cast<SkColorFilter*>(self);
    return (void*)(_self->makeComposed(sk_ref_sp(reinterpret_cast<SkColorFilter*>(inner))).release());
}

extern "C" SK_C_API void* SkColorFilter_Deserialize(void* data, uint64_t size, void* procs) {
    return (void*)(SkColorFilter::Deserialize((const void *)data, size, (const SkDeserialProcs *)procs).release());
}

extern "C" SK_C_API void* SkColorFilters_Blend(uint32_t c, int32_t mode) {
    return (void*)(SkColorFilters::Blend(c, static_cast<SkBlendMode>(mode)).release());
}

extern "C" SK_C_API void* SkColorFilters_Matrix(void* rowMajor, int32_t clamp) {
    return (void*)(SkColorFilters::Matrix(reinterpret_cast<float*>(rowMajor), static_cast<SkColorFilters::Clamp>(clamp)).release());
}

extern "C" SK_C_API void* SkColorFilters_HSLAMatrix(void* rowMajor) {
    return (void*)(SkColorFilters::HSLAMatrix(reinterpret_cast<float*>(rowMajor)).release());
}

extern "C" SK_C_API void* SkColorFilters_LinearToSRGBGamma() {
    return (void*)(SkColorFilters::LinearToSRGBGamma().release());
}

extern "C" SK_C_API void* SkColorFilters_SRGBToLinearGamma() {
    return (void*)(SkColorFilters::SRGBToLinearGamma().release());
}

extern "C" SK_C_API void* SkColorFilters_Lerp(float t, void* dst, void* src) {
    return (void*)(SkColorFilters::Lerp(t, sk_ref_sp(reinterpret_cast<SkColorFilter*>(dst)), sk_ref_sp(reinterpret_cast<SkColorFilter*>(src))).release());
}

extern "C" SK_C_API void* SkColorFilters_Table(void* table) {
    return (void*)(SkColorFilters::Table(reinterpret_cast<unsigned char*>(table)).release());
}

extern "C" SK_C_API void* SkColorFilters_TableARGB(void* tableA, void* tableR, void* tableG, void* tableB) {
    return (void*)(SkColorFilters::TableARGB(reinterpret_cast<unsigned char*>(tableA), reinterpret_cast<unsigned char*>(tableR), reinterpret_cast<unsigned char*>(tableG), reinterpret_cast<unsigned char*>(tableB)).release());
}

extern "C" SK_C_API void* SkColorFilters_Lighting(uint32_t mul, uint32_t add) {
    return (void*)(SkColorFilters::Lighting(mul, add).release());
}
