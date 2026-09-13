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
#include "include/core/SkMesh.h"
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

extern "C" SK_C_API uint64_t SkMeshSpecification_uniformSize(void* self) {
    auto* _self = reinterpret_cast<SkMeshSpecification*>(self);
    return static_cast<uint64_t>(_self->uniformSize());
}

extern "C" SK_C_API uint64_t SkMeshSpecification_stride(void* self) {
    auto* _self = reinterpret_cast<SkMeshSpecification*>(self);
    return static_cast<uint64_t>(_self->stride());
}

extern "C" SK_C_API void* SkMeshSpecification_colorSpace(void* self) {
    auto* _self = reinterpret_cast<SkMeshSpecification*>(self);
    return (void*)(_self->colorSpace());
}

extern "C" SK_C_API void* SkMesh_refSpec(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->refSpec().release());
}

extern "C" SK_C_API void* SkMesh_spec(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->spec());
}

extern "C" SK_C_API int32_t SkMesh_mode(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return static_cast<int32_t>(_self->mode());
}

extern "C" SK_C_API void* SkMesh_refVertexBuffer(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->refVertexBuffer().release());
}

extern "C" SK_C_API void* SkMesh_vertexBuffer(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->vertexBuffer());
}

extern "C" SK_C_API uint64_t SkMesh_vertexOffset(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return static_cast<uint64_t>(_self->vertexOffset());
}

extern "C" SK_C_API uint64_t SkMesh_vertexCount(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return static_cast<uint64_t>(_self->vertexCount());
}

extern "C" SK_C_API void* SkMesh_refIndexBuffer(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->refIndexBuffer().release());
}

extern "C" SK_C_API void* SkMesh_indexBuffer(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->indexBuffer());
}

extern "C" SK_C_API uint64_t SkMesh_indexOffset(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return static_cast<uint64_t>(_self->indexOffset());
}

extern "C" SK_C_API uint64_t SkMesh_indexCount(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return static_cast<uint64_t>(_self->indexCount());
}

extern "C" SK_C_API void* SkMesh_refUniforms(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->refUniforms().release());
}

extern "C" SK_C_API void* SkMesh_uniforms(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(_self->uniforms());
}

extern "C" SK_C_API void* SkMesh_bounds(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return (void*)(new SkRect(_self->bounds()));
}

extern "C" SK_C_API bool SkMesh_isValid(void* self) {
    auto* _self = reinterpret_cast<SkMesh*>(self);
    return static_cast<bool>(_self->isValid());
}

extern "C" SK_C_API void* SkMeshes_MakeIndexBuffer(void* data, uint64_t size) {
    return (void*)(SkMeshes::MakeIndexBuffer((const void *)data, size).release());
}

extern "C" SK_C_API void* SkMeshes_MakeVertexBuffer(void* arg0, uint64_t size) {
    return (void*)(SkMeshes::MakeVertexBuffer((const void *)arg0, size).release());
}
