#ifndef GRGLINTERFACE_H
#define GRGLINTERFACE_H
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

SK_C_API void* sk_GrGLMakeNativeInterface();
typedef void* GrGLInterface_handle;
SK_C_API bool GrGLInterface_hasExtension(void* self, void* ext);

#ifdef __cplusplus
}
#endif
#endif // GRGLINTERFACE_H