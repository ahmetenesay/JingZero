#ifndef SKICODECODER_H
#define SKICODECODER_H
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

SK_C_API bool SkIcoDecoder_IsIco(void* arg0, uint64_t arg1);
SK_C_API void* SkIcoDecoder_Decoder();

#ifdef __cplusplus
}
#endif
#endif // SKICODECODER_H