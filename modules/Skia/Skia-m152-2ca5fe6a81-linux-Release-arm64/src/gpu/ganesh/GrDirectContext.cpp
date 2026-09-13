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
#include "include/gpu/ganesh/GrDirectContext.h"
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

extern "C" SK_C_API void* GrDirectContext_MakeMock(void* arg0, void* arg1) {
    return (void*)(GrDirectContext::MakeMock((const GrMockOptions *)arg0, *reinterpret_cast<const GrContextOptions*>(arg1)).release());
}

extern "C" SK_C_API void* GrDirectContext_MakeMock_2(void* arg0) {
    return (void*)(GrDirectContext::MakeMock((const GrMockOptions *)arg0).release());
}

extern "C" SK_C_API void GrDirectContext_resetContext(void* self, uint32_t state) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->resetContext(state);
}

extern "C" SK_C_API void GrDirectContext_resetGLTextureBindings(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->resetGLTextureBindings();
}

extern "C" SK_C_API void GrDirectContext_abandonContext(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->abandonContext();
}

extern "C" SK_C_API bool GrDirectContext_abandoned(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->abandoned());
}

extern "C" SK_C_API bool GrDirectContext_isDeviceLost(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->isDeviceLost());
}

extern "C" SK_C_API bool GrDirectContext_oomed(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->oomed());
}

extern "C" SK_C_API void GrDirectContext_releaseResourcesAndAbandonContext(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->releaseResourcesAndAbandonContext();
}

extern "C" SK_C_API void GrDirectContext_getResourceCacheLimits(void* self, void* maxResources, void* maxResourceBytes) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->getResourceCacheLimits((int *)maxResources, (size_t *)maxResourceBytes);
}

extern "C" SK_C_API uint64_t GrDirectContext_getResourceCacheLimit(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<uint64_t>(_self->getResourceCacheLimit());
}

extern "C" SK_C_API void GrDirectContext_getResourceCacheUsage(void* self, void* resourceCount, void* resourceBytes) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->getResourceCacheUsage((int *)resourceCount, (size_t *)resourceBytes);
}

extern "C" SK_C_API uint64_t GrDirectContext_getResourceCachePurgeableBytes(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<uint64_t>(_self->getResourceCachePurgeableBytes());
}

extern "C" SK_C_API void GrDirectContext_setResourceCacheLimits(void* self, int32_t maxResources, uint64_t maxResourceBytes) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->setResourceCacheLimits(maxResources, maxResourceBytes);
}

extern "C" SK_C_API void GrDirectContext_setResourceCacheLimit(void* self, uint64_t maxResourceBytes) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->setResourceCacheLimit(maxResourceBytes);
}

extern "C" SK_C_API void GrDirectContext_freeGpuResources(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->freeGpuResources();
}

extern "C" SK_C_API void GrDirectContext_purgeUnlockedResources(void* self, uint64_t bytesToPurge, bool preferScratchResources) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->purgeUnlockedResources(bytesToPurge, preferScratchResources);
}

extern "C" SK_C_API void GrDirectContext_purgeUnlockedResources_2(void* self, int32_t opts) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->purgeUnlockedResources(static_cast<GrPurgeResourceOptions>(opts));
}

extern "C" SK_C_API int32_t GrDirectContext_supportedGpuStats(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<int32_t>(_self->supportedGpuStats());
}

extern "C" SK_C_API bool GrDirectContext_wait(void* self, int32_t numSemaphores, void* waitSemaphores, bool deleteSemaphoresAfterWait) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->wait(numSemaphores, (const GrBackendSemaphore *)waitSemaphores, deleteSemaphoresAfterWait));
}

extern "C" SK_C_API void GrDirectContext_flushAndSubmit(void* self, int32_t sync) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->flushAndSubmit(static_cast<GrSyncCpu>(sync));
}

extern "C" SK_C_API int32_t GrDirectContext_flush(void* self, void* info) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<int32_t>(_self->flush(*reinterpret_cast<const GrFlushInfo*>(info)));
}

extern "C" SK_C_API void GrDirectContext_flush_2(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->flush();
}

extern "C" SK_C_API int32_t GrDirectContext_flush_3(void* self, void* surface, int32_t access, void* info) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<int32_t>(_self->flush((SkSurface *)surface, static_cast<SkSurfaces::BackendSurfaceAccess>(access), *reinterpret_cast<const GrFlushInfo*>(info)));
}

extern "C" SK_C_API int32_t GrDirectContext_flush_4(void* self, void* surface, void* info, void* newState) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<int32_t>(_self->flush((SkSurface *)surface, *reinterpret_cast<const GrFlushInfo*>(info), (const skgpu::MutableTextureState *)newState));
}

extern "C" SK_C_API void GrDirectContext_flushAndSubmit_2(void* self, void* surface, int32_t sync) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->flushAndSubmit((SkSurface *)surface, static_cast<GrSyncCpu>(sync));
}

extern "C" SK_C_API void GrDirectContext_flush_5(void* self, void* surface) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->flush((SkSurface *)surface);
}

extern "C" SK_C_API bool GrDirectContext_submit(void* self, void* arg0) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->submit(*reinterpret_cast<const GrSubmitInfo*>(arg0)));
}

extern "C" SK_C_API bool GrDirectContext_submit_2(void* self, int32_t sync) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->submit(static_cast<GrSyncCpu>(sync)));
}

extern "C" SK_C_API void GrDirectContext_checkAsyncWorkCompletion(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->checkAsyncWorkCompletion();
}

extern "C" SK_C_API void GrDirectContext_dumpMemoryStatistics(void* self, void* traceMemoryDump) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->dumpMemoryStatistics((SkTraceMemoryDump *)traceMemoryDump);
}

extern "C" SK_C_API bool GrDirectContext_supportsDistanceFieldText(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->supportsDistanceFieldText());
}

extern "C" SK_C_API bool GrDirectContext_canDetectNewVkPipelineCacheData(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->canDetectNewVkPipelineCacheData());
}

extern "C" SK_C_API bool GrDirectContext_hasNewVkPipelineCacheData(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->hasNewVkPipelineCacheData());
}

extern "C" SK_C_API void GrDirectContext_storeVkPipelineCacheData(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->storeVkPipelineCacheData();
}

extern "C" SK_C_API void GrDirectContext_storeVkPipelineCacheData_2(void* self, uint64_t maxSize) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    _self->storeVkPipelineCacheData(maxSize);
}

extern "C" SK_C_API bool GrDirectContext_precompileShader(void* self, void* key, void* data) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return static_cast<bool>(_self->precompileShader(*reinterpret_cast<const SkData*>(key), *reinterpret_cast<const SkData*>(data)));
}

extern "C" SK_C_API void* GrDirectContext_directContextID(void* self) {
    auto* _self = reinterpret_cast<GrDirectContext*>(self);
    return (void*)(new GrDirectContext::DirectContextID(_self->directContextID()));
}
