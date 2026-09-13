#ifndef SKALPHATYPE_H
#define SKALPHATYPE_H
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
typedef enum SkAlphaType {
    kUnknown_SkAlphaType = 0,
    kOpaque_SkAlphaType = 1,
    kPremul_SkAlphaType = 2,
    kUnpremul_SkAlphaType = 3,
    kLastEnum_SkAlphaType = 3
} SkAlphaType;
#endif

SK_C_API bool sk_SkAlphaTypeIsOpaque(int32_t at);

#ifdef __cplusplus
}
#endif
#endif // SKALPHATYPE_H