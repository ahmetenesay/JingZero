#ifndef SKBLURTYPES_H
#define SKBLURTYPES_H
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
typedef enum SkBlurStyle {
    kNormal_SkBlurStyle = 0,
    kSolid_SkBlurStyle = 1,
    kOuter_SkBlurStyle = 2,
    kInner_SkBlurStyle = 3,
    kLastEnum_SkBlurStyle = 3
} SkBlurStyle;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKBLURTYPES_H