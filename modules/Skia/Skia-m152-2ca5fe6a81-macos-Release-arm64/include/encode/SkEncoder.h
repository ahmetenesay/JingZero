#ifndef SKENCODER_H
#define SKENCODER_H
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

typedef void* SkEncoder_handle;
SK_C_API bool SkEncoder_encodeRows(void* self, int32_t numRows);

#ifdef __cplusplus
}
#endif
#endif // SKENCODER_H