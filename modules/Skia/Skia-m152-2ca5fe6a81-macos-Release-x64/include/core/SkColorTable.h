#ifndef SKCOLORTABLE_H
#define SKCOLORTABLE_H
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

typedef void* SkColorTable_handle;
SK_C_API void* SkColorTable_Make(void* table);
SK_C_API void* SkColorTable_Make_2(void* tableA, void* tableR, void* tableG, void* tableB);
SK_C_API void* SkColorTable_alphaTable(void* self);
SK_C_API void* SkColorTable_redTable(void* self);
SK_C_API void* SkColorTable_greenTable(void* self);
SK_C_API void* SkColorTable_blueTable(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKCOLORTABLE_H