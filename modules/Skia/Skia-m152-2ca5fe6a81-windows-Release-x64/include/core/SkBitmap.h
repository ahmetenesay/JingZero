#ifndef SKBITMAP_H
#define SKBITMAP_H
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

typedef void* SkBitmap_handle;
SK_C_API void SkBitmap_swap(void* self, void* other);
SK_C_API void* SkBitmap_pixmap(void* self);
SK_C_API void* SkBitmap_info(void* self);
SK_C_API int32_t SkBitmap_width(void* self);
SK_C_API int32_t SkBitmap_height(void* self);
SK_C_API int32_t SkBitmap_colorType(void* self);
SK_C_API int32_t SkBitmap_alphaType(void* self);
SK_C_API void* SkBitmap_colorSpace(void* self);
SK_C_API int32_t SkBitmap_bytesPerPixel(void* self);
SK_C_API int32_t SkBitmap_rowBytesAsPixels(void* self);
SK_C_API int32_t SkBitmap_shiftPerPixel(void* self);
SK_C_API bool SkBitmap_empty(void* self);
SK_C_API bool SkBitmap_isNull(void* self);
SK_C_API bool SkBitmap_drawsNothing(void* self);
SK_C_API uint64_t SkBitmap_rowBytes(void* self);
SK_C_API bool SkBitmap_setAlphaType(void* self, int32_t alphaType);
SK_C_API void* SkBitmap_getPixels(void* self);
SK_C_API uint64_t SkBitmap_computeByteSize(void* self);
SK_C_API bool SkBitmap_isImmutable(void* self);
SK_C_API void SkBitmap_setImmutable(void* self);
SK_C_API bool SkBitmap_isOpaque(void* self);
SK_C_API void SkBitmap_reset(void* self);
SK_C_API bool SkBitmap_ComputeIsOpaque(void* bm);
SK_C_API void SkBitmap_getBounds(void* self, void* bounds);
SK_C_API void SkBitmap_getBounds_2(void* self, void* bounds);
SK_C_API void* SkBitmap_bounds(void* self);
SK_C_API void* SkBitmap_dimensions(void* self);
SK_C_API void* SkBitmap_getSubset(void* self);
SK_C_API bool SkBitmap_setInfo(void* self, void* imageInfo, uint64_t rowBytes);
SK_C_API bool SkBitmap_tryAllocPixelsFlags(void* self, void* info, uint32_t flags);
SK_C_API void SkBitmap_allocPixelsFlags(void* self, void* info, uint32_t flags);
SK_C_API bool SkBitmap_tryAllocPixels(void* self, void* info, uint64_t rowBytes);
SK_C_API void SkBitmap_allocPixels(void* self, void* info, uint64_t rowBytes);
SK_C_API bool SkBitmap_tryAllocPixels_2(void* self, void* info);
SK_C_API void SkBitmap_allocPixels_2(void* self, void* info);
SK_C_API bool SkBitmap_tryAllocN32Pixels(void* self, int32_t width, int32_t height, bool isOpaque);
SK_C_API void SkBitmap_allocN32Pixels(void* self, int32_t width, int32_t height, bool isOpaque);
SK_C_API bool SkBitmap_installPixels(void* self, void* info, void* pixels, uint64_t rowBytes);
SK_C_API bool SkBitmap_installPixels_2(void* self, void* pixmap);
SK_C_API void SkBitmap_setPixels(void* self, void* pixels);
SK_C_API bool SkBitmap_tryAllocPixels_3(void* self);
SK_C_API void SkBitmap_allocPixels_3(void* self);
SK_C_API bool SkBitmap_tryAllocPixels_4(void* self, void* allocator);
SK_C_API void SkBitmap_allocPixels_4(void* self, void* allocator);
SK_C_API void* SkBitmap_pixelRef(void* self);
SK_C_API void* SkBitmap_pixelRefOrigin(void* self);
SK_C_API bool SkBitmap_readyToDraw(void* self);
SK_C_API uint32_t SkBitmap_getGenerationID(void* self);
SK_C_API void SkBitmap_notifyPixelsChanged(void* self);
SK_C_API void SkBitmap_eraseColor(void* self, void* arg0);
SK_C_API void SkBitmap_eraseColor_2(void* self, uint32_t c);
SK_C_API void SkBitmap_eraseARGB(void* self, uint32_t a, uint32_t r, uint32_t g, uint32_t b);
SK_C_API void SkBitmap_erase(void* self, void* c, void* area);
SK_C_API void SkBitmap_erase_2(void* self, uint32_t c, void* area);
SK_C_API void SkBitmap_eraseArea(void* self, void* area, uint32_t c);
SK_C_API uint32_t SkBitmap_getColor(void* self, int32_t x, int32_t y);
SK_C_API void* SkBitmap_getColor4f(void* self, int32_t x, int32_t y);
SK_C_API float SkBitmap_getAlphaf(void* self, int32_t x, int32_t y);
SK_C_API void* SkBitmap_getAddr(void* self, int32_t x, int32_t y);
SK_C_API void* SkBitmap_getAddr32(void* self, int32_t x, int32_t y);
SK_C_API void* SkBitmap_getAddr16(void* self, int32_t x, int32_t y);
SK_C_API void* SkBitmap_getAddr8(void* self, int32_t x, int32_t y);
SK_C_API bool SkBitmap_extractSubset(void* self, void* dst, void* subset);
SK_C_API bool SkBitmap_readPixels(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY);
SK_C_API bool SkBitmap_readPixels_2(void* self, void* dst, int32_t srcX, int32_t srcY);
SK_C_API bool SkBitmap_readPixels_3(void* self, void* dst);
SK_C_API bool SkBitmap_writePixels(void* self, void* src, int32_t dstX, int32_t dstY);
SK_C_API bool SkBitmap_writePixels_2(void* self, void* src);
SK_C_API bool SkBitmap_extractAlpha(void* self, void* dst);
SK_C_API bool SkBitmap_extractAlpha_2(void* self, void* dst, void* paint, void* offset);
SK_C_API bool SkBitmap_extractAlpha_3(void* self, void* dst, void* paint, void* allocator, void* offset);
SK_C_API bool SkBitmap_peekPixels(void* self, void* pixmap);

#ifdef __cplusplus
}
#endif
#endif // SKBITMAP_H