#ifndef SKMESHGANESH_H
#define SKMESHGANESH_H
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

SK_C_API void* SkMeshes_MakeIndexBuffer_2(void* arg0, void* data, uint64_t size);
SK_C_API void* SkMeshes_CopyIndexBuffer(void* arg0, void* arg1);
SK_C_API void* SkMeshes_MakeVertexBuffer_2(void* arg0, void* arg1, uint64_t size);
SK_C_API void* SkMeshes_CopyVertexBuffer(void* arg0, void* arg1);

#ifdef __cplusplus
}
#endif
#endif // SKMESHGANESH_H