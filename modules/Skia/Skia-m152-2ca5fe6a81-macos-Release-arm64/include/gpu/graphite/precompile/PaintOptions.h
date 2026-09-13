#ifndef PAINTOPTIONS_H
#define PAINTOPTIONS_H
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

typedef void* skgpu_graphite_PaintOptions_handle;
SK_C_API void skgpu_graphite_PaintOptions_addBlendMode(void* self, int32_t bm);
SK_C_API void skgpu_graphite_PaintOptions_setDither(void* self, bool dither);
SK_C_API bool skgpu_graphite_PaintOptions_isDither(void* self);
SK_C_API void skgpu_graphite_PaintOptions_setPaintColorIsOpaque(void* self, bool paintColorIsOpaque);
SK_C_API bool skgpu_graphite_PaintOptions_isPaintColorOpaque(void* self);

#ifdef __cplusplus
}
#endif
#endif // PAINTOPTIONS_H