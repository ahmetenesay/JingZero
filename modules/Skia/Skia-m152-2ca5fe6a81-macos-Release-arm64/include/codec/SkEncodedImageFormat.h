#ifndef SKENCODEDIMAGEFORMAT_H
#define SKENCODEDIMAGEFORMAT_H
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
typedef enum SkEncodedImageFormat {
    kBMP = 0,
    kGIF = 1,
    kICO = 2,
    kJPEG = 3,
    kPNG = 4,
    kWBMP = 5,
    kWEBP = 6,
    kPKM = 7,
    kKTX = 8,
    kASTC = 9,
    kDNG = 10,
    kHEIF = 11,
    kAVIF = 12,
    kJPEGXL = 13
} SkEncodedImageFormat;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKENCODEDIMAGEFORMAT_H