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
#include "include/effects/SkRuntimeEffect.h"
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

extern "C" SK_C_API void* SkRuntimeEffect_MakeForColorFilter(void* sksl, void* arg1) {
    return (void*)(new SkRuntimeEffect::Result(SkRuntimeEffect::MakeForColorFilter(*reinterpret_cast<SkString*>(sksl), *reinterpret_cast<const SkRuntimeEffect::Options*>(arg1))));
}

extern "C" SK_C_API void* SkRuntimeEffect_MakeForColorFilter_2(void* sksl) {
    return (void*)(new SkRuntimeEffect::Result(SkRuntimeEffect::MakeForColorFilter(*reinterpret_cast<SkString*>(sksl))));
}

extern "C" SK_C_API void* SkRuntimeEffect_MakeForShader(void* sksl, void* arg1) {
    return (void*)(new SkRuntimeEffect::Result(SkRuntimeEffect::MakeForShader(*reinterpret_cast<SkString*>(sksl), *reinterpret_cast<const SkRuntimeEffect::Options*>(arg1))));
}

extern "C" SK_C_API void* SkRuntimeEffect_MakeForShader_2(void* sksl) {
    return (void*)(new SkRuntimeEffect::Result(SkRuntimeEffect::MakeForShader(*reinterpret_cast<SkString*>(sksl))));
}

extern "C" SK_C_API void* SkRuntimeEffect_MakeForBlender(void* sksl, void* arg1) {
    return (void*)(new SkRuntimeEffect::Result(SkRuntimeEffect::MakeForBlender(*reinterpret_cast<SkString*>(sksl), *reinterpret_cast<const SkRuntimeEffect::Options*>(arg1))));
}

extern "C" SK_C_API void* SkRuntimeEffect_MakeForBlender_2(void* sksl) {
    return (void*)(new SkRuntimeEffect::Result(SkRuntimeEffect::MakeForBlender(*reinterpret_cast<SkString*>(sksl))));
}

extern "C" SK_C_API void* SkRuntimeEffect_makeColorFilter(void* self, void* uniforms) {
    auto* _self = reinterpret_cast<SkRuntimeEffect*>(self);
    return (void*)(_self->makeColorFilter(sk_ref_sp(reinterpret_cast<SkData*>(uniforms))).release());
}

extern "C" SK_C_API void* SkRuntimeEffect_MakeTraced(void* shader, void* traceCoord) {
    return (void*)(new SkRuntimeEffect::TracedShader(SkRuntimeEffect::MakeTraced(sk_ref_sp(reinterpret_cast<SkShader*>(shader)), *reinterpret_cast<const SkIPoint*>(traceCoord))));
}

extern "C" SK_C_API uint64_t SkRuntimeEffect_uniformSize(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffect*>(self);
    return static_cast<uint64_t>(_self->uniformSize());
}

extern "C" SK_C_API bool SkRuntimeEffect_allowShader(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffect*>(self);
    return static_cast<bool>(_self->allowShader());
}

extern "C" SK_C_API bool SkRuntimeEffect_allowColorFilter(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffect*>(self);
    return static_cast<bool>(_self->allowColorFilter());
}

extern "C" SK_C_API bool SkRuntimeEffect_allowBlender(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffect*>(self);
    return static_cast<bool>(_self->allowBlender());
}

extern "C" SK_C_API void SkRuntimeEffect_RegisterFlattenables() {
    SkRuntimeEffect::RegisterFlattenables();
}

extern "C" SK_C_API void* SkRuntimeEffectBuilder_effect(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffectBuilder*>(self);
    return (void*)(_self->effect());
}

extern "C" SK_C_API void* SkRuntimeEffectBuilder_uniforms(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffectBuilder*>(self);
    return (void*)(_self->uniforms().release());
}

extern "C" SK_C_API void* SkRuntimeEffectBuilder_makeShader(void* self, void* localMatrix) {
    auto* _self = reinterpret_cast<SkRuntimeEffectBuilder*>(self);
    return (void*)(_self->makeShader((const SkMatrix *)localMatrix).release());
}

extern "C" SK_C_API void* SkRuntimeEffectBuilder_makeColorFilter(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffectBuilder*>(self);
    return (void*)(_self->makeColorFilter().release());
}

extern "C" SK_C_API void* SkRuntimeEffectBuilder_makeBlender(void* self) {
    auto* _self = reinterpret_cast<SkRuntimeEffectBuilder*>(self);
    return (void*)(_self->makeBlender().release());
}
