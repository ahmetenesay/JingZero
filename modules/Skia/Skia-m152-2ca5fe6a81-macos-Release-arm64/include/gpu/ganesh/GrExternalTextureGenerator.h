#ifndef GREXTERNALTEXTUREGENERATOR_H
#define GREXTERNALTEXTUREGENERATOR_H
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

typedef void* GrExternalTexture_handle;
SK_C_API void* GrExternalTexture_getBackendTexture(void* self);
SK_C_API void GrExternalTexture_dispose(void* self);
typedef void* GrExternalTextureGenerator_handle;

#ifdef __cplusplus
}
#endif
#endif // GREXTERNALTEXTUREGENERATOR_H