#ifndef SKTYPEFACE_H
#define SKTYPEFACE_H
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

typedef void* SkTypeface_handle;
SK_C_API void* SkTypeface_fontStyle(void* self);
SK_C_API bool SkTypeface_isBold(void* self);
SK_C_API bool SkTypeface_isItalic(void* self);
SK_C_API bool SkTypeface_isFixedPitch(void* self);
SK_C_API bool SkTypeface_isSyntheticBold(void* self);
SK_C_API bool SkTypeface_isSyntheticOblique(void* self);
SK_C_API uint32_t SkTypeface_uniqueID(void* self);
SK_C_API bool SkTypeface_Equal(void* facea, void* faceb);
SK_C_API void* SkTypeface_MakeEmpty();
SK_C_API void* SkTypeface_makeClone(void* self, void* arg0);
SK_C_API bool SkTypeface_serialize(void* self, void* arg0, int32_t arg1);
SK_C_API uint16_t SkTypeface_unicharToGlyph(void* self, int32_t unichar);
SK_C_API int32_t SkTypeface_countGlyphs(void* self);
SK_C_API int32_t SkTypeface_countTables(void* self);
SK_C_API uint64_t SkTypeface_getTableSize(void* self, uint32_t arg0);
SK_C_API uint64_t SkTypeface_getTableData(void* self, uint32_t tag, uint64_t offset, uint64_t length, void* data);
SK_C_API int32_t SkTypeface_getUnitsPerEm(void* self);
SK_C_API void* SkTypeface_createFamilyNameIterator(void* self);
SK_C_API void SkTypeface_getFamilyName(void* self, void* name);
SK_C_API bool SkTypeface_getPostScriptName(void* self, void* name);
SK_C_API int32_t SkTypeface_getResourceName(void* self, void* resourceName);
SK_C_API void* SkTypeface_getBounds(void* self);
SK_C_API void SkTypeface_filterRec(void* self, void* rec);
SK_C_API void SkTypeface_getFontDescriptor(void* self, void* desc, void* isLocal);
SK_C_API void* SkTypeface_internal_private_getCTFontRef(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKTYPEFACE_H