#ifndef SKPAINT_H
#define SKPAINT_H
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

typedef void* SkPaint_handle;
SK_C_API void SkPaint_reset(void* self);
SK_C_API bool SkPaint_isAntiAlias(void* self);
SK_C_API void SkPaint_setAntiAlias(void* self, bool aa);
SK_C_API bool SkPaint_isDither(void* self);
SK_C_API void SkPaint_setDither(void* self, bool dither);
SK_C_API int32_t SkPaint_getStyle(void* self);
SK_C_API void SkPaint_setStyle(void* self, int32_t style);
SK_C_API void SkPaint_setStroke(void* self, bool arg0);
SK_C_API uint32_t SkPaint_getColor(void* self);
SK_C_API void* SkPaint_getColor4f(void* self);
SK_C_API void SkPaint_setColor(void* self, uint32_t color);
SK_C_API void SkPaint_setColor_2(void* self, void* color, void* colorSpace);
SK_C_API void SkPaint_setColor4f(void* self, void* color, void* colorSpace);
SK_C_API float SkPaint_getAlphaf(void* self);
SK_C_API uint8_t SkPaint_getAlpha(void* self);
SK_C_API void SkPaint_setAlphaf(void* self, float a);
SK_C_API void SkPaint_setAlpha(void* self, uint32_t a);
SK_C_API void SkPaint_setARGB(void* self, uint32_t a, uint32_t r, uint32_t g, uint32_t b);
SK_C_API float SkPaint_getStrokeWidth(void* self);
SK_C_API void SkPaint_setStrokeWidth(void* self, float width);
SK_C_API float SkPaint_getStrokeMiter(void* self);
SK_C_API void SkPaint_setStrokeMiter(void* self, float miterLimit);
SK_C_API int32_t SkPaint_getStrokeCap(void* self);
SK_C_API void SkPaint_setStrokeCap(void* self, int32_t cap);
SK_C_API int32_t SkPaint_getStrokeJoin(void* self);
SK_C_API void SkPaint_setStrokeJoin(void* self, int32_t join);
SK_C_API void* SkPaint_getShader(void* self);
SK_C_API void* SkPaint_getColorFilter(void* self);
SK_C_API int32_t SkPaint_getBlendMode_or(void* self, int32_t defaultMode);
SK_C_API bool SkPaint_isSrcOver(void* self);
SK_C_API void SkPaint_setBlendMode(void* self, int32_t mode);
SK_C_API void* SkPaint_getBlender(void* self);
SK_C_API void* SkPaint_getPathEffect(void* self);
SK_C_API void* SkPaint_getMaskFilter(void* self);
SK_C_API void* SkPaint_getImageFilter(void* self);
SK_C_API bool SkPaint_nothingToDraw(void* self);
SK_C_API bool SkPaint_canComputeFastBounds(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKPAINT_H