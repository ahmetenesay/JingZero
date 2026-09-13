#ifndef SKXPSDOCUMENT_H
#define SKXPSDOCUMENT_H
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

typedef void* SkXPS_Options_handle;
SK_C_API void* SkXPS_MakeDocument(void* stream, void* xpsFactory, void* opts);

#ifdef __cplusplus
}
#endif
#endif // SKXPSDOCUMENT_H