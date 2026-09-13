#ifndef SKJPEGENCODER_H
#define SKJPEGENCODER_H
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
typedef enum SkJpegEncoder_AlphaOption {
    kIgnore = 0,
    kBlendOnBlack = 1
} SkJpegEncoder_AlphaOption;
#endif

#ifndef __cplusplus
typedef enum SkJpegEncoder_Downsample {
    k420 = 0,
    k422 = 1,
    k444 = 2
} SkJpegEncoder_Downsample;
#endif

typedef void* SkJpegEncoder_Options_handle;

#ifdef __cplusplus
}
#endif
#endif // SKJPEGENCODER_H