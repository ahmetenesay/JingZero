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
#include "include/core/SkColorSpace.h"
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

extern "C" SK_C_API bool SkColorSpacePrimaries_toXYZD50(void* self, void* toXYZD50) {
    auto* _self = reinterpret_cast<SkColorSpacePrimaries*>(self);
    return static_cast<bool>(_self->toXYZD50((skcms_Matrix3x3 *)toXYZD50));
}

extern "C" SK_C_API void* SkColorSpace_MakeSRGB() {
    return (void*)(SkColorSpace::MakeSRGB().release());
}

extern "C" SK_C_API void* SkColorSpace_MakeSRGBLinear() {
    return (void*)(SkColorSpace::MakeSRGBLinear().release());
}

extern "C" SK_C_API void* SkColorSpace_MakeRGB(void* transferFn, void* toXYZ) {
    return (void*)(SkColorSpace::MakeRGB(*reinterpret_cast<const skcms_TransferFunction*>(transferFn), *reinterpret_cast<const skcms_Matrix3x3*>(toXYZ)).release());
}

extern "C" SK_C_API void* SkColorSpace_MakeCICP(int32_t color_primaries, int32_t transfer_characteristics) {
    return (void*)(SkColorSpace::MakeCICP(static_cast<SkNamedPrimaries::CicpId>(color_primaries), static_cast<SkNamedTransferFn::CicpId>(transfer_characteristics)).release());
}

extern "C" SK_C_API void* SkColorSpace_Make(void* arg0) {
    return (void*)(SkColorSpace::Make(*reinterpret_cast<const skcms_ICCProfile*>(arg0)).release());
}

extern "C" SK_C_API void SkColorSpace_toProfile(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    _self->toProfile((skcms_ICCProfile *)arg0);
}

extern "C" SK_C_API bool SkColorSpace_gammaCloseToSRGB(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<bool>(_self->gammaCloseToSRGB());
}

extern "C" SK_C_API bool SkColorSpace_gammaIsLinear(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<bool>(_self->gammaIsLinear());
}

extern "C" SK_C_API bool SkColorSpace_isNumericalTransferFn(void* self, void* fn) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<bool>(_self->isNumericalTransferFn((skcms_TransferFunction *)fn));
}

extern "C" SK_C_API bool SkColorSpace_toXYZD50(void* self, void* toXYZD50) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<bool>(_self->toXYZD50((skcms_Matrix3x3 *)toXYZD50));
}

extern "C" SK_C_API uint32_t SkColorSpace_toXYZD50Hash(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<uint32_t>(_self->toXYZD50Hash());
}

extern "C" SK_C_API void* SkColorSpace_makeLinearGamma(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return (void*)(_self->makeLinearGamma().release());
}

extern "C" SK_C_API void* SkColorSpace_makeSRGBGamma(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return (void*)(_self->makeSRGBGamma().release());
}

extern "C" SK_C_API void* SkColorSpace_makeColorSpin(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return (void*)(_self->makeColorSpin().release());
}

extern "C" SK_C_API bool SkColorSpace_isSRGB(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<bool>(_self->isSRGB());
}

extern "C" SK_C_API uint64_t SkColorSpace_writeToMemory(void* self, void* memory) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<uint64_t>(_self->writeToMemory((void *)memory));
}

extern "C" SK_C_API void* SkColorSpace_Deserialize(void* data, uint64_t length) {
    return (void*)(SkColorSpace::Deserialize((const void *)data, length).release());
}

extern "C" SK_C_API bool SkColorSpace_Equals(void* arg0, void* arg1) {
    return static_cast<bool>(SkColorSpace::Equals((const SkColorSpace *)arg0, (const SkColorSpace *)arg1));
}

extern "C" SK_C_API void SkColorSpace_transferFn(void* self, void* gabcdef) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    _self->transferFn(reinterpret_cast<float*>(gabcdef));
}

extern "C" SK_C_API void SkColorSpace_transferFn_2(void* self, void* fn) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    _self->transferFn((skcms_TransferFunction *)fn);
}

extern "C" SK_C_API void SkColorSpace_invTransferFn(void* self, void* fn) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    _self->invTransferFn((skcms_TransferFunction *)fn);
}

extern "C" SK_C_API void SkColorSpace_gamutTransformTo(void* self, void* dst, void* src_to_dst) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    _self->gamutTransformTo((const SkColorSpace *)dst, (skcms_Matrix3x3 *)src_to_dst);
}

extern "C" SK_C_API uint32_t SkColorSpace_transferFnHash(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<uint32_t>(_self->transferFnHash());
}

extern "C" SK_C_API uint64_t SkColorSpace_hash(void* self) {
    auto* _self = reinterpret_cast<SkColorSpace*>(self);
    return static_cast<uint64_t>(_self->hash());
}
