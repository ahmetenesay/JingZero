#ifndef MTLGRAPHITETYPES_CPP_H
#define MTLGRAPHITETYPES_CPP_H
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

SK_C_API void* skgpu_graphite_TextureInfos_MakeMetal(void* mtlTexture);
SK_C_API bool skgpu_graphite_TextureInfos_GetMtlTextureInfo(void* arg0, void* arg1);
SK_C_API void* skgpu_graphite_BackendTextures_MakeMetal(void* dimensions, void* mtlTexture);
SK_C_API void* skgpu_graphite_BackendTextures_GetMtlTexture(void* arg0);

#ifdef __cplusplus
}
#endif
#endif // MTLGRAPHITETYPES_CPP_H