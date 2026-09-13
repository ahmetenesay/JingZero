#ifndef SKSIZE_H
#define SKSIZE_H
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

typedef void* SkISize_handle;
SK_C_API void* SkISize_Make(int32_t w, int32_t h);
SK_C_API void* SkISize_MakeEmpty();
SK_C_API void SkISize_set(void* self, int32_t w, int32_t h);
SK_C_API bool SkISize_isZero(void* self);
SK_C_API bool SkISize_isEmpty(void* self);
SK_C_API void SkISize_setEmpty(void* self);
SK_C_API int32_t SkISize_width(void* self);
SK_C_API int32_t SkISize_height(void* self);
SK_C_API int64_t SkISize_area(void* self);
SK_C_API bool SkISize_equals(void* self, int32_t w, int32_t h);
typedef void* SkSize_handle;
SK_C_API void* SkSize_Make(float w, float h);
SK_C_API void* SkSize_Make_2(void* src);
SK_C_API void* SkSize_MakeEmpty();
SK_C_API void SkSize_set(void* self, float w, float h);
SK_C_API bool SkSize_isZero(void* self);
SK_C_API bool SkSize_isEmpty(void* self);
SK_C_API void SkSize_setEmpty(void* self);
SK_C_API float SkSize_width(void* self);
SK_C_API float SkSize_height(void* self);
SK_C_API bool SkSize_equals(void* self, float w, float h);
SK_C_API void* SkSize_toRound(void* self);
SK_C_API void* SkSize_toCeil(void* self);
SK_C_API void* SkSize_toFloor(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKSIZE_H