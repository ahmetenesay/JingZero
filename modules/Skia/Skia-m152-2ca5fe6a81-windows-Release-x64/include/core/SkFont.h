#ifndef SKFONT_H
#define SKFONT_H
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

typedef void* SkFont_handle;
SK_C_API bool SkFont_isForceAutoHinting(void* self);
SK_C_API bool SkFont_isEmbeddedBitmaps(void* self);
SK_C_API bool SkFont_isSubpixel(void* self);
SK_C_API bool SkFont_isLinearMetrics(void* self);
SK_C_API bool SkFont_isEmbolden(void* self);
SK_C_API bool SkFont_isBaselineSnap(void* self);
SK_C_API void SkFont_setForceAutoHinting(void* self, bool forceAutoHinting);
SK_C_API void SkFont_setEmbeddedBitmaps(void* self, bool embeddedBitmaps);
SK_C_API void SkFont_setSubpixel(void* self, bool subpixel);
SK_C_API void SkFont_setLinearMetrics(void* self, bool linearMetrics);
SK_C_API void SkFont_setEmbolden(void* self, bool embolden);
SK_C_API void SkFont_setBaselineSnap(void* self, bool baselineSnap);
SK_C_API int32_t SkFont_getEdging(void* self);
SK_C_API void SkFont_setEdging(void* self, int32_t edging);
SK_C_API void SkFont_setHinting(void* self, int32_t hintingLevel);
SK_C_API int32_t SkFont_getHinting(void* self);
SK_C_API void* SkFont_makeWithSize(void* self, float size);
SK_C_API void* SkFont_getTypeface(void* self);
SK_C_API float SkFont_getSize(void* self);
SK_C_API float SkFont_getScaleX(void* self);
SK_C_API float SkFont_getSkewX(void* self);
SK_C_API void* SkFont_refTypeface(void* self);
SK_C_API void SkFont_setTypeface(void* self, void* tf);
SK_C_API void SkFont_setSize(void* self, float textSize);
SK_C_API void SkFont_setScaleX(void* self, float scaleX);
SK_C_API void SkFont_setSkewX(void* self, float skewX);
SK_C_API uint16_t SkFont_unicharToGlyph(void* self, int32_t uni);
SK_C_API uint64_t SkFont_countText(void* self, void* text, uint64_t byteLength, int32_t encoding);
SK_C_API float SkFont_measureText(void* self, void* text, uint64_t byteLength, int32_t encoding, void* bounds);
SK_C_API float SkFont_measureText_2(void* self, void* text, uint64_t byteLength, int32_t encoding, void* bounds, void* paint);
SK_C_API float SkFont_getWidth(void* self, uint16_t glyph);
SK_C_API void* SkFont_getBounds(void* self, uint16_t glyph, void* paint);
SK_C_API float SkFont_getMetrics(void* self, void* metrics);
SK_C_API float SkFont_getSpacing(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKFONT_H