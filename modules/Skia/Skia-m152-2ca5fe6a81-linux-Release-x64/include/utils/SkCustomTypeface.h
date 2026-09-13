#ifndef SKCUSTOMTYPEFACE_H
#define SKCUSTOMTYPEFACE_H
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

typedef void* SkCustomTypefaceBuilder_handle;
SK_C_API void SkCustomTypefaceBuilder_setGlyph(void* self, uint16_t arg0, float advance, void* arg2);
SK_C_API void SkCustomTypefaceBuilder_setGlyph_2(void* self, uint16_t arg0, float advance, void* arg2, void* bounds);
SK_C_API void SkCustomTypefaceBuilder_setMetrics(void* self, void* fm, float scale);
SK_C_API void SkCustomTypefaceBuilder_setFontStyle(void* self, void* arg0);
SK_C_API void* SkCustomTypefaceBuilder_detach(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKCUSTOMTYPEFACE_H