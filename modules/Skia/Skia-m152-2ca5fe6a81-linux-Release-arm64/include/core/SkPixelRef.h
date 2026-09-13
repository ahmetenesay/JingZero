#ifndef SKPIXELREF_H
#define SKPIXELREF_H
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

typedef void* SkPixelRef_handle;
SK_C_API void* SkPixelRef_dimensions(void* self);
SK_C_API int32_t SkPixelRef_width(void* self);
SK_C_API int32_t SkPixelRef_height(void* self);
SK_C_API void* SkPixelRef_pixels(void* self);
SK_C_API uint64_t SkPixelRef_rowBytes(void* self);
SK_C_API uint32_t SkPixelRef_getGenerationID(void* self);
SK_C_API void SkPixelRef_notifyPixelsChanged(void* self);
SK_C_API bool SkPixelRef_isImmutable(void* self);
SK_C_API void SkPixelRef_setImmutable(void* self);
SK_C_API void SkPixelRef_addGenIDChangeListener(void* self, void* listener);
SK_C_API void SkPixelRef_notifyAddedToCache(void* self);
SK_C_API void* SkPixelRef_diagnostic_only_getDiscardable(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKPIXELREF_H