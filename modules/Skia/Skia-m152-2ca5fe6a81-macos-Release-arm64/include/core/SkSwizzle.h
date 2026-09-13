#ifndef SKSWIZZLE_H
#define SKSWIZZLE_H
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

SK_C_API void sk_SkSwapRB(void* dest, void* src, int32_t count);

#ifdef __cplusplus
}
#endif
#endif // SKSWIZZLE_H