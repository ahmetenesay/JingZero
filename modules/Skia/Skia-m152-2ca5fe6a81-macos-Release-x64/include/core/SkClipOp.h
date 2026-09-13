#ifndef SKCLIPOP_H
#define SKCLIPOP_H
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
typedef enum SkClipOp {
    kDifference = 0,
    kIntersect = 1,
    kMax_EnumValue = 1
} SkClipOp;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKCLIPOP_H