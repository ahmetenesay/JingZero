#ifndef SKTYPEFACE_WIN_H
#define SKTYPEFACE_WIN_H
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

SK_C_API void* sk_SkCreateTypefaceFromLOGFONT(void* arg0);
SK_C_API void sk_SkLOGFONTFromTypeface(void* typeface, void* lf);

#ifdef __cplusplus
}
#endif
#endif // SKTYPEFACE_WIN_H