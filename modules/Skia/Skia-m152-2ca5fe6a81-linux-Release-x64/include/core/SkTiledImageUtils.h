#ifndef SKTILEDIMAGEUTILS_H
#define SKTILEDIMAGEUTILS_H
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

SK_C_API void SkTiledImageUtils_DrawImageRect(void* canvas, void* image, void* src, void* dst, void* sampling, void* paint, int32_t constraint);
SK_C_API void SkTiledImageUtils_DrawImageRect_2(void* canvas, void* image, void* dst, void* sampling, void* paint, int32_t constraint);
SK_C_API void SkTiledImageUtils_DrawImage(void* canvas, void* image, float x, float y, void* sampling, void* paint, int32_t constraint);
SK_C_API void SkTiledImageUtils_GetImageKeyValues(void* image, void* keyValues);

#ifdef __cplusplus
}
#endif
#endif // SKTILEDIMAGEUTILS_H