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
#include "include/utils/SkCamera.h"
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

extern "C" SK_C_API void SkPatch3D_reset(void* self) {
    auto* _self = reinterpret_cast<SkPatch3D*>(self);
    _self->reset();
}

extern "C" SK_C_API void SkPatch3D_transform(void* self, void* arg0, void* dst) {
    auto* _self = reinterpret_cast<SkPatch3D*>(self);
    _self->transform(*reinterpret_cast<const SkM44*>(arg0), (SkPatch3D *)dst);
}

extern "C" SK_C_API float SkPatch3D_dotWith(void* self, float dx, float dy, float dz) {
    auto* _self = reinterpret_cast<SkPatch3D*>(self);
    return static_cast<float>(_self->dotWith(dx, dy, dz));
}

extern "C" SK_C_API float SkPatch3D_dotWith_2(void* self, void* v) {
    auto* _self = reinterpret_cast<SkPatch3D*>(self);
    return static_cast<float>(_self->dotWith(*reinterpret_cast<const SkV3*>(v)));
}

extern "C" SK_C_API void SkPatch3D_rotate(void* self, float arg0, float arg1, float arg2) {
    auto* _self = reinterpret_cast<SkPatch3D*>(self);
    _self->rotate(arg0, arg1, arg2);
}

extern "C" SK_C_API void SkPatch3D_rotateDegrees(void* self, float arg0, float arg1, float arg2) {
    auto* _self = reinterpret_cast<SkPatch3D*>(self);
    _self->rotateDegrees(arg0, arg1, arg2);
}

extern "C" SK_C_API void SkCamera3D_reset(void* self) {
    auto* _self = reinterpret_cast<SkCamera3D*>(self);
    _self->reset();
}

extern "C" SK_C_API void SkCamera3D_update(void* self) {
    auto* _self = reinterpret_cast<SkCamera3D*>(self);
    _self->update();
}

extern "C" SK_C_API void SkCamera3D_patchToMatrix(void* self, void* arg0, void* matrix) {
    auto* _self = reinterpret_cast<SkCamera3D*>(self);
    _self->patchToMatrix(*reinterpret_cast<const SkPatch3D*>(arg0), (SkMatrix *)matrix);
}

extern "C" SK_C_API void Sk3DView_save(void* self) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->save();
}

extern "C" SK_C_API void Sk3DView_restore(void* self) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->restore();
}

extern "C" SK_C_API void Sk3DView_translate(void* self, float x, float y, float z) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->translate(x, y, z);
}

extern "C" SK_C_API void Sk3DView_rotateX(void* self, float deg) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->rotateX(deg);
}

extern "C" SK_C_API void Sk3DView_rotateY(void* self, float deg) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->rotateY(deg);
}

extern "C" SK_C_API void Sk3DView_rotateZ(void* self, float deg) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->rotateZ(deg);
}

extern "C" SK_C_API void Sk3DView_getMatrix(void* self, void* arg0) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->getMatrix((SkMatrix *)arg0);
}

extern "C" SK_C_API void Sk3DView_applyToCanvas(void* self, void* arg0) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    _self->applyToCanvas((SkCanvas *)arg0);
}

extern "C" SK_C_API float Sk3DView_dotWithNormal(void* self, float dx, float dy, float dz) {
    auto* _self = reinterpret_cast<Sk3DView*>(self);
    return static_cast<float>(_self->dotWithNormal(dx, dy, dz));
}
