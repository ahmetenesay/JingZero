#ifndef SKFONTARGUMENTS_H
#define SKFONTARGUMENTS_H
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

typedef void* SkFontArguments_handle;
SK_C_API void* SkFontArguments_setCollectionIndex(void* self, int32_t collectionIndex);
SK_C_API void* SkFontArguments_setVariationDesignPosition(void* self, void* position);
SK_C_API int32_t SkFontArguments_getCollectionIndex(void* self);
SK_C_API void* SkFontArguments_getVariationDesignPosition(void* self);
SK_C_API void* SkFontArguments_setPalette(void* self, void* palette);
SK_C_API void* SkFontArguments_getPalette(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKFONTARGUMENTS_H