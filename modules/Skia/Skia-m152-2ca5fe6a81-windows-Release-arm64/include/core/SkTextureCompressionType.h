#ifndef SKTEXTURECOMPRESSIONTYPE_H
#define SKTEXTURECOMPRESSIONTYPE_H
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
typedef enum SkTextureCompressionType {
    kNone = 0,
    kETC2_RGB8_UNORM = 1,
    kBC1_RGB8_UNORM = 2,
    kBC1_RGBA8_UNORM = 3,
    kLast = 3,
    kETC1_RGB8 = 1
} SkTextureCompressionType;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKTEXTURECOMPRESSIONTYPE_H