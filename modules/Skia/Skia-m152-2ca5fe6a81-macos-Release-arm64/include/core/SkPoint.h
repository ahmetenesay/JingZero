#ifndef SKPOINT_H
#define SKPOINT_H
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

typedef void* SkIPoint_handle;
SK_C_API void* SkIPoint_Make(int32_t x, int32_t y);
SK_C_API int32_t SkIPoint_x(void* self);
SK_C_API int32_t SkIPoint_y(void* self);
SK_C_API bool SkIPoint_isZero(void* self);
SK_C_API void SkIPoint_set(void* self, int32_t x, int32_t y);
SK_C_API bool SkIPoint_equals(void* self, int32_t x, int32_t y);
typedef void* SkPoint_handle;
SK_C_API void* SkPoint_Make(float x, float y);
SK_C_API float SkPoint_x(void* self);
SK_C_API float SkPoint_y(void* self);
SK_C_API bool SkPoint_isZero(void* self);
SK_C_API void SkPoint_set(void* self, float x, float y);
SK_C_API void SkPoint_iset(void* self, int32_t x, int32_t y);
SK_C_API void SkPoint_iset_2(void* self, void* p);
SK_C_API void SkPoint_setAbs(void* self, void* pt);
SK_C_API void SkPoint_Offset(void* points, int32_t count, void* offset);
SK_C_API void SkPoint_Offset_2(void* points, int32_t count, float dx, float dy);
SK_C_API void SkPoint_offset(void* self, float dx, float dy);
SK_C_API float SkPoint_length(void* self);
SK_C_API float SkPoint_distanceToOrigin(void* self);
SK_C_API bool SkPoint_normalize(void* self);
SK_C_API bool SkPoint_setNormalize(void* self, float x, float y);
SK_C_API bool SkPoint_setLength(void* self, float length);
SK_C_API bool SkPoint_setLength_2(void* self, float x, float y, float length);
SK_C_API void SkPoint_scale(void* self, float scale, void* dst);
SK_C_API void SkPoint_scale_2(void* self, float value);
SK_C_API void SkPoint_negate(void* self);
SK_C_API bool SkPoint_isFinite(void* self);
SK_C_API bool SkPoint_equals(void* self, float x, float y);
SK_C_API float SkPoint_Length(float x, float y);
SK_C_API float SkPoint_Normalize(void* vec);
SK_C_API float SkPoint_Distance(void* a, void* b);
SK_C_API float SkPoint_DotProduct(void* a, void* b);
SK_C_API float SkPoint_CrossProduct(void* a, void* b);
SK_C_API float SkPoint_cross(void* self, void* vec);
SK_C_API float SkPoint_dot(void* self, void* vec);

#ifdef __cplusplus
}
#endif
#endif // SKPOINT_H