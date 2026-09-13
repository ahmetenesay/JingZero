#ifndef SKFONTMGR_H
#define SKFONTMGR_H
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

typedef void* SkFontStyleSet_handle;
SK_C_API int32_t SkFontStyleSet_count(void* self);
SK_C_API void SkFontStyleSet_getStyle(void* self, int32_t index, void* arg1, void* style);
SK_C_API void* SkFontStyleSet_CreateEmpty();
typedef void* SkFontMgr_handle;
SK_C_API int32_t SkFontMgr_countFamilies(void* self);
SK_C_API void SkFontMgr_getFamilyName(void* self, int32_t index, void* familyName);
SK_C_API void* SkFontMgr_createStyleSet(void* self, int32_t index);
SK_C_API void* SkFontMgr_matchFamily(void* self, void* familyName);
SK_C_API void* SkFontMgr_RefEmpty();

#ifdef __cplusplus
}
#endif
#endif // SKFONTMGR_H