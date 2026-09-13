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
#include "include/core/SkPicture.h"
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

extern "C" SK_C_API void* SkPicture_MakeFromStream(void* stream, void* procs) {
    return (void*)(SkPicture::MakeFromStream((SkStream *)stream, (const SkDeserialProcs *)procs).release());
}

extern "C" SK_C_API void* SkPicture_MakeFromData(void* data, void* procs) {
    return (void*)(SkPicture::MakeFromData((const SkData *)data, (const SkDeserialProcs *)procs).release());
}

extern "C" SK_C_API void* SkPicture_MakeFromData_2(void* data, uint64_t size, void* procs) {
    return (void*)(SkPicture::MakeFromData((const void *)data, size, (const SkDeserialProcs *)procs).release());
}

extern "C" SK_C_API void SkPicture_playback(void* self, void* canvas, void* callback) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    _self->playback((SkCanvas *)canvas, (SkPicture::AbortCallback *)callback);
}

extern "C" SK_C_API void* SkPicture_cullRect(void* self) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    return (void*)(new SkRect(_self->cullRect()));
}

extern "C" SK_C_API uint32_t SkPicture_uniqueID(void* self) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    return static_cast<uint32_t>(_self->uniqueID());
}

extern "C" SK_C_API void SkPicture_serialize(void* self, void* stream, void* procs) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    _self->serialize((SkWStream *)stream, (const SkSerialProcs *)procs);
}

extern "C" SK_C_API void* SkPicture_MakePlaceholder(void* cull) {
    return (void*)(SkPicture::MakePlaceholder(*reinterpret_cast<SkRect*>(cull)).release());
}

extern "C" SK_C_API int32_t SkPicture_approximateOpCount(void* self, bool nested) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    return static_cast<int32_t>(_self->approximateOpCount(nested));
}

extern "C" SK_C_API uint64_t SkPicture_approximateBytesUsed(void* self) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    return static_cast<uint64_t>(_self->approximateBytesUsed());
}

extern "C" SK_C_API void* SkPicture_makeShader(void* self, int32_t tmx, int32_t tmy, int32_t mode, void* localMatrix, void* tileRect) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    return (void*)(_self->makeShader(static_cast<SkTileMode>(tmx), static_cast<SkTileMode>(tmy), static_cast<SkFilterMode>(mode), (const SkMatrix *)localMatrix, (const SkRect *)tileRect).release());
}

extern "C" SK_C_API void* SkPicture_makeShader_2(void* self, int32_t tmx, int32_t tmy, int32_t mode) {
    auto* _self = reinterpret_cast<SkPicture*>(self);
    return (void*)(_self->makeShader(static_cast<SkTileMode>(tmx), static_cast<SkTileMode>(tmy), static_cast<SkFilterMode>(mode)).release());
}
