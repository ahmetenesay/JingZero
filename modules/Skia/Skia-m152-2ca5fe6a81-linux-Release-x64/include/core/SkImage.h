#ifndef SKIMAGE_H
#define SKIMAGE_H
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

#ifndef __cplusplus
typedef enum SkImages_BitDepth {
    kU8 = 0,
    kF16 = 1
} SkImages_BitDepth;
#endif

SK_C_API void* SkImages_MakeWithFilter(void* src, void* filter, void* subset, void* clipBounds, void* outSubset, void* offset);
typedef void* SkImage_handle;
SK_C_API void* SkImage_imageInfo(void* self);
SK_C_API int32_t SkImage_width(void* self);
SK_C_API int32_t SkImage_height(void* self);
SK_C_API void* SkImage_dimensions(void* self);
SK_C_API void* SkImage_bounds(void* self);
SK_C_API uint32_t SkImage_uniqueID(void* self);
SK_C_API int32_t SkImage_alphaType(void* self);
SK_C_API int32_t SkImage_colorType(void* self);
SK_C_API void* SkImage_colorSpace(void* self);
SK_C_API bool SkImage_isAlphaOnly(void* self);
SK_C_API bool SkImage_isOpaque(void* self);
SK_C_API bool SkImage_peekPixels(void* self, void* pixmap);
SK_C_API bool SkImage_isTextureBacked(void* self);
SK_C_API uint64_t SkImage_textureSize(void* self);
SK_C_API bool SkImage_isValid(void* self, void* arg0);
SK_C_API bool SkImage_readPixels(void* self, void* context, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY, int32_t cachingHint);
SK_C_API bool SkImage_readPixels_2(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY, int32_t cachingHint);
SK_C_API void* SkImage_makeSubset(void* self, void* arg0, void* subset, void* arg2);
SK_C_API bool SkImage_hasMipmaps(void* self);
SK_C_API bool SkImage_isProtected(void* self);
SK_C_API void* SkImage_withDefaultMipmaps(void* self);
SK_C_API void* SkImage_makeNonTextureImage(void* self, void* arg0);
SK_C_API void* SkImage_makeRasterImage(void* self, void* arg0, int32_t cachingHint);
SK_C_API void* SkImage_makeRasterImage_2(void* self, int32_t cachingHint);
SK_C_API bool SkImage_asLegacyBitmap(void* self, void* bitmap, int32_t legacyBitmapMode);
SK_C_API bool SkImage_isLazyGenerated(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKIMAGE_H