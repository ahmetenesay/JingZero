#ifndef SKPARSE_H
#define SKPARSE_H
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

typedef void* SkParse_handle;
SK_C_API int32_t SkParse_Count(void* str);
SK_C_API int32_t SkParse_Count_2(void* str, char separator);
SK_C_API void* SkParse_FindColor(void* str, void* value);
SK_C_API void* SkParse_FindHex(void* str, void* value);
SK_C_API void* SkParse_FindNamedColor(void* str, uint64_t len, void* color);
SK_C_API void* SkParse_FindS32(void* str, void* value);
SK_C_API void* SkParse_FindScalar(void* str, void* value);
SK_C_API void* SkParse_FindScalars(void* str, void* value, int32_t count);
SK_C_API bool SkParse_FindBool(void* str, void* value);
SK_C_API int32_t SkParse_FindList(void* str, void* list);

#ifdef __cplusplus
}
#endif
#endif // SKPARSE_H