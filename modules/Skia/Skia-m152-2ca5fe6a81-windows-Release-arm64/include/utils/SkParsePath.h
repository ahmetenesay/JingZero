#ifndef SKPARSEPATH_H
#define SKPARSEPATH_H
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

typedef void* SkParsePath_handle;
SK_C_API bool SkParsePath_FromSVGString(void* str, void* outPath);

#ifdef __cplusplus
}
#endif
#endif // SKPARSEPATH_H