#ifndef SKFONTSTYLE_H
#define SKFONTSTYLE_H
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

typedef void* SkFontStyle_handle;
SK_C_API int32_t SkFontStyle_weight(void* self);
SK_C_API int32_t SkFontStyle_width(void* self);
SK_C_API int32_t SkFontStyle_slant(void* self);
SK_C_API void* SkFontStyle_Normal();
SK_C_API void* SkFontStyle_Bold();
SK_C_API void* SkFontStyle_Italic();
SK_C_API void* SkFontStyle_BoldItalic();

#ifdef __cplusplus
}
#endif
#endif // SKFONTSTYLE_H