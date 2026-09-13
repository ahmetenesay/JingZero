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
#include "include/core/SkData.h"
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

extern "C" SK_C_API bool SkData_equals(void* self, void* other) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return static_cast<bool>(_self->equals((const SkData *)other));
}

extern "C" SK_C_API bool SkData_Equals(void* a, void* b) {
    return static_cast<bool>(SkData::Equals((const SkData *)a, (const SkData *)b));
}

extern "C" SK_C_API uint64_t SkData_size(void* self) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return static_cast<uint64_t>(_self->size());
}

extern "C" SK_C_API void* SkData_data(void* self) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return (void*)(_self->data());
}

extern "C" SK_C_API bool SkData_empty(void* self) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return static_cast<bool>(_self->empty());
}

extern "C" SK_C_API void* SkData_bytes(void* self) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return (void*)(_self->bytes());
}

extern "C" SK_C_API void* SkData_writable_data(void* self) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return (void*)(_self->writable_data());
}

extern "C" SK_C_API void* SkData_copySubset(void* self, uint64_t offset, uint64_t length) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return (void*)(_self->copySubset(offset, length).release());
}

extern "C" SK_C_API void* SkData_shareSubset(void* self, uint64_t offset, uint64_t length) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return (void*)(_self->shareSubset(offset, length).release());
}

extern "C" SK_C_API void* SkData_shareSubset_2(void* self, uint64_t offset, uint64_t length) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return (void*)(_self->shareSubset(offset, length).release());
}

extern "C" SK_C_API uint64_t SkData_copyRange(void* self, uint64_t offset, uint64_t length, void* buffer) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return static_cast<uint64_t>(_self->copyRange(offset, length, (void *)buffer));
}

extern "C" SK_C_API void* SkData_MakeWithCopy(void* data, uint64_t length) {
    return (void*)(SkData::MakeWithCopy((const void *)data, length).release());
}

extern "C" SK_C_API void* SkData_MakeUninitialized(uint64_t length) {
    return (void*)(SkData::MakeUninitialized(length).release());
}

extern "C" SK_C_API void* SkData_MakeZeroInitialized(uint64_t length) {
    return (void*)(SkData::MakeZeroInitialized(length).release());
}

extern "C" SK_C_API void* SkData_MakeWithCString(void* cstr) {
    return (void*)(SkData::MakeWithCString(reinterpret_cast<char*>(cstr)).release());
}

extern "C" SK_C_API void* SkData_MakeWithoutCopy(void* data, uint64_t length) {
    return (void*)(SkData::MakeWithoutCopy((const void *)data, length).release());
}

extern "C" SK_C_API void* SkData_MakeFromMalloc(void* data, uint64_t length) {
    return (void*)(SkData::MakeFromMalloc((const void *)data, length).release());
}

extern "C" SK_C_API void* SkData_MakeFromFileName(void* path) {
    return (void*)(SkData::MakeFromFileName(reinterpret_cast<char*>(path)).release());
}

extern "C" SK_C_API void* SkData_MakeFromFILE(void* f) {
    return (void*)(SkData::MakeFromFILE((FILE *)f).release());
}

extern "C" SK_C_API void* SkData_MakeFromFD(int32_t fd) {
    return (void*)(SkData::MakeFromFD(fd).release());
}

extern "C" SK_C_API void* SkData_MakeFromStream(void* arg0, uint64_t size) {
    return (void*)(SkData::MakeFromStream((SkStream *)arg0, size).release());
}

extern "C" SK_C_API void* SkData_MakeSubset(void* src, uint64_t offset, uint64_t length) {
    return (void*)(SkData::MakeSubset((const SkData *)src, offset, length).release());
}

extern "C" SK_C_API void* SkData_MakeEmpty() {
    return (void*)(SkData::MakeEmpty().release());
}

extern "C" SK_C_API bool SkData_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkData*>(self);
    return static_cast<bool>(_self->isEmpty());
}
