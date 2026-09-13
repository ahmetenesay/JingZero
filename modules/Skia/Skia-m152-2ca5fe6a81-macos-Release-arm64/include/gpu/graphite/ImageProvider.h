#ifndef IMAGEPROVIDER_H
#define IMAGEPROVIDER_H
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

typedef void* skgpu_graphite_ImageProvider_handle;
SK_C_API void* skgpu_graphite_ImageProvider_findOrCreate(void* self, void* recorder, void* image, void* arg2);

#ifdef __cplusplus
}
#endif
#endif // IMAGEPROVIDER_H