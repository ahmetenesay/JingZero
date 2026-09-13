#ifndef SKPNGDECODER_H
#define SKPNGDECODER_H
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

SK_C_API bool SkPngDecoder_IsPng(void* arg0, uint64_t arg1);
SK_C_API void* SkPngDecoder_Decoder();

#ifdef __cplusplus
}
#endif
#endif // SKPNGDECODER_H