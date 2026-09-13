#ifndef SKPOINT3_H
#define SKPOINT3_H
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

typedef void* SkPoint3_handle;
SK_C_API void* SkPoint3_Make(float x, float y, float z);
SK_C_API float SkPoint3_x(void* self);
SK_C_API float SkPoint3_y(void* self);
SK_C_API float SkPoint3_z(void* self);
SK_C_API void SkPoint3_set(void* self, float x, float y, float z);
SK_C_API float SkPoint3_Length(float x, float y, float z);
SK_C_API float SkPoint3_length(void* self);
SK_C_API bool SkPoint3_normalize(void* self);
SK_C_API void* SkPoint3_makeScale(void* self, float scale);
SK_C_API void SkPoint3_scale(void* self, float value);
SK_C_API bool SkPoint3_isFinite(void* self);
SK_C_API float SkPoint3_DotProduct(void* a, void* b);
SK_C_API float SkPoint3_dot(void* self, void* vec);
SK_C_API void* SkPoint3_CrossProduct(void* a, void* b);
SK_C_API void* SkPoint3_cross(void* self, void* vec);

#ifdef __cplusplus
}
#endif
#endif // SKPOINT3_H