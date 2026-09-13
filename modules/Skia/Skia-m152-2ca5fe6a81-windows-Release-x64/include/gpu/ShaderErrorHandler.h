#ifndef SHADERERRORHANDLER_H
#define SHADERERRORHANDLER_H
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

typedef void* skgpu_ShaderErrorHandler_handle;
SK_C_API void skgpu_ShaderErrorHandler_compileError(void* self, void* shader, void* errors);
SK_C_API void skgpu_ShaderErrorHandler_compileError_2(void* self, void* shader, void* errors, bool shaderWasCached);
SK_C_API void* skgpu_DefaultShaderErrorHandler();

#ifdef __cplusplus
}
#endif
#endif // SHADERERRORHANDLER_H