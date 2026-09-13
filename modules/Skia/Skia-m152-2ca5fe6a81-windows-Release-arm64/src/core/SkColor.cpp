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
#include "include/core/SkColor.h"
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

extern "C" SK_C_API uint32_t sk_SkColorSetARGB(uint32_t a, uint32_t r, uint32_t g, uint32_t b) {
    return static_cast<uint32_t>(SkColorSetARGB(a, r, g, b));
}

extern "C" SK_C_API uint32_t sk_SkColorSetA(uint32_t c, uint32_t a) {
    return static_cast<uint32_t>(SkColorSetA(c, a));
}

extern "C" SK_C_API void sk_SkRGBToHSV(uint32_t red, uint32_t green, uint32_t blue, void* hsv) {
    SkRGBToHSV(red, green, blue, reinterpret_cast<float*>(hsv));
}

extern "C" SK_C_API void sk_SkColorToHSV(uint32_t color, void* hsv) {
    SkColorToHSV(color, reinterpret_cast<float*>(hsv));
}

extern "C" SK_C_API uint32_t sk_SkHSVToColor(uint32_t alpha, void* hsv) {
    return static_cast<uint32_t>(SkHSVToColor(alpha, reinterpret_cast<float*>(hsv)));
}

extern "C" SK_C_API uint32_t sk_SkHSVToColor_2(void* hsv) {
    return static_cast<uint32_t>(SkHSVToColor(reinterpret_cast<float*>(hsv)));
}

extern "C" SK_C_API uint32_t sk_SkPreMultiplyARGB(uint32_t a, uint32_t r, uint32_t g, uint32_t b) {
    return static_cast<uint32_t>(SkPreMultiplyARGB(a, r, g, b));
}

extern "C" SK_C_API uint32_t sk_SkPreMultiplyColor(uint32_t c) {
    return static_cast<uint32_t>(SkPreMultiplyColor(c));
}
