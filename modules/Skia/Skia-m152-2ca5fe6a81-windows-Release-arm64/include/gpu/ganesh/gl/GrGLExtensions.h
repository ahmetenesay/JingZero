#ifndef GRGLEXTENSIONS_H
#define GRGLEXTENSIONS_H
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

typedef void* GrGLExtensions_handle;
SK_C_API void GrGLExtensions_swap(void* self, void* that);
SK_C_API bool GrGLExtensions_isInitialized(void* self);
SK_C_API bool GrGLExtensions_has(void* self, void* arg0);
SK_C_API bool GrGLExtensions_remove(void* self, void* arg0);
SK_C_API void GrGLExtensions_add(void* self, void* arg0);
SK_C_API void GrGLExtensions_reset(void* self);
SK_C_API void GrGLExtensions_dumpJSON(void* self, void* arg0);

#ifdef __cplusplus
}
#endif
#endif // GRGLEXTENSIONS_H