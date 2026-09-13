#ifndef SKBBHFACTORY_H
#define SKBBHFACTORY_H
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

typedef void* SkBBoxHierarchy_handle;
SK_C_API void SkBBoxHierarchy_insert(void* self, void* arg0, int32_t N);
SK_C_API void SkBBoxHierarchy_insert_2(void* self, void* arg0, void* arg1, int32_t N);
SK_C_API uint64_t SkBBoxHierarchy_bytesUsed(void* self);
typedef void* SkBBHFactory_handle;
typedef void* SkRTreeFactory_handle;

#ifdef __cplusplus
}
#endif
#endif // SKBBHFACTORY_H