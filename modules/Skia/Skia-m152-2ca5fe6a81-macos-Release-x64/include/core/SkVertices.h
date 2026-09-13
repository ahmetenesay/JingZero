#ifndef SKVERTICES_H
#define SKVERTICES_H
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

typedef void* SkVertices_handle;
SK_C_API void* SkVertices_MakeCopy(int32_t mode, int32_t vertexCount, void* positions, void* texs, void* colors, int32_t indexCount, void* indices);
SK_C_API void* SkVertices_MakeCopy_2(int32_t mode, int32_t vertexCount, void* positions, void* texs, void* colors);
SK_C_API uint32_t SkVertices_uniqueID(void* self);
SK_C_API void* SkVertices_bounds(void* self);
SK_C_API uint64_t SkVertices_approximateSize(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKVERTICES_H