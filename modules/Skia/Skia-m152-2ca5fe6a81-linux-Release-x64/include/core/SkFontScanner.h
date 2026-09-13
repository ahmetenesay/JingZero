#ifndef SKFONTSCANNER_H
#define SKFONTSCANNER_H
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

typedef void* SkFontScanner_handle;
SK_C_API bool SkFontScanner_scanFile(void* self, void* stream, void* numFaces);
SK_C_API bool SkFontScanner_scanFace(void* self, void* stream, int32_t faceIndex, void* numInstances);
SK_C_API bool SkFontScanner_scanInstance(void* self, void* stream, int32_t faceIndex, int32_t instanceIndex, void* name, void* style, void* isFixedPitch, void* axes, void* position);
SK_C_API uint32_t SkFontScanner_getFactoryId(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKFONTSCANNER_H