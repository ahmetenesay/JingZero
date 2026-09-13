#ifndef SKDATATABLE_H
#define SKDATATABLE_H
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

typedef void* SkDataTable_handle;
SK_C_API bool SkDataTable_isEmpty(void* self);
SK_C_API int32_t SkDataTable_count(void* self);
SK_C_API uint64_t SkDataTable_atSize(void* self, int32_t index);
SK_C_API void* SkDataTable_at(void* self, int32_t index, void* size);
SK_C_API void* SkDataTable_atStr(void* self, int32_t index);
SK_C_API void* SkDataTable_MakeEmpty();
SK_C_API void* SkDataTable_MakeCopyArrays(void* ptrs, void* sizes, int32_t count);
SK_C_API void* SkDataTable_MakeCopyArray(void* array, uint64_t elemSize, int32_t count);

#ifdef __cplusplus
}
#endif
#endif // SKDATATABLE_H