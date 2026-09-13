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
#include "include/core/SkString.h"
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

extern "C" SK_C_API bool sk_SkStrStartsWith(void* string, void* prefixStr) {
    return static_cast<bool>(SkStrStartsWith(reinterpret_cast<char*>(string), reinterpret_cast<char*>(prefixStr)));
}

extern "C" SK_C_API bool sk_SkStrStartsWith_2(void* string, char prefixChar) {
    return static_cast<bool>(SkStrStartsWith(reinterpret_cast<char*>(string), prefixChar));
}

extern "C" SK_C_API bool sk_SkStrEndsWith(void* string, void* suffixStr) {
    return static_cast<bool>(SkStrEndsWith(reinterpret_cast<char*>(string), reinterpret_cast<char*>(suffixStr)));
}

extern "C" SK_C_API bool sk_SkStrEndsWith_2(void* string, char suffixChar) {
    return static_cast<bool>(SkStrEndsWith(reinterpret_cast<char*>(string), suffixChar));
}

extern "C" SK_C_API int32_t sk_SkStrStartsWithOneOf(void* string, void* prefixes) {
    return static_cast<int32_t>(SkStrStartsWithOneOf(reinterpret_cast<char*>(string), reinterpret_cast<char*>(prefixes)));
}

extern "C" SK_C_API int32_t sk_SkStrFind(void* string, void* substring) {
    return static_cast<int32_t>(SkStrFind(reinterpret_cast<char*>(string), reinterpret_cast<char*>(substring)));
}

extern "C" SK_C_API int32_t sk_SkStrFindLastOf(void* string, char subchar) {
    return static_cast<int32_t>(SkStrFindLastOf(reinterpret_cast<char*>(string), subchar));
}

extern "C" SK_C_API bool sk_SkStrContains(void* string, void* substring) {
    return static_cast<bool>(SkStrContains(reinterpret_cast<char*>(string), reinterpret_cast<char*>(substring)));
}

extern "C" SK_C_API bool sk_SkStrContains_2(void* string, char subchar) {
    return static_cast<bool>(SkStrContains(reinterpret_cast<char*>(string), subchar));
}

extern "C" SK_C_API void* sk_SkStrAppendU32(void* buffer, uint32_t arg1) {
    return (void*)(SkStrAppendU32(reinterpret_cast<char*>(buffer), arg1));
}

extern "C" SK_C_API void* sk_SkStrAppendU64(void* buffer, uint64_t arg1, int32_t minDigits) {
    return (void*)(SkStrAppendU64(reinterpret_cast<char*>(buffer), arg1, minDigits));
}

extern "C" SK_C_API void* sk_SkStrAppendS32(void* buffer, int32_t arg1) {
    return (void*)(SkStrAppendS32(reinterpret_cast<char*>(buffer), arg1));
}

extern "C" SK_C_API void* sk_SkStrAppendS64(void* buffer, int64_t arg1, int32_t minDigits) {
    return (void*)(SkStrAppendS64(reinterpret_cast<char*>(buffer), arg1, minDigits));
}

extern "C" SK_C_API void* sk_SkStrAppendScalar(void* buffer, float arg1) {
    return (void*)(SkStrAppendScalar(reinterpret_cast<char*>(buffer), arg1));
}

extern "C" SK_C_API bool SkString_isEmpty(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->isEmpty());
}

extern "C" SK_C_API uint64_t SkString_size(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<uint64_t>(_self->size());
}

extern "C" SK_C_API void* SkString_data(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return (void*)(_self->data());
}

extern "C" SK_C_API void* SkString_c_str(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return (void*)(_self->c_str());
}

extern "C" SK_C_API void* SkString_begin(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return (void*)(_self->begin());
}

extern "C" SK_C_API void* SkString_end(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return (void*)(_self->end());
}

extern "C" SK_C_API bool SkString_equals(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->equals(*reinterpret_cast<const SkString*>(arg0)));
}

extern "C" SK_C_API bool SkString_equals_2(void* self, void* text) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->equals(reinterpret_cast<char*>(text)));
}

extern "C" SK_C_API bool SkString_equals_3(void* self, void* text, uint64_t len) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->equals(reinterpret_cast<char*>(text), len));
}

extern "C" SK_C_API bool SkString_startsWith(void* self, void* prefixStr) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->startsWith(reinterpret_cast<char*>(prefixStr)));
}

extern "C" SK_C_API bool SkString_startsWith_2(void* self, char prefixChar) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->startsWith(prefixChar));
}

extern "C" SK_C_API bool SkString_endsWith(void* self, void* suffixStr) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->endsWith(reinterpret_cast<char*>(suffixStr)));
}

extern "C" SK_C_API bool SkString_endsWith_2(void* self, char suffixChar) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->endsWith(suffixChar));
}

extern "C" SK_C_API bool SkString_contains(void* self, void* substring) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->contains(reinterpret_cast<char*>(substring)));
}

extern "C" SK_C_API bool SkString_contains_2(void* self, char subchar) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<bool>(_self->contains(subchar));
}

extern "C" SK_C_API int32_t SkString_find(void* self, void* substring) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<int32_t>(_self->find(reinterpret_cast<char*>(substring)));
}

extern "C" SK_C_API int32_t SkString_findLastOf(void* self, char subchar) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return static_cast<int32_t>(_self->findLastOf(subchar));
}

extern "C" SK_C_API void* SkString_data_2(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return (void*)(_self->data());
}

extern "C" SK_C_API void* SkString_begin_2(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return (void*)(_self->begin());
}

extern "C" SK_C_API void* SkString_end_2(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    return (void*)(_self->end());
}

extern "C" SK_C_API void SkString_reset(void* self) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->reset();
}

extern "C" SK_C_API void SkString_resize(void* self, uint64_t len) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->resize(len);
}

extern "C" SK_C_API void SkString_set(void* self, void* src) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->set(*reinterpret_cast<const SkString*>(src));
}

extern "C" SK_C_API void SkString_set_2(void* self, void* text) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->set(reinterpret_cast<char*>(text));
}

extern "C" SK_C_API void SkString_set_3(void* self, void* text, uint64_t len) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->set(reinterpret_cast<char*>(text), len);
}

extern "C" SK_C_API void SkString_insert(void* self, uint64_t offset, void* text) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insert(offset, reinterpret_cast<char*>(text));
}

extern "C" SK_C_API void SkString_insert_2(void* self, uint64_t offset, void* text, uint64_t len) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insert(offset, reinterpret_cast<char*>(text), len);
}

extern "C" SK_C_API void SkString_insert_3(void* self, uint64_t offset, void* str) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insert(offset, *reinterpret_cast<const SkString*>(str));
}

extern "C" SK_C_API void SkString_insertUnichar(void* self, uint64_t offset, int32_t arg1) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insertUnichar(offset, arg1);
}

extern "C" SK_C_API void SkString_insertS32(void* self, uint64_t offset, int32_t value) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insertS32(offset, value);
}

extern "C" SK_C_API void SkString_insertS64(void* self, uint64_t offset, int64_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insertS64(offset, value, minDigits);
}

extern "C" SK_C_API void SkString_insertU32(void* self, uint64_t offset, uint32_t value) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insertU32(offset, value);
}

extern "C" SK_C_API void SkString_insertU64(void* self, uint64_t offset, uint64_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insertU64(offset, value, minDigits);
}

extern "C" SK_C_API void SkString_insertHex(void* self, uint64_t offset, uint32_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insertHex(offset, value, minDigits);
}

extern "C" SK_C_API void SkString_insertScalar(void* self, uint64_t offset, float arg1) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->insertScalar(offset, arg1);
}

extern "C" SK_C_API void SkString_append(void* self, void* text) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->append(reinterpret_cast<char*>(text));
}

extern "C" SK_C_API void SkString_append_2(void* self, void* text, uint64_t len) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->append(reinterpret_cast<char*>(text), len);
}

extern "C" SK_C_API void SkString_append_3(void* self, void* str) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->append(*reinterpret_cast<const SkString*>(str));
}

extern "C" SK_C_API void SkString_appendUnichar(void* self, int32_t uni) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->appendUnichar(uni);
}

extern "C" SK_C_API void SkString_appendS32(void* self, int32_t value) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->appendS32(value);
}

extern "C" SK_C_API void SkString_appendS64(void* self, int64_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->appendS64(value, minDigits);
}

extern "C" SK_C_API void SkString_appendU32(void* self, uint32_t value) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->appendU32(value);
}

extern "C" SK_C_API void SkString_appendU64(void* self, uint64_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->appendU64(value, minDigits);
}

extern "C" SK_C_API void SkString_appendHex(void* self, uint32_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->appendHex(value, minDigits);
}

extern "C" SK_C_API void SkString_appendScalar(void* self, float value) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->appendScalar(value);
}

extern "C" SK_C_API void SkString_prepend(void* self, void* text) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prepend(reinterpret_cast<char*>(text));
}

extern "C" SK_C_API void SkString_prepend_2(void* self, void* text, uint64_t len) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prepend(reinterpret_cast<char*>(text), len);
}

extern "C" SK_C_API void SkString_prepend_3(void* self, void* str) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prepend(*reinterpret_cast<const SkString*>(str));
}

extern "C" SK_C_API void SkString_prependUnichar(void* self, int32_t uni) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prependUnichar(uni);
}

extern "C" SK_C_API void SkString_prependS32(void* self, int32_t value) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prependS32(value);
}

extern "C" SK_C_API void SkString_prependS64(void* self, int32_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prependS64(value, minDigits);
}

extern "C" SK_C_API void SkString_prependHex(void* self, uint32_t value, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prependHex(value, minDigits);
}

extern "C" SK_C_API void SkString_prependScalar(void* self, float value) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->prependScalar(value);
}

extern "C" SK_C_API void SkString_remove(void* self, uint64_t offset, uint64_t length) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->remove(offset, length);
}

extern "C" SK_C_API void SkString_swap(void* self, void* other) {
    auto* _self = reinterpret_cast<SkString*>(self);
    _self->swap(*reinterpret_cast<SkString*>(other));
}

extern "C" SK_C_API void* sk_SkStringPrintf() {
    return (void*)(new SkString(SkStringPrintf()));
}

extern "C" SK_C_API void sk_swap(void* a, void* b) {
    swap(*reinterpret_cast<SkString*>(a), *reinterpret_cast<SkString*>(b));
}
