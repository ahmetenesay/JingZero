#ifndef SKWEBPENCODER_H
#define SKWEBPENCODER_H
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
typedef enum SkWebpEncoder_Compression {
    kLossy = 0,
    kLossless = 1
} SkWebpEncoder_Compression;
#endif

typedef void* SkWebpEncoder_Options_handle;
SK_C_API bool SkWebpEncoder_Encode(void* dst, void* src, void* options);

#ifdef __cplusplus
}
#endif
#endif // SKWEBPENCODER_H