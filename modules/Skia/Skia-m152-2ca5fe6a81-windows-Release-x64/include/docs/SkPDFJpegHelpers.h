#ifndef SKPDFJPEGHELPERS_H
#define SKPDFJPEGHELPERS_H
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

SK_C_API bool SkPDF_JPEG_Encode(void* dst, void* src, int32_t quality);
SK_C_API void* SkPDF_JPEG_MetadataWithCallbacks();

#ifdef __cplusplus
}
#endif
#endif // SKPDFJPEGHELPERS_H