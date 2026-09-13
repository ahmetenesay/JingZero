#ifndef SKPIXMAPUTILS_H
#define SKPIXMAPUTILS_H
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

SK_C_API void* SkPixmapUtils_SwapWidthHeight(void* info);

#ifdef __cplusplus
}
#endif
#endif // SKPIXMAPUTILS_H