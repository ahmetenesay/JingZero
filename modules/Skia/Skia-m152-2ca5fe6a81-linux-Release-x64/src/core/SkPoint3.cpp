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
#include "include/core/SkPoint3.h"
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

extern "C" SK_C_API void* SkPoint3_Make(float x, float y, float z) {
    return (void*)(new SkPoint3(SkPoint3::Make(x, y, z)));
}

extern "C" SK_C_API float SkPoint3_x(void* self) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return static_cast<float>(_self->x());
}

extern "C" SK_C_API float SkPoint3_y(void* self) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return static_cast<float>(_self->y());
}

extern "C" SK_C_API float SkPoint3_z(void* self) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return static_cast<float>(_self->z());
}

extern "C" SK_C_API void SkPoint3_set(void* self, float x, float y, float z) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    _self->set(x, y, z);
}

extern "C" SK_C_API float SkPoint3_Length(float x, float y, float z) {
    return static_cast<float>(SkPoint3::Length(x, y, z));
}

extern "C" SK_C_API float SkPoint3_length(void* self) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return static_cast<float>(_self->length());
}

extern "C" SK_C_API bool SkPoint3_normalize(void* self) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return static_cast<bool>(_self->normalize());
}

extern "C" SK_C_API void* SkPoint3_makeScale(void* self, float scale) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return (void*)(new SkPoint3(_self->makeScale(scale)));
}

extern "C" SK_C_API void SkPoint3_scale(void* self, float value) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    _self->scale(value);
}

extern "C" SK_C_API bool SkPoint3_isFinite(void* self) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return static_cast<bool>(_self->isFinite());
}

extern "C" SK_C_API float SkPoint3_DotProduct(void* a, void* b) {
    return static_cast<float>(SkPoint3::DotProduct(*reinterpret_cast<const SkPoint3*>(a), *reinterpret_cast<const SkPoint3*>(b)));
}

extern "C" SK_C_API float SkPoint3_dot(void* self, void* vec) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return static_cast<float>(_self->dot(*reinterpret_cast<const SkPoint3*>(vec)));
}

extern "C" SK_C_API void* SkPoint3_CrossProduct(void* a, void* b) {
    return (void*)(new SkPoint3(SkPoint3::CrossProduct(*reinterpret_cast<const SkPoint3*>(a), *reinterpret_cast<const SkPoint3*>(b))));
}

extern "C" SK_C_API void* SkPoint3_cross(void* self, void* vec) {
    auto* _self = reinterpret_cast<SkPoint3*>(self);
    return (void*)(new SkPoint3(_self->cross(*reinterpret_cast<const SkPoint3*>(vec))));
}
