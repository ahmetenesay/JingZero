#ifndef SKCODECANIMATION_H
#define SKCODECANIMATION_H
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
typedef enum SkCodecAnimation_DisposalMethod {
    kKeep = 1,
    kRestoreBGColor = 2,
    kRestorePrevious = 3
} SkCodecAnimation_DisposalMethod;
#endif

#ifndef __cplusplus
typedef enum SkCodecAnimation_Blend {
    kSrcOver = 0,
    kSrc = 1
} SkCodecAnimation_Blend;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKCODECANIMATION_H