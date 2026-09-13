#ifndef SKDATA_H
#define SKDATA_H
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

typedef void* SkData_handle;
SK_C_API bool SkData_equals(void* self, void* other);
SK_C_API bool SkData_Equals(void* a, void* b);
SK_C_API uint64_t SkData_size(void* self);
SK_C_API void* SkData_data(void* self);
SK_C_API bool SkData_empty(void* self);
SK_C_API void* SkData_bytes(void* self);
SK_C_API void* SkData_writable_data(void* self);
SK_C_API void* SkData_copySubset(void* self, uint64_t offset, uint64_t length);
SK_C_API void* SkData_shareSubset(void* self, uint64_t offset, uint64_t length);
SK_C_API void* SkData_shareSubset_2(void* self, uint64_t offset, uint64_t length);
SK_C_API uint64_t SkData_copyRange(void* self, uint64_t offset, uint64_t length, void* buffer);
SK_C_API void* SkData_MakeWithCopy(void* data, uint64_t length);
SK_C_API void* SkData_MakeUninitialized(uint64_t length);
SK_C_API void* SkData_MakeZeroInitialized(uint64_t length);
SK_C_API void* SkData_MakeWithCString(void* cstr);
SK_C_API void* SkData_MakeWithoutCopy(void* data, uint64_t length);
SK_C_API void* SkData_MakeFromMalloc(void* data, uint64_t length);
SK_C_API void* SkData_MakeFromFileName(void* path);
SK_C_API void* SkData_MakeFromFILE(void* f);
SK_C_API void* SkData_MakeFromFD(int32_t fd);
SK_C_API void* SkData_MakeFromStream(void* arg0, uint64_t size);
SK_C_API void* SkData_MakeSubset(void* src, uint64_t offset, uint64_t length);
SK_C_API void* SkData_MakeEmpty();
SK_C_API bool SkData_isEmpty(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKDATA_H