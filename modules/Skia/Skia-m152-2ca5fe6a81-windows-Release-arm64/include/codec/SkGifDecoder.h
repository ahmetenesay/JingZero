#ifndef SKGIFDECODER_H
#define SKGIFDECODER_H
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

SK_C_API bool SkGifDecoder_IsGif(void* arg0, uint64_t arg1);
SK_C_API void* SkGifDecoder_Decoder();

#ifdef __cplusplus
}
#endif
#endif // SKGIFDECODER_H