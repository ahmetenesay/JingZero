#ifndef SKCOVERAGEMODE_H
#define SKCOVERAGEMODE_H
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
typedef enum SkCoverageMode {
    kUnion = 0,
    kIntersect = 1,
    kDifference = 2,
    kReverseDifference = 3,
    kXor = 4,
    kLast = 4
} SkCoverageMode;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKCOVERAGEMODE_H