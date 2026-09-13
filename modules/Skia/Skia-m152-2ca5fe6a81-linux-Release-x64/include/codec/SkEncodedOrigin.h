#ifndef SKENCODEDORIGIN_H
#define SKENCODEDORIGIN_H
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
typedef enum SkEncodedOrigin {
    kTopLeft_SkEncodedOrigin = 1,
    kTopRight_SkEncodedOrigin = 2,
    kBottomRight_SkEncodedOrigin = 3,
    kBottomLeft_SkEncodedOrigin = 4,
    kLeftTop_SkEncodedOrigin = 5,
    kRightTop_SkEncodedOrigin = 6,
    kRightBottom_SkEncodedOrigin = 7,
    kLeftBottom_SkEncodedOrigin = 8,
    kDefault_SkEncodedOrigin = 1,
    kLast_SkEncodedOrigin = 8
} SkEncodedOrigin;
#endif

SK_C_API void* sk_SkEncodedOriginToMatrix(int32_t origin, int32_t w, int32_t h);
SK_C_API void* sk_SkEncodedOriginToMatrixInverse(int32_t origin, int32_t w, int32_t h);
SK_C_API bool sk_SkEncodedOriginSwapsWidthHeight(int32_t origin);

#ifdef __cplusplus
}
#endif
#endif // SKENCODEDORIGIN_H