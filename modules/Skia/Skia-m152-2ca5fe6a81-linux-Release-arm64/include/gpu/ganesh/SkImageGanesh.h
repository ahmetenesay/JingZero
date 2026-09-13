#ifndef SKIMAGEGANESH_H
#define SKIMAGEGANESH_H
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

SK_C_API void* SkImages_TextureFromImage(void* arg0, void* arg1, int32_t arg2, int32_t arg3);
SK_C_API bool SkImages_GetBackendTextureFromImage(void* img, void* outTexture, bool flushPendingGrContextIO, void* origin);
SK_C_API void* SkImages_SubsetTextureFrom(void* context, void* img, void* subset);
SK_C_API void* SkImages_MakeWithFilter_2(void* context, void* src, void* filter, void* subset, void* clipBounds, void* outSubset, void* offset);

#ifdef __cplusplus
}
#endif
#endif // SKIMAGEGANESH_H