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
#include "include/utils/SkParse.h"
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

extern "C" SK_C_API int32_t SkParse_Count(void* str) {
    return static_cast<int32_t>(SkParse::Count(reinterpret_cast<char*>(str)));
}

extern "C" SK_C_API int32_t SkParse_Count_2(void* str, char separator) {
    return static_cast<int32_t>(SkParse::Count(reinterpret_cast<char*>(str), separator));
}

extern "C" SK_C_API void* SkParse_FindColor(void* str, void* value) {
    return (void*)(SkParse::FindColor(reinterpret_cast<char*>(str), (unsigned int *)value));
}

extern "C" SK_C_API void* SkParse_FindHex(void* str, void* value) {
    return (void*)(SkParse::FindHex(reinterpret_cast<char*>(str), (uint32_t *)value));
}

extern "C" SK_C_API void* SkParse_FindNamedColor(void* str, uint64_t len, void* color) {
    return (void*)(SkParse::FindNamedColor(reinterpret_cast<char*>(str), len, (unsigned int *)color));
}

extern "C" SK_C_API void* SkParse_FindS32(void* str, void* value) {
    return (void*)(SkParse::FindS32(reinterpret_cast<char*>(str), (int32_t *)value));
}

extern "C" SK_C_API void* SkParse_FindScalar(void* str, void* value) {
    return (void*)(SkParse::FindScalar(reinterpret_cast<char*>(str), (float *)value));
}

extern "C" SK_C_API void* SkParse_FindScalars(void* str, void* value, int32_t count) {
    return (void*)(SkParse::FindScalars(reinterpret_cast<char*>(str), reinterpret_cast<float*>(value), count));
}

extern "C" SK_C_API bool SkParse_FindBool(void* str, void* value) {
    return static_cast<bool>(SkParse::FindBool(reinterpret_cast<char*>(str), (bool *)value));
}

extern "C" SK_C_API int32_t SkParse_FindList(void* str, void* list) {
    return static_cast<int32_t>(SkParse::FindList(reinterpret_cast<char*>(str), reinterpret_cast<char*>(list)));
}
