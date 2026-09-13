#ifndef SKRSXFORM_H
#define SKRSXFORM_H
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

typedef void* SkRSXform_handle;
SK_C_API void* SkRSXform_Make(float scos, float ssin, float tx, float ty);
SK_C_API void* SkRSXform_MakeFromRadians(float scale, float radians, float tx, float ty, float ax, float ay);
SK_C_API bool SkRSXform_rectStaysRect(void* self);
SK_C_API void SkRSXform_setIdentity(void* self);
SK_C_API void SkRSXform_set(void* self, float scos, float ssin, float tx, float ty);
SK_C_API void SkRSXform_toQuad(void* self, float width, float height, void* quad);
SK_C_API void SkRSXform_toQuad_2(void* self, void* size, void* quad);
SK_C_API void SkRSXform_toTriStrip(void* self, float width, float height, void* strip);

#ifdef __cplusplus
}
#endif
#endif // SKRSXFORM_H