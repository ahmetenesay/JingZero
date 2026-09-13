#ifndef SKFLATTENABLE_H
#define SKFLATTENABLE_H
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

typedef void* SkFlattenable_handle;
SK_C_API void* SkFlattenable_getTypeName(void* self);
SK_C_API int32_t SkFlattenable_getFlattenableType(void* self);
SK_C_API uint64_t SkFlattenable_serialize(void* self, void* memory, uint64_t memory_size, void* arg2);
SK_C_API void* SkFlattenable_Deserialize(int32_t arg0, void* data, uint64_t length, void* procs);

#ifdef __cplusplus
}
#endif
#endif // SKFLATTENABLE_H