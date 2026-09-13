#ifndef SKTILEMODE_H
#define SKTILEMODE_H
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
typedef enum SkTileMode {
    kClamp = 0,
    kRepeat = 1,
    kMirror = 2,
    kDecal = 3,
    kLastTileMode = 3
} SkTileMode;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKTILEMODE_H