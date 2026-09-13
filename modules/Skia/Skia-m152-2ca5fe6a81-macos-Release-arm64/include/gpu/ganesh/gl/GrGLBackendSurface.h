#ifndef GRGLBACKENDSURFACE_H
#define GRGLBACKENDSURFACE_H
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

SK_C_API void GrBackendTextures_GLTextureParametersModified(void* arg0);

#ifdef __cplusplus
}
#endif
#endif // GRGLBACKENDSURFACE_H