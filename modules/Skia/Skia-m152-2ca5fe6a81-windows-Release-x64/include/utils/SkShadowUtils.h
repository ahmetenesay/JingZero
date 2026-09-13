#ifndef SKSHADOWUTILS_H
#define SKSHADOWUTILS_H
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
typedef enum SkShadowFlags {
    kNone_ShadowFlag = 0,
    kTransparentOccluder_ShadowFlag = 1,
    kGeometricOnly_ShadowFlag = 2,
    kDirectionalLight_ShadowFlag = 4,
    kConcaveBlurOnly_ShadowFlag = 8,
    kAll_ShadowFlag = 15
} SkShadowFlags;
#endif

typedef void* SkShadowUtils_handle;
SK_C_API void SkShadowUtils_ComputeTonalColors(uint32_t inAmbientColor, uint32_t inSpotColor, void* outAmbientColor, void* outSpotColor);

#ifdef __cplusplus
}
#endif
#endif // SKSHADOWUTILS_H