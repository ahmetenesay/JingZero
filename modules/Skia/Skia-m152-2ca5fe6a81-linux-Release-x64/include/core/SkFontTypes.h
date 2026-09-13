#ifndef SKFONTTYPES_H
#define SKFONTTYPES_H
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
typedef enum SkTextEncoding {
    kUTF8 = 0,
    kUTF16 = 1,
    kUTF32 = 2,
    kGlyphID = 3
} SkTextEncoding;
#endif

#ifndef __cplusplus
typedef enum SkFontHinting {
    kNone = 0,
    kSlight = 1,
    kNormal = 2,
    kFull = 3
} SkFontHinting;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKFONTTYPES_H