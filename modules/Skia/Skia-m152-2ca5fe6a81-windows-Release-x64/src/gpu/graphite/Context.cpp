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
#include "include/gpu/graphite/Context.h"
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

extern "C" SK_C_API int32_t skgpu_graphite_Context_backend(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<int32_t>(_self->backend());
}

extern "C" SK_C_API void* skgpu_graphite_Context_insertRecording(void* self, void* arg0) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return (void*)(new skgpu::graphite::InsertStatus(_self->insertRecording(*reinterpret_cast<const skgpu::graphite::InsertRecordingInfo*>(arg0))));
}

extern "C" SK_C_API bool skgpu_graphite_Context_submit(void* self, void* submitInfo) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<bool>(_self->submit(*reinterpret_cast<skgpu::graphite::SubmitInfo*>(submitInfo)));
}

extern "C" SK_C_API bool skgpu_graphite_Context_hasUnfinishedGpuWork(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<bool>(_self->hasUnfinishedGpuWork());
}

extern "C" SK_C_API bool skgpu_graphite_Context_hasPendingGPUWork(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<bool>(_self->hasPendingGPUWork());
}

extern "C" SK_C_API void skgpu_graphite_Context_checkAsyncWorkCompletion(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    _self->checkAsyncWorkCompletion();
}

extern "C" SK_C_API void skgpu_graphite_Context_freeGpuResources(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    _self->freeGpuResources();
}

extern "C" SK_C_API uint64_t skgpu_graphite_Context_currentBudgetedBytes(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<uint64_t>(_self->currentBudgetedBytes());
}

extern "C" SK_C_API uint64_t skgpu_graphite_Context_currentPurgeableBytes(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<uint64_t>(_self->currentPurgeableBytes());
}

extern "C" SK_C_API uint64_t skgpu_graphite_Context_maxBudgetedBytes(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<uint64_t>(_self->maxBudgetedBytes());
}

extern "C" SK_C_API void skgpu_graphite_Context_setMaxBudgetedBytes(void* self, uint64_t bytes) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    _self->setMaxBudgetedBytes(bytes);
}

extern "C" SK_C_API void skgpu_graphite_Context_dumpMemoryStatistics(void* self, void* traceMemoryDump) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    _self->dumpMemoryStatistics((SkTraceMemoryDump *)traceMemoryDump);
}

extern "C" SK_C_API bool skgpu_graphite_Context_isDeviceLost(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<bool>(_self->isDeviceLost());
}

extern "C" SK_C_API int32_t skgpu_graphite_Context_maxTextureSize(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<int32_t>(_self->maxTextureSize());
}

extern "C" SK_C_API bool skgpu_graphite_Context_supportsProtectedContent(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<bool>(_self->supportsProtectedContent());
}

extern "C" SK_C_API int32_t skgpu_graphite_Context_supportedGpuStats(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return static_cast<int32_t>(_self->supportedGpuStats());
}

extern "C" SK_C_API void skgpu_graphite_Context_syncPipelineData(void* self, uint64_t maxSize) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    _self->syncPipelineData(maxSize);
}

extern "C" SK_C_API void skgpu_graphite_Context_startCapture(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    _self->startCapture();
}

extern "C" SK_C_API void* skgpu_graphite_Context_contextID(void* self) {
    auto* _self = reinterpret_cast<skgpu::graphite::Context*>(self);
    return (void*)(new skgpu::graphite::Context::ContextID(_self->contextID()));
}
