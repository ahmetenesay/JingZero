#ifndef SKPATHOPS_H
#define SKPATHOPS_H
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

#ifndef __cplusplus
typedef enum SkPathOp {
    kDifference_SkPathOp = 0,
    kIntersect_SkPathOp = 1,
    kUnion_SkPathOp = 2,
    kXOR_SkPathOp = 3,
    kReverseDifference_SkPathOp = 4
} SkPathOp;
#endif

SK_C_API bool sk_Op(void* one, void* two, int32_t op, void* result);
SK_C_API bool sk_Simplify(void* path, void* result);
SK_C_API bool sk_TightBounds(void* path, void* result);
SK_C_API bool sk_AsWinding(void* path, void* result);
typedef void* SkOpBuilder_handle;
SK_C_API void SkOpBuilder_add(void* self, void* path, int32_t _operator);
SK_C_API bool SkOpBuilder_resolve(void* self, void* result);

#ifdef __cplusplus
}
#endif
#endif // SKPATHOPS_H