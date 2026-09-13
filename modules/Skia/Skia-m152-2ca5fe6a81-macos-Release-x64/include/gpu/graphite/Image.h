#ifndef IMAGE_H
#define IMAGE_H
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
typedef enum SkImages_GenerateMipmapsFromBase {
    kNo = 0,
    kYes = -1
} SkImages_GenerateMipmapsFromBase;
#endif

SK_C_API void* SkImages_TextureFromImage_2(void* arg0, void* arg1, void* arg2);
SK_C_API void* SkImages_SubsetTextureFrom_2(void* recorder, void* img, void* subset, void* props);
SK_C_API void* SkImages_MakeWithFilter_3(void* recorder, void* src, void* filter, void* subset, void* clipBounds, void* outSubset, void* offset);

#ifdef __cplusplus
}
#endif
#endif // IMAGE_H