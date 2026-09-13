#ifndef SKPNGENCODER_H
#define SKPNGENCODER_H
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
typedef enum SkPngEncoder_FilterFlag {
    kZero = 0,
    kNone = 8,
    kSub = 16,
    kUp = 32,
    kAvg = 64,
    kPaeth = 128,
    kAll = 248
} SkPngEncoder_FilterFlag;
#endif

typedef void* SkPngEncoder_Options_handle;
SK_C_API bool SkPngEncoder_Encode(void* dst, void* src, void* options);
SK_C_API void* SkPngEncoder_Encode_2(void* src, void* options);
SK_C_API void* SkPngEncoder_Encode_3(void* ctx, void* img, void* options);

#ifdef __cplusplus
}
#endif
#endif // SKPNGENCODER_H