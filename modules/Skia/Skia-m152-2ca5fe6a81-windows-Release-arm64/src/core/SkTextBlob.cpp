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
#include "include/core/SkTextBlob.h"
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

extern "C" SK_C_API void* SkTextBlob_bounds(void* self) {
    auto* _self = reinterpret_cast<SkTextBlob*>(self);
    return (void*)&(_self->bounds());
}

extern "C" SK_C_API uint32_t SkTextBlob_uniqueID(void* self) {
    auto* _self = reinterpret_cast<SkTextBlob*>(self);
    return static_cast<uint32_t>(_self->uniqueID());
}

extern "C" SK_C_API int32_t SkTextBlob_getIntercepts(void* self, void* bounds, void* intervals, void* paint) {
    auto* _self = reinterpret_cast<SkTextBlob*>(self);
    return static_cast<int32_t>(_self->getIntercepts(reinterpret_cast<float*>(bounds), reinterpret_cast<float*>(intervals), (const SkPaint *)paint));
}

extern "C" SK_C_API void* SkTextBlob_MakeFromText(void* text, uint64_t byteLength, void* font, int32_t encoding) {
    return (void*)(SkTextBlob::MakeFromText((const void *)text, byteLength, *reinterpret_cast<const SkFont*>(font), static_cast<SkTextEncoding>(encoding)).release());
}

extern "C" SK_C_API void* SkTextBlob_MakeFromString(void* string, void* font, int32_t encoding) {
    return (void*)(SkTextBlob::MakeFromString((const char *)string, *reinterpret_cast<const SkFont*>(font), static_cast<SkTextEncoding>(encoding)).release());
}

extern "C" SK_C_API void* SkTextBlobBuilder_make(void* self) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)(_self->make().release());
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRun(void* self, void* font, int32_t count, float x, float y, void* bounds) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRun(*reinterpret_cast<const SkFont*>(font), count, x, y, (const SkRect *)bounds));
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRunPosH(void* self, void* font, int32_t count, float y, void* bounds) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRunPosH(*reinterpret_cast<const SkFont*>(font), count, y, (const SkRect *)bounds));
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRunPos(void* self, void* font, int32_t count, void* bounds) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRunPos(*reinterpret_cast<const SkFont*>(font), count, (const SkRect *)bounds));
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRunRSXform(void* self, void* font, int32_t count) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRunRSXform(*reinterpret_cast<const SkFont*>(font), count));
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRunText(void* self, void* font, int32_t count, float x, float y, int32_t textByteCount, void* bounds) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRunText(*reinterpret_cast<const SkFont*>(font), count, x, y, textByteCount, (const SkRect *)bounds));
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRunTextPosH(void* self, void* font, int32_t count, float y, int32_t textByteCount, void* bounds) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRunTextPosH(*reinterpret_cast<const SkFont*>(font), count, y, textByteCount, (const SkRect *)bounds));
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRunTextPos(void* self, void* font, int32_t count, int32_t textByteCount, void* bounds) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRunTextPos(*reinterpret_cast<const SkFont*>(font), count, textByteCount, (const SkRect *)bounds));
}

extern "C" SK_C_API void* SkTextBlobBuilder_allocRunTextRSXform(void* self, void* font, int32_t count, int32_t textByteCount, void* bounds) {
    auto* _self = reinterpret_cast<SkTextBlobBuilder*>(self);
    return (void*)&(_self->allocRunTextRSXform(*reinterpret_cast<const SkFont*>(font), count, textByteCount, (const SkRect *)bounds));
}
