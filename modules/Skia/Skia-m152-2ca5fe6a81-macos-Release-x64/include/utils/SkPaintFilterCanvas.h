#ifndef SKPAINTFILTERCANVAS_H
#define SKPAINTFILTERCANVAS_H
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

typedef void* SkPaintFilterCanvas_handle;
SK_C_API void* SkPaintFilterCanvas_getBaseLayerSize(void* self);
SK_C_API void* SkPaintFilterCanvas_recordingContext(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKPAINTFILTERCANVAS_H