#ifndef SKIMAGEGENERATOR_H
#define SKIMAGEGENERATOR_H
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

typedef void* SkImageGenerator_handle;
SK_C_API uint32_t SkImageGenerator_uniqueID(void* self);
SK_C_API void* SkImageGenerator_refEncodedData(void* self);
SK_C_API void* SkImageGenerator_getInfo(void* self);
SK_C_API bool SkImageGenerator_isValid(void* self, void* recorder);
SK_C_API bool SkImageGenerator_isProtected(void* self);
SK_C_API bool SkImageGenerator_getPixels(void* self, void* info, void* pixels, uint64_t rowBytes);
SK_C_API bool SkImageGenerator_getPixels_2(void* self, void* pm);
SK_C_API bool SkImageGenerator_queryYUVAInfo(void* self, void* supportedDataTypes, void* yuvaPixmapInfo);
SK_C_API bool SkImageGenerator_getYUVAPlanes(void* self, void* yuvaPixmaps);
SK_C_API bool SkImageGenerator_isTextureGenerator(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKIMAGEGENERATOR_H