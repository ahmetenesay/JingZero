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
#include "include/effects/SkImageFilters.h"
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

extern "C" SK_C_API void* SkImageFilters_Arithmetic(float k1, float k2, float k3, float k4, bool enforcePMColor, void* background, void* foreground, void* cropRect) {
    return (void*)(SkImageFilters::Arithmetic(k1, k2, k3, k4, enforcePMColor, sk_ref_sp(reinterpret_cast<SkImageFilter*>(background)), sk_ref_sp(reinterpret_cast<SkImageFilter*>(foreground)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Blend(int32_t mode, void* background, void* foreground, void* cropRect) {
    return (void*)(SkImageFilters::Blend(static_cast<SkBlendMode>(mode), sk_ref_sp(reinterpret_cast<SkImageFilter*>(background)), sk_ref_sp(reinterpret_cast<SkImageFilter*>(foreground)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Blur(float sigmaX, float sigmaY, int32_t tileMode, void* input, void* cropRect) {
    return (void*)(SkImageFilters::Blur(sigmaX, sigmaY, static_cast<SkTileMode>(tileMode), sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Blur_2(float sigmaX, float sigmaY, void* input, void* cropRect) {
    return (void*)(SkImageFilters::Blur(sigmaX, sigmaY, sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Compose(void* outer, void* inner) {
    return (void*)(SkImageFilters::Compose(sk_ref_sp(reinterpret_cast<SkImageFilter*>(outer)), sk_ref_sp(reinterpret_cast<SkImageFilter*>(inner))).release());
}

extern "C" SK_C_API void* SkImageFilters_Crop(void* rect, int32_t tileMode, void* input) {
    return (void*)(SkImageFilters::Crop(*reinterpret_cast<const SkRect*>(rect), static_cast<SkTileMode>(tileMode), sk_ref_sp(reinterpret_cast<SkImageFilter*>(input))).release());
}

extern "C" SK_C_API void* SkImageFilters_Crop_2(void* rect, void* input) {
    return (void*)(SkImageFilters::Crop(*reinterpret_cast<const SkRect*>(rect), sk_ref_sp(reinterpret_cast<SkImageFilter*>(input))).release());
}

extern "C" SK_C_API void* SkImageFilters_DisplacementMap(int32_t xChannelSelector, int32_t yChannelSelector, float scale, void* displacement, void* color, void* cropRect) {
    return (void*)(SkImageFilters::DisplacementMap(static_cast<SkColorChannel>(xChannelSelector), static_cast<SkColorChannel>(yChannelSelector), scale, sk_ref_sp(reinterpret_cast<SkImageFilter*>(displacement)), sk_ref_sp(reinterpret_cast<SkImageFilter*>(color)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_DropShadow(float dx, float dy, float sigmaX, float sigmaY, void* color, void* colorSpace, void* input, void* cropRect) {
    return (void*)(SkImageFilters::DropShadow(dx, dy, sigmaX, sigmaY, *reinterpret_cast<SkRGBA4f<kUnpremul_SkAlphaType>*>(color), sk_ref_sp(reinterpret_cast<SkColorSpace*>(colorSpace)), sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_DropShadow_2(float dx, float dy, float sigmaX, float sigmaY, uint32_t color, void* input, void* cropRect) {
    return (void*)(SkImageFilters::DropShadow(dx, dy, sigmaX, sigmaY, color, sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_DropShadowOnly(float dx, float dy, float sigmaX, float sigmaY, void* color, void* arg5, void* input, void* cropRect) {
    return (void*)(SkImageFilters::DropShadowOnly(dx, dy, sigmaX, sigmaY, *reinterpret_cast<SkRGBA4f<kUnpremul_SkAlphaType>*>(color), sk_ref_sp(reinterpret_cast<SkColorSpace*>(arg5)), sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_DropShadowOnly_2(float dx, float dy, float sigmaX, float sigmaY, uint32_t color, void* input, void* cropRect) {
    return (void*)(SkImageFilters::DropShadowOnly(dx, dy, sigmaX, sigmaY, color, sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Empty() {
    return (void*)(SkImageFilters::Empty().release());
}

extern "C" SK_C_API void* SkImageFilters_MatrixConvolution(void* kernelSize, void* kernel, float gain, float bias, void* kernelOffset, int32_t tileMode, bool convolveAlpha, void* input, void* cropRect) {
    return (void*)(SkImageFilters::MatrixConvolution(*reinterpret_cast<const SkISize*>(kernelSize), reinterpret_cast<float*>(kernel), gain, bias, *reinterpret_cast<const SkIPoint*>(kernelOffset), static_cast<SkTileMode>(tileMode), convolveAlpha, sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Merge(void* first, void* second, void* cropRect) {
    return (void*)(SkImageFilters::Merge(sk_ref_sp(reinterpret_cast<SkImageFilter*>(first)), sk_ref_sp(reinterpret_cast<SkImageFilter*>(second)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Offset(float dx, float dy, void* input, void* cropRect) {
    return (void*)(SkImageFilters::Offset(dx, dy, sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Picture(void* pic, void* targetRect) {
    return (void*)(SkImageFilters::Picture(sk_ref_sp(reinterpret_cast<SkPicture*>(pic)), *reinterpret_cast<const SkRect*>(targetRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Picture_2(void* pic) {
    return (void*)(SkImageFilters::Picture(sk_ref_sp(reinterpret_cast<SkPicture*>(pic))).release());
}

extern "C" SK_C_API void* SkImageFilters_Shader(void* shader, void* cropRect) {
    return (void*)(SkImageFilters::Shader(sk_ref_sp(reinterpret_cast<SkShader*>(shader)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Shader_2(void* shader, int32_t dither, void* cropRect) {
    return (void*)(SkImageFilters::Shader(sk_ref_sp(reinterpret_cast<SkShader*>(shader)), static_cast<SkImageFilters::Dither>(dither), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Tile(void* src, void* dst, void* input) {
    return (void*)(SkImageFilters::Tile(*reinterpret_cast<const SkRect*>(src), *reinterpret_cast<const SkRect*>(dst), sk_ref_sp(reinterpret_cast<SkImageFilter*>(input))).release());
}

extern "C" SK_C_API void* SkImageFilters_Dilate(float radiusX, float radiusY, void* input, void* cropRect) {
    return (void*)(SkImageFilters::Dilate(radiusX, radiusY, sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}

extern "C" SK_C_API void* SkImageFilters_Erode(float radiusX, float radiusY, void* input, void* cropRect) {
    return (void*)(SkImageFilters::Erode(radiusX, radiusY, sk_ref_sp(reinterpret_cast<SkImageFilter*>(input)), *reinterpret_cast<const SkImageFilters::CropRect*>(cropRect)).release());
}
