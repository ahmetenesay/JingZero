#ifndef SKWBMPDECODER_H
#define SKWBMPDECODER_H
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

SK_C_API bool SkWbmpDecoder_IsWbmp(void* arg0, uint64_t arg1);
SK_C_API void* SkWbmpDecoder_Decoder();

#ifdef __cplusplus
}
#endif
#endif // SKWBMPDECODER_H