#ifndef SKFONTMETRICS_H
#define SKFONTMETRICS_H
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

typedef void* SkFontMetrics_handle;
SK_C_API bool SkFontMetrics_hasUnderlineThickness(void* self, void* thickness);
SK_C_API bool SkFontMetrics_hasUnderlinePosition(void* self, void* position);
SK_C_API bool SkFontMetrics_hasStrikeoutThickness(void* self, void* thickness);
SK_C_API bool SkFontMetrics_hasStrikeoutPosition(void* self, void* position);
SK_C_API bool SkFontMetrics_hasBounds(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKFONTMETRICS_H