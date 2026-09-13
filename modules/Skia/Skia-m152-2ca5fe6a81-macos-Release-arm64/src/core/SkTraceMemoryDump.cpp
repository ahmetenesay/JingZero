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
#include "include/core/SkTraceMemoryDump.h"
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

extern "C" SK_C_API void SkTraceMemoryDump_dumpNumericValue(void* self, void* dumpName, void* valueName, void* units, uint64_t value) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    _self->dumpNumericValue((const char *)dumpName, (const char *)valueName, (const char *)units, value);
}

extern "C" SK_C_API void SkTraceMemoryDump_dumpStringValue(void* self, void* arg0, void* arg1, void* arg2) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    _self->dumpStringValue((const char *)arg0, (const char *)arg1, (const char *)arg2);
}

extern "C" SK_C_API void SkTraceMemoryDump_setMemoryBacking(void* self, void* dumpName, void* backingType, void* backingObjectId) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    _self->setMemoryBacking((const char *)dumpName, (const char *)backingType, (const char *)backingObjectId);
}

extern "C" SK_C_API int32_t SkTraceMemoryDump_getRequestedDetails(void* self) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    return static_cast<int32_t>(_self->getRequestedDetails());
}

extern "C" SK_C_API bool SkTraceMemoryDump_shouldDumpWrappedObjects(void* self) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    return static_cast<bool>(_self->shouldDumpWrappedObjects());
}

extern "C" SK_C_API void SkTraceMemoryDump_dumpWrappedState(void* self, void* arg0, bool arg1) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    _self->dumpWrappedState((const char *)arg0, arg1);
}

extern "C" SK_C_API bool SkTraceMemoryDump_shouldDumpUnbudgetedObjects(void* self) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    return static_cast<bool>(_self->shouldDumpUnbudgetedObjects());
}

extern "C" SK_C_API void SkTraceMemoryDump_dumpBudgetedState(void* self, void* arg0, bool arg1) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    _self->dumpBudgetedState((const char *)arg0, arg1);
}

extern "C" SK_C_API bool SkTraceMemoryDump_shouldDumpSizelessObjects(void* self) {
    auto* _self = reinterpret_cast<SkTraceMemoryDump*>(self);
    return static_cast<bool>(_self->shouldDumpSizelessObjects());
}
