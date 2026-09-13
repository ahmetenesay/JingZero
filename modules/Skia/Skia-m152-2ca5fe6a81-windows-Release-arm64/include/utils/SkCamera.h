#ifndef SKCAMERA_H
#define SKCAMERA_H
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#ifdef _WIN32
  #define SK_C_API __declspec(dllexport)
#else
  #define SK_C_API __attribute__((visibility("default")))
#endif
#ifdef __cplusplus
extern "C" {
#endif

typedef void* SkPatch3D_handle;
SK_C_API void SkPatch3D_reset(void* self);
SK_C_API void SkPatch3D_transform(void* self, void* arg0, void* dst);
SK_C_API float SkPatch3D_dotWith(void* self, float dx, float dy, float dz);
SK_C_API float SkPatch3D_dotWith_2(void* self, void* v);
SK_C_API void SkPatch3D_rotate(void* self, float arg0, float arg1, float arg2);
SK_C_API void SkPatch3D_rotateDegrees(void* self, float arg0, float arg1, float arg2);
typedef void* SkCamera3D_handle;
SK_C_API void SkCamera3D_reset(void* self);
SK_C_API void SkCamera3D_update(void* self);
SK_C_API void SkCamera3D_patchToMatrix(void* self, void* arg0, void* matrix);
typedef void* Sk3DView_handle;
SK_C_API void Sk3DView_save(void* self);
SK_C_API void Sk3DView_restore(void* self);
SK_C_API void Sk3DView_translate(void* self, float x, float y, float z);
SK_C_API void Sk3DView_rotateX(void* self, float deg);
SK_C_API void Sk3DView_rotateY(void* self, float deg);
SK_C_API void Sk3DView_rotateZ(void* self, float deg);
SK_C_API void Sk3DView_getMatrix(void* self, void* arg0);
SK_C_API void Sk3DView_applyToCanvas(void* self, void* arg0);
SK_C_API float Sk3DView_dotWithNormal(void* self, float dx, float dy, float dz);

#ifdef __cplusplus
}
#endif
#endif // SKCAMERA_H