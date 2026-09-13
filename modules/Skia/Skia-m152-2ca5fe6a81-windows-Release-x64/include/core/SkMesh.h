#ifndef SKMESH_H
#define SKMESH_H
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

typedef void* SkMeshSpecification_handle;
SK_C_API uint64_t SkMeshSpecification_uniformSize(void* self);
SK_C_API uint64_t SkMeshSpecification_stride(void* self);
SK_C_API void* SkMeshSpecification_colorSpace(void* self);
typedef void* SkMesh_handle;
SK_C_API void* SkMesh_refSpec(void* self);
SK_C_API void* SkMesh_spec(void* self);
SK_C_API int32_t SkMesh_mode(void* self);
SK_C_API void* SkMesh_refVertexBuffer(void* self);
SK_C_API void* SkMesh_vertexBuffer(void* self);
SK_C_API uint64_t SkMesh_vertexOffset(void* self);
SK_C_API uint64_t SkMesh_vertexCount(void* self);
SK_C_API void* SkMesh_refIndexBuffer(void* self);
SK_C_API void* SkMesh_indexBuffer(void* self);
SK_C_API uint64_t SkMesh_indexOffset(void* self);
SK_C_API uint64_t SkMesh_indexCount(void* self);
SK_C_API void* SkMesh_refUniforms(void* self);
SK_C_API void* SkMesh_uniforms(void* self);
SK_C_API void* SkMesh_bounds(void* self);
SK_C_API bool SkMesh_isValid(void* self);
typedef void* Result_handle;
SK_C_API void* SkMeshes_MakeIndexBuffer(void* data, uint64_t size);
SK_C_API void* SkMeshes_MakeVertexBuffer(void* arg0, uint64_t size);

#ifdef __cplusplus
}
#endif
#endif // SKMESH_H