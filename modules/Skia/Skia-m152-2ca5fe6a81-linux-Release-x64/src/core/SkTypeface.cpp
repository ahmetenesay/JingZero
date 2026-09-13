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
#include "include/core/SkTypeface.h"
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

extern "C" SK_C_API void* SkTypeface_fontStyle(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return (void*)(new SkFontStyle(_self->fontStyle()));
}

extern "C" SK_C_API bool SkTypeface_isBold(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<bool>(_self->isBold());
}

extern "C" SK_C_API bool SkTypeface_isItalic(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<bool>(_self->isItalic());
}

extern "C" SK_C_API bool SkTypeface_isFixedPitch(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<bool>(_self->isFixedPitch());
}

extern "C" SK_C_API bool SkTypeface_isSyntheticBold(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<bool>(_self->isSyntheticBold());
}

extern "C" SK_C_API bool SkTypeface_isSyntheticOblique(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<bool>(_self->isSyntheticOblique());
}

extern "C" SK_C_API uint32_t SkTypeface_uniqueID(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<uint32_t>(_self->uniqueID());
}

extern "C" SK_C_API bool SkTypeface_Equal(void* facea, void* faceb) {
    return static_cast<bool>(SkTypeface::Equal((const SkTypeface *)facea, (const SkTypeface *)faceb));
}

extern "C" SK_C_API void* SkTypeface_MakeEmpty() {
    return (void*)(SkTypeface::MakeEmpty().release());
}

extern "C" SK_C_API void* SkTypeface_makeClone(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return (void*)(_self->makeClone(*reinterpret_cast<const SkFontArguments*>(arg0)).release());
}

extern "C" SK_C_API bool SkTypeface_serialize(void* self, void* arg0, int32_t arg1) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<bool>(_self->serialize((SkWStream *)arg0, static_cast<SkTypeface::SerializeBehavior>(arg1)));
}

extern "C" SK_C_API uint16_t SkTypeface_unicharToGlyph(void* self, int32_t unichar) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<uint16_t>(_self->unicharToGlyph(unichar));
}

extern "C" SK_C_API int32_t SkTypeface_countGlyphs(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<int32_t>(_self->countGlyphs());
}

extern "C" SK_C_API int32_t SkTypeface_countTables(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<int32_t>(_self->countTables());
}

extern "C" SK_C_API uint64_t SkTypeface_getTableSize(void* self, uint32_t arg0) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<uint64_t>(_self->getTableSize(arg0));
}

extern "C" SK_C_API uint64_t SkTypeface_getTableData(void* self, uint32_t tag, uint64_t offset, uint64_t length, void* data) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<uint64_t>(_self->getTableData(tag, offset, length, (void *)data));
}

extern "C" SK_C_API int32_t SkTypeface_getUnitsPerEm(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<int32_t>(_self->getUnitsPerEm());
}

extern "C" SK_C_API void* SkTypeface_createFamilyNameIterator(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return (void*)(_self->createFamilyNameIterator());
}

extern "C" SK_C_API void SkTypeface_getFamilyName(void* self, void* name) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    _self->getFamilyName((SkString *)name);
}

extern "C" SK_C_API bool SkTypeface_getPostScriptName(void* self, void* name) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<bool>(_self->getPostScriptName((SkString *)name));
}

extern "C" SK_C_API int32_t SkTypeface_getResourceName(void* self, void* resourceName) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return static_cast<int32_t>(_self->getResourceName((SkString *)resourceName));
}

extern "C" SK_C_API void* SkTypeface_getBounds(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return (void*)(new SkRect(_self->getBounds()));
}

extern "C" SK_C_API void SkTypeface_filterRec(void* self, void* rec) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    _self->filterRec((SkScalerContextRec *)rec);
}

extern "C" SK_C_API void SkTypeface_getFontDescriptor(void* self, void* desc, void* isLocal) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    _self->getFontDescriptor((SkFontDescriptor *)desc, (bool *)isLocal);
}

extern "C" SK_C_API void* SkTypeface_internal_private_getCTFontRef(void* self) {
    auto* _self = reinterpret_cast<SkTypeface*>(self);
    return (void*)(_self->internal_private_getCTFontRef());
}
