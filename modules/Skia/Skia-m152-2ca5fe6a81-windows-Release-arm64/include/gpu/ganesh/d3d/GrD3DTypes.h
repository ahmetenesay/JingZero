#ifndef GRD3DTYPES_H
#define GRD3DTYPES_H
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

typedef void* GrD3DAlloc_handle;
typedef void* GrD3DMemoryAllocator_handle;
typedef void* GrD3DTextureResourceInfo_handle;
typedef void* GrD3DFenceInfo_handle;
typedef void* GrD3DSurfaceInfo_handle;

#ifdef __cplusplus
}
#endif
#endif // GRD3DTYPES_H