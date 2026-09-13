#ifndef SKPIXMAP_H
#define SKPIXMAP_H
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

typedef void* SkPixmap_handle;
SK_C_API void SkPixmap_reset(void* self);
SK_C_API void SkPixmap_reset_2(void* self, void* info, void* addr, uint64_t rowBytes);
SK_C_API bool SkPixmap_extractSubset(void* self, void* subset, void* area);
SK_C_API void* SkPixmap_info(void* self);
SK_C_API uint64_t SkPixmap_rowBytes(void* self);
SK_C_API void* SkPixmap_addr(void* self);
SK_C_API int32_t SkPixmap_width(void* self);
SK_C_API int32_t SkPixmap_height(void* self);
SK_C_API bool SkPixmap_isEmpty(void* self);
SK_C_API void* SkPixmap_dimensions(void* self);
SK_C_API int32_t SkPixmap_colorType(void* self);
SK_C_API int32_t SkPixmap_alphaType(void* self);
SK_C_API void* SkPixmap_colorSpace(void* self);
SK_C_API bool SkPixmap_isOpaque(void* self);
SK_C_API void* SkPixmap_bounds(void* self);
SK_C_API int32_t SkPixmap_rowBytesAsPixels(void* self);
SK_C_API int32_t SkPixmap_shiftPerPixel(void* self);
SK_C_API uint64_t SkPixmap_computeByteSize(void* self);
SK_C_API bool SkPixmap_computeIsOpaque(void* self);
SK_C_API uint32_t SkPixmap_getColor(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_getColor4f(void* self, int32_t x, int32_t y);
SK_C_API float SkPixmap_getAlphaf(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_addr_2(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_addr8(void* self);
SK_C_API void* SkPixmap_addr16(void* self);
SK_C_API void* SkPixmap_addr32(void* self);
SK_C_API void* SkPixmap_addr64(void* self);
SK_C_API void* SkPixmap_addrF16(void* self);
SK_C_API void* SkPixmap_addr8_2(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_addr16_2(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_addr32_2(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_addr64_2(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_addrF16_2(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_writable_addr(void* self);
SK_C_API void* SkPixmap_writable_addr_2(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_writable_addr8(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_writable_addr16(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_writable_addr32(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_writable_addr64(void* self, int32_t x, int32_t y);
SK_C_API void* SkPixmap_writable_addrF16(void* self, int32_t x, int32_t y);
SK_C_API bool SkPixmap_readPixels(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes);
SK_C_API bool SkPixmap_readPixels_2(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY);
SK_C_API bool SkPixmap_readPixels_3(void* self, void* dst, int32_t srcX, int32_t srcY);
SK_C_API bool SkPixmap_readPixels_4(void* self, void* dst);
SK_C_API bool SkPixmap_scalePixels(void* self, void* dst, void* arg1);
SK_C_API bool SkPixmap_erase(void* self, uint32_t color, void* subset);
SK_C_API bool SkPixmap_erase_2(void* self, uint32_t color);
SK_C_API bool SkPixmap_erase_3(void* self, void* color, void* subset);

#ifdef __cplusplus
}
#endif
#endif // SKPIXMAP_H