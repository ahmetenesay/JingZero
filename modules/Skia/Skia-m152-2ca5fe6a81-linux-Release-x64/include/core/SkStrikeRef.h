#ifndef SKSTRIKEREF_H
#define SKSTRIKEREF_H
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

typedef void* SkStrikeRef_handle;
SK_C_API float SkStrikeRef_getWidth(void* self, uint16_t glyph);
SK_C_API void SkStrikeRef_getWidthsStrided(void* self, uint32_t count, void* first_glyph, uint32_t glyph_stride_32, void* first_advance, uint32_t advance_stride_32);

#ifdef __cplusplus
}
#endif
#endif // SKSTRIKEREF_H